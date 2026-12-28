//! API JSON untuk web admin (Svelte). Data toko hanya dibaca; yang bisa diubah dari web hanya akun web dan perangkat.
//! Semua endpoint butuh sesi masuk. POST butuh Origin yang sama dan token CSRF di header `x-csrf`.

use crate::auth::{self, now_ms};
use crate::dua_langkah;
use crate::fmt::{self, DAY_MS};
use crate::queries as qy;
use crate::web::{cookie, jerr, same_origin, App, WebError, R, S, SESSION_COOKIE};
use axum::body::Bytes;
use axum::extract::{Path, Query, State};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::IntoResponse;
use axum::routing::{get, post};
use axum::{Json, Router};
use serde_json::{json, Value};
use std::collections::HashMap;
use std::sync::Arc;

type Params = Query<HashMap<String, String>>;

pub fn routes() -> Router<Arc<App>> {
    Router::new()
        .route("/api/admin/sesi", get(sesi))
        .route("/api/admin/masuk", post(masuk))
        .route("/api/admin/keluar", post(keluar))
        .route("/api/admin/ringkasan", get(ringkasan))
        .route("/api/admin/transaksi", get(transaksi))
        .route("/api/admin/transaksi/{id}", get(transaksi_detail))
        .route("/api/admin/cari-nomor", get(cari_nomor))
        .route("/api/admin/kas", get(kas))
        .route("/api/admin/stok", get(stok))
        .route("/api/admin/stok/{id}", get(stok_detail))
        .route("/api/admin/servis", get(servis))
        .route("/api/admin/servis/{id}", get(servis_detail))
        .route("/api/admin/pelanggan", get(pelanggan))
        .route("/api/admin/laporan", get(laporan))
        .route("/api/admin/laporan.csv", get(laporan_csv))
        .route("/api/admin/log", get(log))
        .route("/api/admin/perangkat", get(perangkat))
        .route("/api/admin/perangkat/kode", post(kode))
        .route("/api/admin/perangkat/{id}/cabut", post(cabut))
        .merge(crate::api_akses::routes())
        .merge(crate::dua_langkah::routes())
        .merge(crate::kabar::routes())
}

// ---------- sesi ----------

pub(crate) struct Me {
    pub user: String,
    pub session: String,
    pub acc: crate::akses::Access,
}

/// Akun web yang masuk dan punya izin web admin (peran diatur di Pengaturan > Akun).
pub(crate) async fn me(app: &App, headers: &HeaderMap) -> Result<Me, axum::response::Response> {
    let session = cookie(headers, SESSION_COOKIE).unwrap_or_default();
    let db = app.pool.get().await.map_err(|e| WebError::from(e).into_response())?;
    let user = match auth::session_user(&**db, &session).await {
        // Sesi tanpa dua langkah (dibuat lewat Tailscale) tidak berlaku di alamat publik.
        Some((user, mfa)) if mfa || !dua_langkah::is_public(headers) => user,
        _ => return Err(jerr(StatusCode::UNAUTHORIZED, "Silakan masuk.")),
    };
    match crate::akses::access(&**db, &user).await.map_err(|e| WebError::from(e).into_response())? {
        Some(acc) if acc.can("web_admin") => Ok(Me { user, session, acc }),
        _ => Err(jerr(StatusCode::FORBIDDEN, "Akun ini tidak punya akses web admin. Hubungi pemilik toko.")),
    }
}

/// Seperti me_post, ditambah izin mengatur akun, peran, setelan toko, dan HP.
pub(crate) async fn me_admin(app: &App, headers: &HeaderMap) -> Result<Me, axum::response::Response> {
    let m = me_post(app, headers).await?;
    if !m.acc.can("admin_kelola") {
        return Err(jerr(StatusCode::FORBIDDEN, "Hanya akun dengan izin mengatur akun dan setelan yang bisa melakukan ini."));
    }
    Ok(m)
}

pub(crate) async fn me_post(app: &App, headers: &HeaderMap) -> Result<Me, axum::response::Response> {
    let m = me(app, headers).await?;
    let token = headers.get("x-csrf").and_then(|v| v.to_str().ok()).unwrap_or("");
    let ok: bool = subtle::ConstantTimeEq::ct_eq(token.as_bytes(), auth::csrf_for(&m.session).as_bytes()).into();
    if !ok || !same_origin(headers) {
        return Err(jerr(StatusCode::FORBIDDEN, "Permintaan ditolak. Muat ulang halaman lalu coba lagi."));
    }
    Ok(m)
}

#[macro_export]
macro_rules! need {
    ($e:expr) => {
        match $e {
            Ok(v) => v,
            Err(r) => return Ok(r),
        }
    };
}

fn ok(v: Value) -> R {
    Ok(Json(v).into_response())
}

fn is_json(headers: &HeaderMap) -> bool {
    headers.get(header::CONTENT_TYPE).and_then(|v| v.to_str().ok()).map(|v| v.starts_with("application/json")).unwrap_or(false)
}

fn param<'a>(q: &'a HashMap<String, String>, k: &str) -> &'a str {
    q.get(k).map(|s| s.trim()).unwrap_or("")
}

async fn sesi(State(app): S, headers: HeaderMap) -> R {
    let m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let devices = qy::devices(&**db).await?;
    ok(json!({
        "user": m.user, "name": m.acc.name, "role": m.acc.role_name, "izin": m.acc.permissions,
        "csrf": auth::csrf_for(&m.session), "now": now_ms(),
        "store": qy::store(&**db).await?, "last_sync": qy::last_sync(&**db).await,
        "active_devices": devices.iter().filter(|d| d.revoked_at.is_none()).count(),
        "activity": qy::last_activity(&**db).await?,
    }))
}

async fn masuk(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct B {
        #[serde(default)]
        nama: String,
        #[serde(default)]
        sandi: String,
        #[serde(default)]
        kode: String,
    }
    // JSON + Origin sama: formulir dari situs lain tidak bisa mengirim permintaan ini.
    if !same_origin(&headers) || !is_json(&headers) {
        return Ok(jerr(StatusCode::FORBIDDEN, "Permintaan ditolak."));
    }
    let Ok(b) = serde_json::from_slice::<B>(&body) else { return Ok(jerr(StatusCode::BAD_REQUEST, "Permintaan tidak valid.")) };
    let db = app.pool.get().await?;
    let public = dua_langkah::is_public(&headers);
    let ip = dua_langkah::client_ip(&headers);
    let name = b.nama.trim().to_lowercase();
    let (lock, lock_ms) = if public { (format!("web-publik:{name}"), auth::PUBLIC_LOCKOUT_MS) } else { (name.clone(), 5 * 60 * 1000) };
    let ip_lock = format!("ip:{ip}");
    let denied = |msg: &str| Ok(jerr(StatusCode::UNAUTHORIZED, msg));
    if public && auth::locked(&**db, &ip_lock).await {
        return denied(auth::LOCKED);
    }
    let user = match auth::check_login_keyed(&**db, &b.nama, &b.sandi, &lock, lock_ms).await {
        Ok(user) => user,
        Err(e) => {
            if e != auth::LOCKED {
                dua_langkah::log(&**db, &name, &ip, "sandi salah").await;
                if public {
                    auth::note_failure(&**db, &ip_lock, 10, auth::PUBLIC_LOCKOUT_MS).await;
                }
            }
            return denied(&e);
        }
    };
    if !crate::akses::access(&**db, &user).await?.map(|a| a.can("web_admin")).unwrap_or(false) {
        return Ok(jerr(StatusCode::FORBIDDEN, "Akun ini hanya untuk aplikasi kasir. Hubungi pemilik toko untuk akses web admin."));
    }
    let mfa = dua_langkah::enabled(&**db, &user).await?;
    if mfa {
        // Batas tebakan kode terpisah dari sandi: sandi yang benar tidak menghapus hitungan tebakan kode.
        let code_lock = format!("kode:{}", user.to_lowercase());
        if auth::locked(&**db, &code_lock).await {
            return denied(auth::LOCKED);
        }
        if b.kode.trim().is_empty() {
            return Ok((StatusCode::UNAUTHORIZED, Json(json!({"error": "Masukkan kode dari aplikasi authenticator.", "perlu_kode": true}))).into_response());
        }
        if !dua_langkah::verify(&**db, &user, &b.kode).await? {
            auth::note_failure(&**db, &code_lock, auth::MAX_LOGIN_FAILURE, auth::PUBLIC_LOCKOUT_MS).await;
            dua_langkah::log(&**db, &user, &ip, "kode salah").await;
            return Ok((StatusCode::UNAUTHORIZED, Json(json!({"error": "Kode salah atau sudah dipakai.", "perlu_kode": true}))).into_response());
        }
        db.execute("DELETE FROM login_failures WHERE key = $1", &[&code_lock]).await?;
    } else if public {
        return Ok(jerr(StatusCode::FORBIDDEN, "Akun ini belum memakai verifikasi dua langkah. Aktifkan dulu lewat alamat Tailscale di Pengaturan > Keamanan."));
    }
    let ms = if public { auth::PUBLIC_SESSION_MS } else { auth::SESSION_MS };
    let token = auth::create_session(&**db, &user, mfa, ms).await?;
    dua_langkah::log(&**db, &user, &ip, "berhasil").await;
    let secure = public || headers.get("x-forwarded-proto").map(|v| v == "https").unwrap_or(false);
    let c = format!("{SESSION_COOKIE}={token}; Path=/; HttpOnly; SameSite=Strict; Max-Age={}{}", ms / 1000, if secure { "; Secure" } else { "" });
    Ok(([(header::SET_COOKIE, c)], Json(json!({"ok": true}))).into_response())
}

async fn keluar(State(app): S, headers: HeaderMap) -> R {
    let m = need!(me_post(&app, &headers).await);
    let db = app.pool.get().await?;
    db.execute("DELETE FROM sessions WHERE token_hash = $1", &[&auth::hash_token(&m.session)]).await?;
    let c = format!("{SESSION_COOKIE}=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");
    Ok(([(header::SET_COOKIE, c)], Json(json!({"ok": true}))).into_response())
}

// ---------- ringkasan ----------

const HARI_PANJANG: [&str; 7] = ["Minggu", "Senin", "Selasa", "Rabu", "Kamis", "Jumat", "Sabtu"];

fn weekday(day: i64) -> usize {
    (day + 4).rem_euclid(7) as usize // 1970-01-01 = Kamis
}

fn month_start(day: i64) -> (i64, i64, u32) {
    let (y, m, _) = fmt::civil(day);
    (fmt::days_from_civil(y, m, 1), y, m)
}

fn prev_month(y: i64, m: u32) -> (i64, u32) {
    if m == 1 { (y - 1, 12) } else { (y, m - 1) }
}

fn next_month(y: i64, m: u32) -> (i64, u32) {
    if m == 12 { (y + 1, 1) } else { (y, m + 1) }
}

/// Sale ditambah baris notanya.
async fn with_lines(db: &impl tokio_postgres::GenericClient, sales: Vec<qy::SaleRow>) -> Result<Vec<Value>, tokio_postgres::Error> {
    let ids: Vec<String> = sales.iter().map(|s| s.id.clone()).collect();
    let mut lines = qy::lines_for(db, &ids).await?;
    let mut returns = qy::returns_for(db, &ids).await?;
    Ok(sales
        .into_iter()
        .map(|s| {
            let l = lines.remove(&s.id).unwrap_or_default();
            let mut v = serde_json::to_value(&s).unwrap_or_default();
            v["lines"] = serde_json::to_value(l).unwrap_or_default();
            v["returns"] = Value::Array(returns.remove(&s.id).unwrap_or_default());
            v
        })
        .collect())
}

async fn ringkasan(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let now = now_ms();
    let t = fmt::wib_day(now);
    let ds = fmt::day_start_ms;
    let period = match param(&q, "periode") {
        p @ ("minggu" | "bulan") => p,
        _ => "hari",
    };
    // Rentang sekarang dan pembanding yang adil (panjang sama).
    let (cur, base, base_label) = match period {
        "minggu" => ((ds(t - 6), ds(t + 1)), (ds(t - 13), ds(t - 6)), "7 hari sebelumnya".to_string()),
        "bulan" => {
            let (start, y, m) = month_start(t);
            let (py, pm) = prev_month(y, m);
            let pstart = fmt::days_from_civil(py, pm, 1);
            let pend = (pstart + (t + 1 - start)).min(start);
            (
                (ds(start), ds(t + 1)),
                (ds(pstart), ds(pend)),
                format!("1–{} {}", pend - pstart, fmt::BULAN_PANJANG[pm as usize - 1]),
            )
        }
        _ => ((ds(t), now), (ds(t - 7), ds(t - 7) + (now - ds(t))), format!("{} lalu pada jam yang sama", HARI_PANJANG[weekday(t)])),
    };
    let totals = qy::totals(&**db, cur.0, cur.1).await?;
    let base_totals = qy::totals(&**db, base.0, base.1).await?;

    let points: Vec<Value> = if period == "hari" {
        let today = qy::sales(&**db, ds(t), ds(t + 1), "", 5000).await?;
        let hour_now = ((now - ds(t)) / 3_600_000) as i64;
        let mut hours = vec![(0i64, 0i64); 24];
        for s in today.iter().filter(|s| s.voided_at.is_none()) {
            let h = (((s.created_at - ds(t)) / 3_600_000).clamp(0, 23)) as usize;
            hours[h].0 += s.total;
            hours[h].1 += s.profit;
        }
        let first = hours.iter().position(|h| h.0 != 0).map(|h| h as i64).unwrap_or(8).min(8);
        let last = hours.iter().rposition(|h| h.0 != 0).map(|h| h as i64).unwrap_or(20).max(20).max(hour_now);
        (first..=last.min(23))
            .map(|h| json!({"key": h, "value": hours[h as usize].0, "profit": hours[h as usize].1, "future": h > hour_now}))
            .collect()
    } else {
        let from = fmt::wib_day(cur.0);
        qy::daily(&**db, from, t + 1).await?.iter().map(|d| json!({"key": d.day, "value": d.t.sales, "profit": d.t.profit, "future": false})).collect()
    };

    let recent = qy::sales(&**db, 0, now + DAY_MS, "", 6).await?;
    let voided: Vec<Value> = qy::sales(&**db, ds(t - 1), ds(t + 1), "", 200)
        .await?
        .into_iter()
        .filter(|s| s.voided_at.is_some())
        .map(|s| json!({"id": s.id, "total": s.total, "by": if s.voided_by.is_empty() { s.operator } else { s.voided_by }, "reason": s.void_reason}))
        .collect();
    ok(json!({
        "now": now, "period": period, "totals": totals, "base": base_totals, "base_label": base_label,
        "granularity": if period == "hari" { "jam" } else { "hari" }, "points": points,
        "recent": with_lines(&**db, recent).await?,
        "low_stock": qy::inventory(&**db, "", "", true).await?,
        "tickets": qy::open_tickets(&**db).await?,
        "voided": voided,
    }))
}

// ---------- transaksi ----------

async fn transaksi(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let t = fmt::wib_day(now_ms());
    let mut from = fmt::parse_day(param(&q, "dari")).unwrap_or(t);
    let mut to = fmt::parse_day(param(&q, "sampai")).unwrap_or(t);
    if to < from {
        std::mem::swap(&mut from, &mut to);
    }
    const CAP: i64 = 2000;
    let list = qy::sales(&**db, fmt::day_start_ms(from), fmt::day_start_ms(to + 1), param(&q, "petugas"), CAP).await?;
    let capped = list.len() as i64 == CAP;
    ok(json!({
        "from": fmt::iso_day(from), "to": fmt::iso_day(to), "today": fmt::iso_day(t), "capped": capped,
        "operators": qy::operators(&**db).await?, "sales": with_lines(&**db, list).await?,
    }))
}

async fn transaksi_detail(State(app): S, headers: HeaderMap, Path(id): Path<String>) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let Some(s) = qy::sale(&**db, &id).await? else { return Ok(jerr(StatusCode::NOT_FOUND, "Transaksi tidak ditemukan.")) };
    let mut v = with_lines(&**db, vec![s]).await?;
    ok(json!({"sale": v.pop()}))
}

/// Lacak nomor di struk pelanggan: nomor resmi (PJ-/SV-) atau sementara (S-), tanpa batas tanggal.
async fn cari_nomor(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let _m = need!(me(&app, &headers).await);
    let term = param(&q, "q").trim();
    if term.chars().count() < 3 {
        return ok(json!({"sales": [], "tickets": []}));
    }
    const CAP: i64 = 20;
    let db = app.pool.get().await?;
    let sales = qy::sales_by_number(&**db, term, CAP).await?;
    ok(json!({"sales": with_lines(&**db, sales).await?, "tickets": qy::tickets_by_number(&**db, term, CAP).await?}))
}

// ---------- kas ----------

/// Laci uang toko: saldo menurut sistem, ringkasan per hari (termasuk yang belum dihitung), dan uang di luar penjualan biasa.
async fn kas(State(app): S, headers: HeaderMap) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let now = now_ms();
    let start = fmt::wib_day(now) - 30;
    let mut v = crate::kas::state(&**db, start, now).await?;
    v["entries"] = Value::Array(crate::kas::entries(&**db, fmt::day_start_ms(start), 300).await?);
    v["now"] = json!(now);
    ok(v)
}

// ---------- stok ----------

async fn stok(State(app): S, headers: HeaderMap) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    ok(json!({"items": qy::inventory(&**db, "", "", false).await?, "categories": qy::categories(&**db).await?}))
}

async fn stok_detail(State(app): S, headers: HeaderMap, Path(id): Path<String>) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let Some(p) = qy::product(&**db, &id).await? else { return Ok(jerr(StatusCode::NOT_FOUND, "Barang tidak ditemukan.")) };
    // Saldo setelah tiap mutasi, dihitung mundur dari stok sekarang.
    let mut balance = p.stock;
    let moves: Vec<Value> = qy::movements(&**db, &id, 60)
        .await?
        .into_iter()
        .map(|m| {
            let v = json!({"created_at": m.created_at, "delta": m.delta, "kind": m.kind, "reference": m.reference, "operator": m.operator, "balance": balance});
            balance -= m.delta;
            v
        })
        .collect();
    ok(json!({"item": p, "movements": moves, "receipts": qy::receipts(&**db, &id, 20).await?}))
}

// ---------- servis & pelanggan ----------

async fn servis(State(app): S, headers: HeaderMap) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let t = fmt::wib_day(now_ms());
    let (start, ..) = month_start(t);
    let (count, income) = qy::collected(&**db, fmt::day_start_ms(start), fmt::day_start_ms(t + 1)).await?;
    ok(json!({
        "now": now_ms(), "tickets": qy::open_tickets(&**db).await?, "reserved_value": qy::reserved_value(&**db).await?,
        "collected_month": {"count": count, "income": income},
    }))
}

async fn servis_detail(State(app): S, headers: HeaderMap, Path(id): Path<String>) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let Some(t) = qy::ticket(&**db, &id).await? else { return Ok(jerr(StatusCode::NOT_FOUND, "Tiket tidak ditemukan.")) };
    ok(json!({"ticket": t, "parts": qy::ticket_parts(&**db, &id).await?, "history": qy::audits_for(&**db, &id).await?}))
}

/// Pelanggan dikumpulkan dari tiket servis (penjualan di kasir tidak mencatat pembeli), per nomor HP atau nama.
async fn pelanggan(State(app): S, headers: HeaderMap) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let mut order: Vec<String> = Vec::new();
    let mut groups: HashMap<String, Value> = HashMap::new();
    for t in qy::all_tickets(&**db, 5000).await? {
        let digits: String = t.phone.chars().filter(|c| c.is_ascii_digit()).collect();
        let key = if digits.len() >= 6 { digits } else { format!("n:{}", t.customer.trim().to_lowercase()) };
        let visit = json!({"id": t.id, "at": t.created_at, "device": t.device, "stage": t.stage, "price": t.price});
        let paid = if t.stage == "COLLECTED" { t.price.unwrap_or(0) } else { 0 };
        let g = groups.entry(key.clone()).or_insert_with(|| {
            order.push(key.clone());
            json!({"key": key, "name": t.customer, "phone": t.phone, "address": t.address, "visits": [], "spent": 0})
        });
        g["visits"].as_array_mut().map(|v| v.push(visit));
        g["spent"] = json!(g["spent"].as_i64().unwrap_or(0) + paid);
        if g["address"].as_str().unwrap_or("").is_empty() && !t.address.is_empty() {
            g["address"] = json!(t.address);
        }
    }
    let list: Vec<Value> = order.into_iter().filter_map(|k| groups.remove(&k)).collect();
    ok(json!({"customers": list}))
}

// ---------- laporan ----------

/// Rentang hari [awal bulan, min(akhir bulan, besok)) untuk ?bulan=YYYY-MM.
fn month_range(s: &str) -> (i64, i64, i64, u32) {
    let t = fmt::wib_day(now_ms());
    let (cy, cm, _) = fmt::civil(t);
    let (y, m) = fmt::parse_month(s).unwrap_or((cy, cm));
    let start = fmt::days_from_civil(y, m, 1);
    let (ny, nm) = next_month(y, m);
    let next = fmt::days_from_civil(ny, nm, 1);
    let end = if next > t + 1 && start <= t { t + 1 } else { next };
    (start, end, y, m)
}

async fn laporan(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let (start, end, y, m) = month_range(param(&q, "bulan"));
    let ds = fmt::day_start_ms;
    let (py, pm) = prev_month(y, m);
    let pstart = fmt::days_from_civil(py, pm, 1);
    let pend = (pstart + (end - start)).min(start);
    let (vc, vt) = qy::voided(&**db, ds(start), ds(end)).await?;
    let (cc, ci) = qy::collected(&**db, ds(start), ds(end)).await?;
    let (ny, nm) = next_month(y, m);
    let t = fmt::wib_day(now_ms());
    ok(json!({
        "month": format!("{y:04}-{m:02}"), "label": format!("{} {y}", fmt::BULAN_PANJANG[m as usize - 1]),
        "span_label": format!("1–{} {}", end - start, fmt::BULAN_PANJANG[m as usize - 1]),
        "base_label": format!("1–{} {}", pend - pstart, fmt::BULAN_PANJANG[pm as usize - 1]),
        "prev": format!("{py:04}-{pm:02}"),
        "next": if fmt::days_from_civil(ny, nm, 1) <= t { Some(format!("{ny:04}-{nm:02}")) } else { None },
        "days": qy::daily(&**db, start, end).await?,
        "sum": qy::totals(&**db, ds(start), ds(end)).await?,
        "base": qy::totals(&**db, ds(pstart), ds(pend)).await?,
        "categories": qy::by_category(&**db, ds(start), ds(end)).await?,
        "payments": qy::by_payment(&**db, ds(start), ds(end)).await?,
        "voided": {"count": vc, "total": vt},
        "collected": {"count": cc, "income": ci},
    }))
}

async fn laporan_csv(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let (start, end, y, m) = month_range(param(&q, "bulan"));
    let mut out = String::from("tanggal,transaksi,penjualan,diskon,modal,laba_kotor,pendapatan_servis,retur\n");
    for d in qy::daily(&**db, start, end).await? {
        out.push_str(&format!("{},{},{},{},{},{},{},{}\n", d.day, d.t.count, d.t.sales, d.t.discount, d.t.cost, d.t.profit, d.t.service, d.t.returned));
    }
    Ok((
        [
            (header::CONTENT_TYPE, "text/csv; charset=utf-8".to_string()),
            (header::CONTENT_DISPOSITION, format!("attachment; filename=\"laporan-ajt-{y:04}-{m:02}.csv\"")),
        ],
        out,
    )
        .into_response())
}

// ---------- pengaturan ----------

async fn log(State(app): S, headers: HeaderMap, Query(q): Params) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let page: i64 = param(&q, "hal").parse().unwrap_or(1).clamp(1, 10_000);
    const PER: i64 = 100;
    let mut list = qy::audits(&**db, param(&q, "q"), (page - 1) * PER, PER + 1).await?;
    let more = list.len() as i64 > PER;
    list.truncate(PER as usize);
    ok(json!({"events": list, "page": page, "more": more}))
}

async fn perangkat(State(app): S, headers: HeaderMap) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let host = headers.get(header::HOST).and_then(|v| v.to_str().ok()).unwrap_or("");
    ok(json!({"devices": qy::devices(&**db).await?, "server": format!("https://{host}"), "now": now_ms()}))
}

async fn kode(State(app): S, headers: HeaderMap) -> R {
    let m = need!(me_admin(&app, &headers).await);
    let db = app.pool.get().await?;
    let (code, exp) = auth::create_pair_code(&**db, &m.user).await?;
    ok(json!({"code": code, "expires_at": exp, "now": now_ms()}))
}

async fn cabut(State(app): S, headers: HeaderMap, Path(id): Path<String>) -> R {
    let _m = need!(me_admin(&app, &headers).await);
    let db = app.pool.get().await?;
    let n = db
        .execute("UPDATE devices SET revoked_at = $1, token_hash = NULL WHERE id = $2 AND revoked_at IS NULL", &[&now_ms(), &id])
        .await?;
    if n == 0 {
        return Ok(jerr(StatusCode::NOT_FOUND, "Perangkat tidak ditemukan atau sudah dicabut."));
    }
    ok(json!({"ok": true}))
}
