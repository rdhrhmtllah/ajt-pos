//! Web admin (hanya baca) dan API sinkron untuk HP. Kontrak API sama dengan versi Go,
//! jadi aplikasi AJT POS 0.8.0 tidak perlu diubah.

use crate::auth::{self, now_ms};
use crate::db::{self, ApplyError, SyncRequest};
use crate::fmt::{self, DAY_MS};
use crate::queries as qy;
use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Redirect, Response};
use axum::routing::{get, post};
use axum::{Form, Json, Router};
use deadpool_postgres::Pool;
use minijinja::{context, Environment, Value};
use serde_json::json;
use std::collections::HashMap;
use std::sync::Arc;

pub struct App {
    pub pool: Pool,
    pub env: Environment<'static>,
}

type S = State<Arc<App>>;
type Params = Query<HashMap<String, String>>;
const SESSION_COOKIE: &str = "ajt_sesi";

pub enum WebError {
    Internal(String),
}

impl<E: std::fmt::Display> From<E> for WebError {
    fn from(e: E) -> Self {
        WebError::Internal(e.to_string())
    }
}

impl IntoResponse for WebError {
    fn into_response(self) -> Response {
        let WebError::Internal(e) = self;
        eprintln!("galat: {e}");
        (StatusCode::INTERNAL_SERVER_ERROR, "Terjadi kesalahan di server.").into_response()
    }
}

type R = Result<Response, WebError>;

pub fn templates() -> Environment<'static> {
    let mut env = Environment::new();
    macro_rules! t {
        ($($n:literal),*) => { $( env.add_template($n, include_str!(concat!("../templates/", $n))).expect($n); )* };
    }
    t!("layout.html", "login.html", "dashboard.html", "sales.html", "sale.html", "stock.html", "product.html", "tickets.html",
       "ticket.html", "report.html", "audit.html", "devices.html", "users.html");
    env.add_filter("rp", |n: i64| fmt::rp(n));
    env.add_filter("qty", |n: i64| fmt::qty(n));
    env.add_filter("unit", |s: String| fmt::unit(&s));
    env.add_filter("dt", |n: i64| fmt::dt(n));
    env.add_filter("ago", |n: i64| fmt::ago(n, now_ms()));
    env.add_filter("date_label", |s: String| fmt::date_label(&s));
    env.add_filter("stage_label", |s: String| fmt::stage_label(&s));
    env.add_filter("kind_label", |s: String| fmt::kind_label(&s));
    env.add_filter("stale", |n: i64| now_ms() - n > 30 * 60_000);
    env
}

pub fn router(app: Arc<App>) -> Router {
    Router::new()
        .route("/static/style.css", get(|| async {
            ([(header::CONTENT_TYPE, "text/css; charset=utf-8"), (header::CACHE_CONTROL, "public, max-age=3600")], include_str!("../static/style.css"))
        }))
        .route("/masuk", get(login_page).post(login))
        .route("/keluar", post(logout))
        .route("/", get(dashboard))
        .route("/transaksi", get(sales_page))
        .route("/transaksi/{id}", get(sale_detail))
        .route("/stok", get(stock_page))
        .route("/stok/{id}", get(product_detail))
        .route("/servis", get(tickets_page))
        .route("/servis/{id}", get(ticket_detail))
        .route("/laporan", get(report_page))
        .route("/laporan.csv", get(report_csv))
        .route("/log", get(audit_page))
        .route("/perangkat", get(devices_page))
        .route("/perangkat/kode", post(new_pair_code))
        .route("/perangkat/{id}/cabut", post(revoke_device))
        .route("/pengguna", get(users_page).post(save_user))
        .route("/api/v1/pair", post(api_pair))
        .route("/api/v1/sync", post(api_sync))
        .route("/api/v1/status", get(api_status))
        .route("/sehat", get(|| async { "ok\n" }))
        .layer(axum::extract::DefaultBodyLimit::max(MAX_SYNC_BYTES))
        .layer(axum::middleware::map_response(security_headers))
        .with_state(app)
}

async fn security_headers(mut res: Response) -> Response {
    let h = res.headers_mut();
    h.insert(
        "content-security-policy",
        HeaderValue::from_static("default-src 'none'; style-src 'self' 'unsafe-inline'; img-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'"),
    );
    h.insert("x-content-type-options", HeaderValue::from_static("nosniff"));
    h.insert("referrer-policy", HeaderValue::from_static("same-origin"));
    h.entry(header::CACHE_CONTROL).or_insert(HeaderValue::from_static("no-store"));
    res
}

// ---------- sesi & keamanan ----------

fn cookie(headers: &HeaderMap, name: &str) -> Option<String> {
    headers.get_all(header::COOKIE).iter().filter_map(|v| v.to_str().ok()).flat_map(|v| v.split(';')).find_map(|p| {
        let (k, v) = p.trim().split_once('=')?;
        (k == name).then(|| v.to_string())
    })
}

fn same_origin(headers: &HeaderMap) -> bool {
    let Some(origin) = headers.get(header::ORIGIN).and_then(|v| v.to_str().ok()) else { return true };
    if origin == "null" {
        // Sebagian browser mengirim Origin: null (mis. karena kebijakan referrer); percayai Sec-Fetch-Site dari browser.
        return headers.get("sec-fetch-site").map(|v| v == "same-origin").unwrap_or(false);
    }
    let host = headers.get(header::HOST).and_then(|v| v.to_str().ok()).unwrap_or("");
    origin.split_once("://").map(|(_, h)| h == host).unwrap_or(false)
}

struct Me {
    user: String,
    session: String,
}

/// Pengguna yang masuk, atau arahkan ke halaman masuk.
async fn me(app: &App, headers: &HeaderMap, uri: &str) -> Result<Me, Response> {
    let session = cookie(headers, SESSION_COOKIE).unwrap_or_default();
    let db = app.pool.get().await.map_err(|e| WebError::from(e).into_response())?;
    match auth::session_user(&**db, &session).await {
        Some(user) => Ok(Me { user, session }),
        None => Err(Redirect::to(&format!("/masuk?ke={}", urlenc(uri))).into_response()),
    }
}

/// Untuk POST dari halaman admin: wajib masuk, satu origin, dan token CSRF cocok.
async fn me_post(app: &App, headers: &HeaderMap, form: &HashMap<String, String>) -> Result<Me, Response> {
    let m = me(app, headers, "/").await?;
    let token = form.get("csrf").map(String::as_str).unwrap_or("");
    let ok: bool = subtle::ConstantTimeEq::ct_eq(token.as_bytes(), auth::csrf_for(&m.session).as_bytes()).into();
    if !same_origin(headers) || !ok {
        return Err((StatusCode::FORBIDDEN, "Permintaan ditolak (CSRF).").into_response());
    }
    Ok(m)
}

fn urlenc(s: &str) -> String {
    s.bytes()
        .map(|b| match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => (b as char).to_string(),
            _ => format!("%{b:02X}"),
        })
        .collect()
}

fn back(path: &str, key: &str, msg: &str) -> Response {
    Redirect::to(&format!("{path}?{key}={}", urlenc(msg))).into_response()
}

macro_rules! need {
    ($e:expr) => {
        match $e {
            Ok(v) => v,
            Err(r) => return Ok(r),
        }
    };
}

async fn render(app: &App, page: &str, nav: &str, title: &str, me: Option<&Me>, q: &HashMap<String, String>, data: Value) -> R {
    let db = app.pool.get().await?;
    let ctx = context! {
        title, nav,
        user => me.map(|m| m.user.clone()),
        csrf => me.map(|m| auth::csrf_for(&m.session)),
        store => qy::store_name(&**db).await,
        last_sync => qy::last_sync(&**db).await,
        flash => q.get("ok"),
        error => q.get("galat"),
        data,
    };
    let html = app.env.get_template(page)?.render(ctx)?;
    Ok(([(header::CONTENT_TYPE, "text/html; charset=utf-8")], html).into_response())
}

fn param<'a>(q: &'a HashMap<String, String>, k: &str) -> &'a str {
    q.get(k).map(|s| s.trim()).unwrap_or("")
}

// ---------- masuk / keluar ----------

async fn login_page(State(app): S, Query(q): Params) -> R {
    render(&app, "login.html", "", "Masuk", None, &q, Value::from_serialize(json!({"next": param(&q, "ke")}))).await
}

fn safe_next(next: &str) -> String {
    if !next.starts_with('/') || next.starts_with("//") || next.starts_with("/\\") {
        "/".into()
    } else {
        next.into()
    }
}

async fn login(State(app): S, headers: HeaderMap, Form(f): Form<HashMap<String, String>>) -> R {
    if !same_origin(&headers) {
        return Ok((StatusCode::FORBIDDEN, "Permintaan ditolak.").into_response());
    }
    let next = safe_next(f.get("ke").map(String::as_str).unwrap_or(""));
    let db = app.pool.get().await?;
    let name = f.get("nama").cloned().unwrap_or_default();
    match auth::check_login(&**db, &name, f.get("sandi").map(String::as_str).unwrap_or("")).await {
        Err(e) => {
            let mut res = render(&app, "login.html", "", "Masuk", None, &HashMap::new(),
                Value::from_serialize(json!({"next": next, "error": e, "name": name}))).await?;
            *res.status_mut() = StatusCode::UNAUTHORIZED;
            Ok(res)
        }
        Ok(user) => {
            let token = auth::create_session(&**db, &user).await?;
            let secure = headers.get("x-forwarded-proto").map(|v| v == "https").unwrap_or(false);
            let c = format!(
                "{SESSION_COOKIE}={token}; Path=/; HttpOnly; SameSite=Strict; Max-Age={}{}",
                auth::SESSION_MS / 1000,
                if secure { "; Secure" } else { "" }
            );
            Ok(([(header::SET_COOKIE, c)], Redirect::to(&next)).into_response())
        }
    }
}

async fn logout(State(app): S, headers: HeaderMap, Form(f): Form<HashMap<String, String>>) -> R {
    let m = need!(me_post(&app, &headers, &f).await);
    let db = app.pool.get().await?;
    db.execute("DELETE FROM sessions WHERE token_hash = $1", &[&auth::hash_token(&m.session)]).await?;
    let c = format!("{SESSION_COOKIE}=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");
    Ok(([(header::SET_COOKIE, c)], Redirect::to("/masuk")).into_response())
}

// ---------- halaman data ----------

fn today() -> i64 {
    fmt::wib_day(now_ms())
}

async fn dashboard(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/").await);
    let db = app.pool.get().await?;
    let t = today();
    let monday = t - (t + 3).rem_euclid(7); // 1970-01-01 = Kamis
    let (y, mo, _) = fmt::civil(t);
    let month = fmt::days_from_civil(y, mo, 1);
    let mut cards = Vec::new();
    for (label, from) in [("hari ini", t), ("minggu ini", monday), ("bulan ini", month)] {
        cards.push(json!({"label": label, "t": qy::totals(&**db, fmt::day_start_ms(from), fmt::day_start_ms(t + 1)).await?}));
    }
    let week = qy::daily(&**db, t - 6, t + 1).await?;
    let max = week.iter().map(|d| d.t.sales).max().unwrap_or(0).max(1);
    let bars: Vec<_> = week.iter().map(|d| json!({"day": d.day, "sales": d.t.sales, "pct": d.t.sales * 100 / max})).collect();
    let low = qy::inventory(&**db, "", "", true).await?;
    let recent = qy::sales(&**db, fmt::day_start_ms(t - 30), fmt::day_start_ms(t + 1), "", 8).await?;
    let data = json!({
        "cards": cards, "bars": bars, "stages": qy::stage_counts(&**db).await?, "low_count": low.len(),
        "low": &low[..low.len().min(5)], "recent": recent, "devices": qy::devices(&**db).await?,
        "today": format!("{} {} {}", fmt::civil(t).2, fmt::BULAN_PANJANG[mo as usize - 1], y),
    });
    render(&app, "dashboard.html", "ringkasan", "Ringkasan", Some(&m), &q, Value::from_serialize(data)).await
}

async fn sales_page(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/transaksi").await);
    let db = app.pool.get().await?;
    let t = today();
    let mut from = fmt::parse_day(param(&q, "dari")).unwrap_or(t - 6);
    let mut to = fmt::parse_day(param(&q, "sampai")).unwrap_or(t);
    if to < from {
        std::mem::swap(&mut from, &mut to);
    }
    let op = param(&q, "petugas");
    let list = qy::sales(&**db, fmt::day_start_ms(from), fmt::day_start_ms(to + 1), op, 500).await?;
    let totals = qy::totals(&**db, fmt::day_start_ms(from), fmt::day_start_ms(to + 1)).await?;
    let voided = list.iter().filter(|s| s.voided_at.is_some()).count();
    let capped = list.len() == 500;
    let data = json!({
        "sales": list, "totals": totals, "from": fmt::iso_day(from), "to": fmt::iso_day(to), "operator": op,
        "operators": qy::operators(&**db).await?, "voided": voided, "capped": capped,
    });
    render(&app, "sales.html", "transaksi", "Transaksi", Some(&m), &q, Value::from_serialize(data)).await
}

fn not_found() -> Response {
    (StatusCode::NOT_FOUND, "Tidak ditemukan.").into_response()
}

async fn sale_detail(State(app): S, headers: HeaderMap, Path(id): Path<String>, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/transaksi").await);
    let db = app.pool.get().await?;
    let Some(s) = qy::sale(&**db, &id).await? else { return Ok(not_found()) };
    let lines = qy::sale_lines(&**db, &id).await?;
    render(&app, "sale.html", "transaksi", "Detail transaksi", Some(&m), &q, Value::from_serialize(json!({"sale": s, "lines": lines}))).await
}

async fn stock_page(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/stok").await);
    let db = app.pool.get().await?;
    let (search, cat, low) = (param(&q, "q"), param(&q, "kategori"), param(&q, "menipis") == "1");
    let items = qy::inventory(&**db, search, cat, low).await?;
    let value: i64 = items.iter().filter(|s| s.available > 0).map(|s| (s.available * s.average_cost + 50) / 100).sum();
    let low_count = items.iter().filter(|s| s.low).count();
    let data = json!({"items": items, "q": search, "category": cat, "categories": qy::categories(&**db).await?,
        "low_only": low, "value": value, "low_count": low_count});
    render(&app, "stock.html", "stok", "Stok", Some(&m), &q, Value::from_serialize(data)).await
}

async fn product_detail(State(app): S, headers: HeaderMap, Path(id): Path<String>, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/stok").await);
    let db = app.pool.get().await?;
    let Some(p) = qy::product(&**db, &id).await? else { return Ok(not_found()) };
    let data = json!({"p": p, "moves": qy::movements(&**db, &id, 100).await?, "receipts": qy::receipts(&**db, &id, 50).await?});
    let title = p.name.clone();
    render(&app, "product.html", "stok", &title, Some(&m), &q, Value::from_serialize(data)).await
}

async fn tickets_page(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/servis").await);
    let db = app.pool.get().await?;
    let (stage, search) = (param(&q, "tahap"), param(&q, "q"));
    let data = json!({"tickets": qy::tickets(&**db, stage, search, 300).await?, "stage": stage, "q": search,
        "stages": qy::stage_counts(&**db).await?});
    render(&app, "tickets.html", "servis", "Servis", Some(&m), &q, Value::from_serialize(data)).await
}

async fn ticket_detail(State(app): S, headers: HeaderMap, Path(id): Path<String>, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/servis").await);
    let db = app.pool.get().await?;
    let Some(t) = qy::ticket(&**db, &id).await? else { return Ok(not_found()) };
    let data = json!({"t": t, "parts": qy::ticket_parts(&**db, &id).await?});
    render(&app, "ticket.html", "servis", "Tiket servis", Some(&m), &q, Value::from_serialize(data)).await
}

/// Rentang hari [awal bulan, min(akhir bulan, besok)) untuk parameter ?bulan=YYYY-MM.
fn month_range(s: &str) -> (i64, i64, i64, u32) {
    let t = today();
    let (cy, cm, _) = fmt::civil(t);
    let (y, m) = fmt::parse_month(s).unwrap_or((cy, cm));
    let start = fmt::days_from_civil(y, m, 1);
    let next = if m == 12 { fmt::days_from_civil(y + 1, 1, 1) } else { fmt::days_from_civil(y, m + 1, 1) };
    let end = if next > t + 1 && start <= t { t + 1 } else { next };
    (start, end, y, m)
}

fn month_iso(y: i64, m: u32) -> String {
    format!("{y:04}-{m:02}")
}

async fn report_page(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/laporan").await);
    let db = app.pool.get().await?;
    let (start, end, y, mo) = month_range(param(&q, "bulan"));
    let days = qy::daily(&**db, start, end).await?;
    let next_month = if mo == 12 { (y + 1, 1) } else { (y, mo + 1) };
    let prev_month = if mo == 1 { (y - 1, 12) } else { (y, mo - 1) };
    let sum = qy::totals(&**db, fmt::day_start_ms(start), fmt::day_start_ms(fmt::days_from_civil(next_month.0, next_month.1, 1))).await?;
    let data = json!({"days": days, "sum": sum, "month": month_iso(y, mo),
        "month_label": format!("{} {y}", fmt::BULAN_PANJANG[mo as usize - 1]),
        "prev": month_iso(prev_month.0, prev_month.1), "next": month_iso(next_month.0, next_month.1)});
    render(&app, "report.html", "laporan", "Laporan", Some(&m), &q, Value::from_serialize(data)).await
}

async fn report_csv(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let _m = need!(me(&app, &headers, "/laporan").await);
    let db = app.pool.get().await?;
    let (start, end, y, mo) = month_range(param(&q, "bulan"));
    let mut out = String::from("tanggal,transaksi,penjualan,diskon,modal,laba_kotor,pendapatan_servis\n");
    for d in qy::daily(&**db, start, end).await? {
        out.push_str(&format!("{},{},{},{},{},{},{}\n", d.day, d.t.count, d.t.sales, d.t.discount, d.t.cost, d.t.profit, d.t.service));
    }
    Ok((
        [
            (header::CONTENT_TYPE, "text/csv; charset=utf-8".to_string()),
            (header::CONTENT_DISPOSITION, format!("attachment; filename=\"laporan-ajt-{}.csv\"", month_iso(y, mo))),
        ],
        out,
    )
        .into_response())
}

async fn audit_page(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/log").await);
    let db = app.pool.get().await?;
    let page: i64 = param(&q, "hal").parse().unwrap_or(1).max(1);
    let search = param(&q, "q");
    const PER: i64 = 100;
    let mut list = qy::audits(&**db, search, (page - 1) * PER, PER + 1).await?;
    let more = list.len() as i64 > PER;
    list.truncate(PER as usize);
    let data = json!({"events": list, "page": page, "more": more, "q": search});
    render(&app, "audit.html", "log", "Log aktivitas", Some(&m), &q, Value::from_serialize(data)).await
}

async fn devices_page(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/perangkat").await);
    let db = app.pool.get().await?;
    let host = headers.get(header::HOST).and_then(|v| v.to_str().ok()).unwrap_or("");
    let data = json!({"devices": qy::devices(&**db).await?, "code": param(&q, "kode"), "expires": param(&q, "sampai"),
        "server": format!("https://{host}")});
    render(&app, "devices.html", "perangkat", "Perangkat", Some(&m), &q, Value::from_serialize(data)).await
}

async fn new_pair_code(State(app): S, headers: HeaderMap, Form(f): Form<HashMap<String, String>>) -> R {
    let m = need!(me_post(&app, &headers, &f).await);
    let db = app.pool.get().await?;
    let (code, exp) = auth::create_pair_code(&**db, &m.user).await?;
    let secs = (exp + 7 * 3_600_000).rem_euclid(DAY_MS) / 1000;
    // Kode sekali pakai dan berlaku 10 menit, jadi aman ditampilkan lewat URL redirect.
    Ok(Redirect::to(&format!("/perangkat?kode={}&sampai={:02}.{:02}", urlenc(&code), secs / 3600, secs % 3600 / 60)).into_response())
}

async fn revoke_device(State(app): S, headers: HeaderMap, Path(id): Path<String>, Form(f): Form<HashMap<String, String>>) -> R {
    let _m = need!(me_post(&app, &headers, &f).await);
    let db = app.pool.get().await?;
    let n = db
        .execute("UPDATE devices SET revoked_at = $1, token_hash = NULL WHERE id = $2 AND revoked_at IS NULL", &[&now_ms(), &id])
        .await?;
    Ok(if n == 0 {
        back("/perangkat", "galat", "Perangkat tidak ditemukan atau sudah dicabut.")
    } else {
        back("/perangkat", "ok", "Akses perangkat dicabut. Data yang sudah terkirim tetap tersimpan.")
    })
}

async fn users_page(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let m = need!(me(&app, &headers, "/pengguna").await);
    let db = app.pool.get().await?;
    let data = json!({"users": qy::users(&**db).await?, "me": m.user});
    render(&app, "users.html", "pengguna", "Pengguna", Some(&m), &q, Value::from_serialize(data)).await
}

async fn save_user(State(app): S, headers: HeaderMap, Form(f): Form<HashMap<String, String>>) -> R {
    let m = need!(me_post(&app, &headers, &f).await);
    let name = f.get("nama").map(|s| s.trim().to_string()).unwrap_or_default();
    let pass = f.get("sandi").cloned().unwrap_or_default();
    if Some(&pass) != f.get("ulang") {
        return Ok(back("/pengguna", "galat", "Ulangi sandi tidak sama."));
    }
    let db = app.pool.get().await?;
    if let Err(e) = auth::set_password(&**db, &name, &pass).await {
        return Ok(back("/pengguna", "galat", &e));
    }
    let msg = if name.eq_ignore_ascii_case(&m.user) { "Sandi Anda diganti.".to_string() } else { format!("Pengguna {name} disimpan.") };
    Ok(back("/pengguna", "ok", &msg))
}

// ---------- API untuk HP ----------

fn jerr(status: StatusCode, msg: &str) -> Response {
    (status, Json(json!({"error": msg}))).into_response()
}

fn bearer(headers: &HeaderMap) -> String {
    headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .map(|s| s.trim().to_string())
        .unwrap_or_default()
}

async fn api_pair(State(app): S, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct Body {
        #[serde(default)]
        code: String,
        #[serde(default)]
        name: String,
    }
    if body.len() > 4096 {
        return Ok(jerr(StatusCode::PAYLOAD_TOO_LARGE, "Permintaan terlalu besar."));
    }
    let Ok(b) = serde_json::from_slice::<Body>(&body) else { return Ok(jerr(StatusCode::BAD_REQUEST, "Permintaan tidak valid.")) };
    let mut db = app.pool.get().await?;
    match auth::pair_device(&mut db, &b.code, &b.name).await {
        Ok((id, token)) => {
            eprintln!("perangkat baru {id} ({:?})", b.name);
            Ok(Json(json!({"deviceId": id, "token": token})).into_response())
        }
        Err(auth::PairError::BadCode) => Ok(jerr(StatusCode::FORBIDDEN, "kode pairing salah atau sudah kedaluwarsa")),
        Err(auth::PairError::Locked) => Ok(jerr(StatusCode::TOO_MANY_REQUESTS, "Terlalu banyak percobaan. Tunggu beberapa menit.")),
        Err(auth::PairError::Db(e)) => {
            eprintln!("pair: {e}");
            Ok(jerr(StatusCode::INTERNAL_SERVER_ERROR, "Server gagal mendaftarkan perangkat."))
        }
    }
}

async fn api_status(State(app): S, headers: HeaderMap) -> R {
    let db = app.pool.get().await?;
    match auth::device_for_token(&**db, &bearer(&headers)).await {
        Some(id) => Ok(Json(json!({"ok": true, "deviceId": id, "serverTime": now_ms()})).into_response()),
        None => Ok(jerr(StatusCode::UNAUTHORIZED, "Perangkat belum terdaftar atau aksesnya dicabut.")),
    }
}

const MAX_SYNC_BYTES: usize = 8 << 20;

async fn api_sync(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    let mut db = app.pool.get().await?;
    let Some(device) = auth::device_for_token(&**db, &bearer(&headers)).await else {
        return Ok(jerr(StatusCode::UNAUTHORIZED, "Perangkat belum terdaftar atau aksesnya dicabut."));
    };
    if body.len() > MAX_SYNC_BYTES {
        return Ok(jerr(StatusCode::PAYLOAD_TOO_LARGE, "Kiriman terlalu besar."));
    }
    let Ok(req) = serde_json::from_slice::<SyncRequest>(&body) else {
        return Ok(jerr(StatusCode::BAD_REQUEST, "Isi kiriman tidak valid."));
    };
    let now = now_ms();
    let tx = db.transaction().await?;
    match db::apply_changes(&tx, &device, now, &req.changes).await {
        Ok(()) => {}
        Err(ApplyError::Bad(msg)) => {
            eprintln!("sync {device}: {msg}");
            return Ok(jerr(StatusCode::BAD_REQUEST, &msg));
        }
        Err(ApplyError::Db(e)) => return Err(e.into()),
    }
    tx.execute("UPDATE devices SET last_sync_at = $1, last_seq = GREATEST(COALESCE(last_seq, 0), $2) WHERE id = $3", &[&now, &req.seq, &device])
        .await?;
    tx.commit().await?;
    Ok(Json(json!({"ok": true, "acked": req.seq, "applied": req.changes.len(), "serverTime": now})).into_response())
}

