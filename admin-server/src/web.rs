//! Router: aplikasi web admin (Svelte, berkas statis), API JSON admin (lihat api.rs), dan API sinkron untuk HP.
//! Kontrak API sinkron sama dengan versi sebelumnya, jadi aplikasi AJT POS 0.8.0 tidak perlu diubah.

use crate::auth::{self, now_ms};
use crate::db::{self, ApplyError, SyncRequest};
use axum::body::Bytes;
use axum::extract::{Path, State};
use axum::http::{header, HeaderMap, HeaderValue, StatusCode};
use axum::response::{IntoResponse, Redirect, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use deadpool_postgres::Pool;
use serde_json::json;
use std::path::PathBuf;
use std::sync::Arc;

pub struct App {
    pub pool: Pool,
    /// Folder hasil build Svelte (index.html + assets/).
    pub web_dir: PathBuf,
    /// Folder APK pembaruan: terbaru.json + berkas APK yang disebutnya (lihat terbitkan-apk.sh).
    pub apk_dir: PathBuf,
    /// Kunci pendaftaran otomatis HP (kosong = pendaftaran otomatis mati, hanya kode pairing).
    pub enroll_key: String,
}

pub type S = State<Arc<App>>;
pub const SESSION_COOKIE: &str = "ajt_sesi";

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
        jerr(StatusCode::INTERNAL_SERVER_ERROR, "Terjadi kesalahan di server. Coba lagi sebentar.")
    }
}

pub type R = Result<Response, WebError>;

pub fn router(app: Arc<App>) -> Router {
    Router::new()
        .route("/", get(index))
        .route("/assets/{file}", get(asset))
        // Alamat halaman lama tetap bisa dibuka dari bookmark.
        .route("/masuk", get(|| async { Redirect::to("/") }))
        .route("/{page}", get(old_page))
        .merge(crate::api::routes())
        .merge(crate::hp::routes())
        .route("/api/v1/pair", post(api_pair))
        .route("/api/v1/daftar", post(api_enroll))
        .route("/api/v1/sync", post(api_sync))
        .route("/api/v1/status", get(api_status))
        .route("/api/v1/aplikasi/terbaru", get(api_app_latest))
        .route("/api/v1/aplikasi/unduh", get(api_app_download))
        .route("/sehat", get(|| async { "ok\n" }))
        .layer(axum::extract::DefaultBodyLimit::max(MAX_SYNC_BYTES))
        .layer(axum::middleware::from_fn(https_only))
        .layer(axum::middleware::map_response(security_headers))
        .with_state(app)
}

/// Cloudflare juga menerima http://. Permintaan itu dialihkan ke https sebelum diproses, supaya sandi tidak dikirim tanpa enkripsi.
async fn https_only(req: axum::extract::Request, next: axum::middleware::Next) -> Response {
    let plain = req.headers().get("cf-visitor").and_then(|v| v.to_str().ok()).is_some_and(|v| v.replace(' ', "").contains("\"scheme\":\"http\""));
    if plain {
        let host = req.headers().get(header::HOST).and_then(|v| v.to_str().ok()).unwrap_or("");
        let path = req.uri().path_and_query().map_or("/", |p| p.as_str());
        return Redirect::permanent(&format!("https://{host}{path}")).into_response();
    }
    next.run(req).await
}

async fn security_headers(mut res: Response) -> Response {
    let h = res.headers_mut();
    h.insert(
        "content-security-policy",
        HeaderValue::from_static(
            "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; font-src 'self' data:; img-src 'self' data:; \
             connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'",
        ),
    );
    // Browser mengabaikan HSTS untuk http, jadi aman dikirim selalu.
    h.insert("strict-transport-security", HeaderValue::from_static("max-age=31536000"));
    h.insert("x-content-type-options", HeaderValue::from_static("nosniff"));
    h.insert("referrer-policy", HeaderValue::from_static("same-origin"));
    h.entry(header::CACHE_CONTROL).or_insert(HeaderValue::from_static("no-store"));
    res
}

// ---------- berkas aplikasi web ----------

async fn index(State(app): S) -> Response {
    match tokio::fs::read(app.web_dir.join("index.html")).await {
        Ok(b) => ([(header::CONTENT_TYPE, "text/html; charset=utf-8")], b).into_response(),
        Err(e) => {
            eprintln!("index.html tidak terbaca di {}: {e}", app.web_dir.display());
            (StatusCode::SERVICE_UNAVAILABLE, "Aplikasi web belum dipasang di server.").into_response()
        }
    }
}

async fn asset(State(app): S, Path(file): Path<String>) -> Response {
    let safe = !file.is_empty() && !file.starts_with('.') && file.bytes().all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b));
    let kind = match file.rsplit_once('.').map(|(_, e)| e) {
        Some("js") => "text/javascript; charset=utf-8",
        Some("css") => "text/css; charset=utf-8",
        Some("woff2") => "font/woff2",
        Some("svg") => "image/svg+xml",
        Some("png") => "image/png",
        _ => "",
    };
    if !safe || kind.is_empty() {
        return (StatusCode::NOT_FOUND, "Tidak ditemukan.").into_response();
    }
    match tokio::fs::read(app.web_dir.join("assets").join(&file)).await {
        // Nama berkas memuat hash isi dari Vite, jadi boleh disimpan lama.
        Ok(b) => ([(header::CONTENT_TYPE, kind), (header::CACHE_CONTROL, "public, max-age=31536000, immutable")], b).into_response(),
        Err(_) => (StatusCode::NOT_FOUND, "Tidak ditemukan.").into_response(),
    }
}

async fn old_page(Path(page): Path<String>) -> Response {
    let to = match page.as_str() {
        "transaksi" | "stok" | "servis" | "laporan" | "pelanggan" | "pengaturan" => format!("/#{page}"),
        "log" => "/#pengaturan/log".into(),
        "perangkat" => "/#pengaturan/perangkat".into(),
        "pengguna" => "/#pengaturan/pengguna".into(),
        _ => return (StatusCode::NOT_FOUND, "Tidak ditemukan.").into_response(),
    };
    Redirect::to(&to).into_response()
}

// ---------- bantuan bersama ----------

pub fn cookie(headers: &HeaderMap, name: &str) -> Option<String> {
    headers.get_all(header::COOKIE).iter().filter_map(|v| v.to_str().ok()).flat_map(|v| v.split(';')).find_map(|p| {
        let (k, v) = p.trim().split_once('=')?;
        (k == name).then(|| v.to_string())
    })
}

pub fn same_origin(headers: &HeaderMap) -> bool {
    let Some(origin) = headers.get(header::ORIGIN).and_then(|v| v.to_str().ok()) else {
        // Tanpa Origin: hanya terima bila browser sendiri menyatakan permintaan satu situs (atau bukan dari browser).
        return headers.get("sec-fetch-site").map(|v| v == "same-origin" || v == "none").unwrap_or(true);
    };
    if origin == "null" {
        // Sebagian browser mengirim Origin: null (mis. karena kebijakan referrer); percayai Sec-Fetch-Site dari browser.
        return headers.get("sec-fetch-site").map(|v| v == "same-origin").unwrap_or(false);
    }
    let host = headers.get(header::HOST).and_then(|v| v.to_str().ok()).unwrap_or("");
    origin.split_once("://").map(|(_, h)| h == host).unwrap_or(false)
}

pub fn jerr(status: StatusCode, msg: &str) -> Response {
    (status, Json(json!({"error": msg}))).into_response()
}

// ---------- API untuk HP ----------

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
        Err(auth::PairError::BadCode) => Ok(jerr(StatusCode::FORBIDDEN, "Kode pairing salah atau sudah kedaluwarsa. Buat kode baru di web admin.")),
        Err(auth::PairError::Locked) => Ok(jerr(StatusCode::TOO_MANY_REQUESTS, "Terlalu banyak percobaan. Tunggu beberapa menit.")),
        Err(auth::PairError::Db(e)) => {
            eprintln!("pair: {e}");
            Ok(jerr(StatusCode::INTERNAL_SERVER_ERROR, "Server gagal mendaftarkan perangkat."))
        }
    }
}

async fn api_enroll(State(app): S, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct Body {
        #[serde(default)]
        key: String,
        #[serde(default)]
        name: String,
    }
    if app.enroll_key.is_empty() {
        return Ok(jerr(StatusCode::FORBIDDEN, "Pendaftaran otomatis tidak aktif. Pakai kode pairing dari web admin."));
    }
    if body.len() > 4096 {
        return Ok(jerr(StatusCode::PAYLOAD_TOO_LARGE, "Permintaan terlalu besar."));
    }
    let Ok(b) = serde_json::from_slice::<Body>(&body) else { return Ok(jerr(StatusCode::BAD_REQUEST, "Permintaan tidak valid.")) };
    let mut db = app.pool.get().await?;
    match auth::enroll_device(&mut db, &app.enroll_key, &b.key, &b.name).await {
        Ok((id, token)) => {
            eprintln!("perangkat baru (otomatis) {id} ({:?})", b.name);
            Ok(Json(json!({"deviceId": id, "token": token})).into_response())
        }
        Err(auth::PairError::BadCode) => Ok(jerr(StatusCode::FORBIDDEN, "Aplikasi ini tidak dikenali server. Pakai kode pairing dari web admin.")),
        Err(auth::PairError::Locked) => Ok(jerr(StatusCode::TOO_MANY_REQUESTS, "Terlalu banyak pendaftaran. Tunggu sebentar lalu coba lagi.")),
        Err(auth::PairError::Db(e)) => {
            eprintln!("daftar: {e}");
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
    if !crate::pusat::legacy_allowed(&**db, &device).await? {
        return Ok(jerr(StatusCode::FORBIDDEN, "Versi aplikasi ini sudah tidak bisa mengirim data. Perbarui aplikasi, lalu login."));
    }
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

// ---------- pembaruan aplikasi HP ----------

/// Isi terbaru.json yang ditulis terbitkan-apk.sh.
#[derive(serde::Deserialize, serde::Serialize)]
#[serde(rename_all = "camelCase")]
struct LatestApk {
    version_code: i64,
    version_name: String,
    file: String,
    size: u64,
    sha256: String,
    #[serde(default)]
    notes: String,
    #[serde(default)]
    published_at: i64,
}

async fn read_latest(app: &App) -> Option<LatestApk> {
    let text = tokio::fs::read(app.apk_dir.join("terbaru.json")).await.ok()?;
    let latest: LatestApk = match serde_json::from_slice(&text) {
        Ok(l) => l,
        Err(e) => {
            eprintln!("terbaru.json tidak valid: {e}");
            return None;
        }
    };
    // Hanya nama berkas biasa di dalam folder APK.
    let safe = latest.file.ends_with(".apk") && !latest.file.starts_with('.') && latest.file.bytes().all(|b| b.is_ascii_alphanumeric() || b"._-".contains(&b));
    safe.then_some(latest)
}

async fn device_ok(app: &App, headers: &HeaderMap) -> Result<bool, WebError> {
    let db = app.pool.get().await?;
    Ok(auth::device_for_token(&**db, &bearer(headers)).await.is_some())
}

async fn api_app_latest(State(app): S, headers: HeaderMap) -> R {
    if !device_ok(&app, &headers).await? {
        return Ok(jerr(StatusCode::UNAUTHORIZED, "Perangkat belum terdaftar atau aksesnya dicabut."));
    }
    match read_latest(&app).await {
        Some(l) => Ok(Json(l).into_response()),
        None => Ok(jerr(StatusCode::NOT_FOUND, "Belum ada pembaruan aplikasi di server.")),
    }
}

async fn api_app_download(State(app): S, headers: HeaderMap) -> R {
    if !device_ok(&app, &headers).await? {
        return Ok(jerr(StatusCode::UNAUTHORIZED, "Perangkat belum terdaftar atau aksesnya dicabut."));
    }
    let Some(l) = read_latest(&app).await else { return Ok(jerr(StatusCode::NOT_FOUND, "Belum ada pembaruan aplikasi di server.")) };
    match tokio::fs::read(app.apk_dir.join(&l.file)).await {
        Ok(b) if b.len() as u64 == l.size => Ok((
            [
                (header::CONTENT_TYPE, HeaderValue::from_static("application/vnd.android.package-archive")),
                (header::CONTENT_DISPOSITION, HeaderValue::from_static("attachment; filename=\"ajt-pos.apk\"")),
            ],
            b,
        )
            .into_response()),
        Ok(_) => {
            eprintln!("ukuran {} tidak sama dengan terbaru.json", l.file);
            Ok(jerr(StatusCode::SERVICE_UNAVAILABLE, "Berkas pembaruan di server rusak. Terbitkan ulang."))
        }
        Err(e) => {
            eprintln!("{} tidak terbaca: {e}", l.file);
            Ok(jerr(StatusCode::NOT_FOUND, "Berkas pembaruan tidak ada di server."))
        }
    }
}
