//! Login web admin dari alamat publik dan verifikasi dua langkah (TOTP, RFC 6238: SHA-1, 30 detik, 6 angka).
//!
//! Panel bisa dibuka lewat Tailscale (dipercaya) atau alamat publik lewat Cloudflare. Di alamat publik dua langkah wajib. Mendaftarkan,
//! mematikan, dan mereset authenticator hanya bisa lewat Tailscale, jadi sandi yang bocor saja tidak cukup untuk masuk dari luar.

use crate::api::{me, me_admin, me_post, Me};
use crate::auth::{self, now_ms};
use crate::need;
use crate::web::{jerr, App, R, S};
use axum::body::Bytes;
use axum::extract::State;
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use hmac::{Hmac, Mac};
use rand::RngCore;
use serde_json::{json, Value};
use std::sync::Arc;
use subtle::ConstantTimeEq;
use tokio_postgres::{Error, GenericClient};

pub const SCHEMA: &str = r#"
ALTER TABLE users ADD COLUMN IF NOT EXISTS totp_secret TEXT;
ALTER TABLE users ADD COLUMN IF NOT EXISTS totp_pending TEXT;
ALTER TABLE users ADD COLUMN IF NOT EXISTS totp_last_step BIGINT NOT NULL DEFAULT 0;
ALTER TABLE sessions ADD COLUMN IF NOT EXISTS mfa BOOLEAN NOT NULL DEFAULT false;
CREATE TABLE IF NOT EXISTS recovery_codes (username TEXT NOT NULL, code_hash TEXT NOT NULL, PRIMARY KEY (username, code_hash));
CREATE TABLE IF NOT EXISTS web_logins (id BIGSERIAL PRIMARY KEY, at BIGINT NOT NULL, username TEXT NOT NULL, ip TEXT NOT NULL, result TEXT NOT NULL);
CREATE INDEX IF NOT EXISTS web_logins_user ON web_logins (lower(username), at);
"#;

const ALPHABET: &[u8; 32] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
const STEP_MS: i64 = 30_000;
const ONLY_TAILNET: &str = "Pengaturan dua langkah hanya bisa diubah lewat alamat Tailscale.";

pub fn routes() -> Router<Arc<App>> {
    Router::new()
        .route("/api/admin/dua-langkah", get(status))
        .route("/api/admin/dua-langkah/mulai", post(start))
        .route("/api/admin/dua-langkah/aktifkan", post(activate))
        .route("/api/admin/dua-langkah/matikan", post(disable))
        .route("/api/admin/dua-langkah/reset", post(reset))
}

/// Permintaan dari luar Tailscale. Hanya alamat *.ts.net dan localhost tanpa jejak Cloudflare yang dianggap dalam; sisanya publik.
pub fn is_public(headers: &HeaderMap) -> bool {
    if headers.contains_key("cf-connecting-ip") || headers.contains_key("cf-ray") {
        return true;
    }
    let host = headers.get(header::HOST).and_then(|v| v.to_str().ok()).unwrap_or("").to_lowercase();
    let name = host.rsplit_once(':').map_or(host.as_str(), |(h, _)| h);
    !(name == "localhost" || name == "127.0.0.1" || name.ends_with(".ts.net"))
}

pub fn client_ip(headers: &HeaderMap) -> String {
    if !is_public(headers) {
        return "Tailscale".into();
    }
    headers.get("cf-connecting-ip").and_then(|v| v.to_str().ok()).unwrap_or("tidak diketahui").chars().take(64).collect()
}

fn code_at(secret: &[u8], step: i64) -> String {
    let mut mac = Hmac::<sha1::Sha1>::new_from_slice(secret).expect("HMAC menerima kunci apa pun");
    mac.update(&step.to_be_bytes());
    let d = mac.finalize().into_bytes();
    let o = (d[19] & 15) as usize;
    let n = u32::from_be_bytes([d[o] & 0x7f, d[o + 1], d[o + 2], d[o + 3]]);
    format!("{:06}", n % 1_000_000)
}

fn encode32(b: &[u8]) -> String {
    let (mut out, mut acc, mut bits) = (String::new(), 0u32, 0);
    for x in b {
        acc = (acc << 8) | *x as u32;
        bits += 8;
        while bits >= 5 {
            bits -= 5;
            out.push(ALPHABET[(acc >> bits) as usize & 31] as char);
        }
    }
    if bits > 0 {
        out.push(ALPHABET[(acc << (5 - bits)) as usize & 31] as char);
    }
    out
}

fn decode32(s: &str) -> Vec<u8> {
    let (mut out, mut acc, mut bits) = (Vec::new(), 0u32, 0);
    for c in s.bytes() {
        let Some(v) = ALPHABET.iter().position(|a| *a == c) else { continue };
        acc = (acc << 5) | v as u32;
        bits += 5;
        if bits >= 8 {
            bits -= 8;
            out.push((acc >> bits) as u8);
        }
    }
    out
}

/// Langkah waktu yang cocok dengan [code]; jam authenticator boleh meleset satu langkah.
fn matching_step(secret: &str, code: &str, now: i64) -> Option<i64> {
    let key = decode32(secret);
    let current = now / STEP_MS;
    (current - 1..=current + 1).find(|s| bool::from(code_at(&key, *s).as_bytes().ct_eq(code.as_bytes())))
}

fn digits(code: &str) -> String {
    code.chars().filter(|c| !c.is_whitespace()).collect()
}

pub async fn enabled(db: &impl GenericClient, user: &str) -> Result<bool, Error> {
    Ok(db.query_opt("SELECT 1 FROM users WHERE username = $1 AND totp_secret IS NOT NULL", &[&user]).await?.is_some())
}

/// Periksa kode authenticator atau kode cadangan. Keduanya hanya bisa dipakai sekali.
pub async fn verify(db: &impl GenericClient, user: &str, code: &str) -> Result<bool, Error> {
    let Some(secret) = db.query_opt("SELECT totp_secret FROM users WHERE username = $1", &[&user]).await?.and_then(|r| r.get::<_, Option<String>>(0)) else {
        return Ok(false);
    };
    let code = digits(code);
    if let Some(step) = matching_step(&secret, &code, now_ms()) {
        return Ok(db.execute("UPDATE users SET totp_last_step = $2 WHERE username = $1 AND totp_last_step < $2", &[&user, &step]).await? == 1);
    }
    let hash = auth::hash_token(&auth::normalize_code(&code));
    Ok(db.execute("DELETE FROM recovery_codes WHERE username = $1 AND code_hash = $2", &[&user, &hash]).await? == 1)
}

pub async fn log(db: &impl GenericClient, user: &str, ip: &str, result: &str) {
    let user: String = user.chars().take(64).collect();
    let now = now_ms();
    let _ = db.execute("DELETE FROM web_logins WHERE at < $1", &[&(now - 90 * 86_400_000)]).await;
    let _ = db.execute("INSERT INTO web_logins (at, username, ip, result) VALUES ($1, $2, $3, $4)", &[&now, &user, &ip, &result]).await;
}

#[derive(serde::Deserialize, Default)]
#[serde(default)]
struct Body {
    kode: String,
    nama: String,
}

fn parse(body: &Bytes) -> Body {
    serde_json::from_slice(body).unwrap_or_default()
}

fn ok(v: Value) -> R {
    Ok(Json(v).into_response())
}

fn bad(msg: &str) -> R {
    Ok(jerr(StatusCode::BAD_REQUEST, msg))
}

async fn tailnet_only(app: &App, headers: &HeaderMap) -> Result<Me, Response> {
    let m = me_post(app, headers).await?;
    if is_public(headers) {
        return Err(jerr(StatusCode::FORBIDDEN, ONLY_TAILNET));
    }
    Ok(m)
}

async fn status(State(app): S, headers: HeaderMap) -> R {
    let m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let left: i64 = db.query_one("SELECT COUNT(*) FROM recovery_codes WHERE username = $1", &[&m.user]).await?.get(0);
    let history: Vec<Value> = db
        .query("SELECT at, ip, result FROM web_logins WHERE lower(username) = lower($1) ORDER BY id DESC LIMIT 20", &[&m.user])
        .await?
        .iter()
        .map(|r| json!({"at": r.get::<_, i64>(0), "ip": r.get::<_, String>(1), "hasil": r.get::<_, String>(2)}))
        .collect();
    ok(json!({"aktif": enabled(&**db, &m.user).await?, "sisa_cadangan": left, "publik": is_public(&headers), "riwayat": history}))
}

async fn start(State(app): S, headers: HeaderMap) -> R {
    let m = need!(tailnet_only(&app, &headers).await);
    let db = app.pool.get().await?;
    if enabled(&**db, &m.user).await? {
        return bad("Dua langkah sudah aktif. Matikan dulu untuk memakai authenticator baru.");
    }
    let mut b = [0u8; 20];
    rand::thread_rng().fill_bytes(&mut b);
    let secret = encode32(&b);
    db.execute("UPDATE users SET totp_pending = $2 WHERE username = $1", &[&m.user, &secret]).await?;
    let label: String = m.user.bytes().map(|c| if c.is_ascii_alphanumeric() { (c as char).to_string() } else { format!("%{c:02X}") }).collect();
    let uri = format!("otpauth://totp/AJT%20POS:{label}?secret={secret}&issuer=AJT%20POS");
    let svg = qrcode::QrCode::new(uri.as_bytes())?.render::<qrcode::render::svg::Color>().min_dimensions(220, 220).build();
    use base64::Engine;
    let qr = format!("data:image/svg+xml;base64,{}", base64::engine::general_purpose::STANDARD.encode(svg));
    ok(json!({"rahasia": secret, "qr": qr}))
}

async fn activate(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    let m = need!(tailnet_only(&app, &headers).await);
    let mut db = app.pool.get().await?;
    let tx = db.transaction().await?;
    let pending: Option<String> = tx.query_one("SELECT totp_pending FROM users WHERE username = $1 FOR UPDATE", &[&m.user]).await?.get(0);
    let Some(secret) = pending else { return bad("Mulai dari awal: pindai kode QR baru.") };
    let Some(step) = matching_step(&secret, &digits(&parse(&body).kode), now_ms()) else {
        return bad("Kode tidak cocok. Pastikan jam HP benar, lalu coba kode berikutnya.");
    };
    tx.execute("UPDATE users SET totp_secret = $2, totp_pending = NULL, totp_last_step = $3 WHERE username = $1", &[&m.user, &secret, &step]).await?;
    tx.execute("DELETE FROM recovery_codes WHERE username = $1", &[&m.user]).await?;
    let mut codes = Vec::new();
    for _ in 0..8 {
        let mut b = [0u8; 10];
        rand::thread_rng().fill_bytes(&mut b);
        let c = encode32(&b);
        let shown = format!("{}-{}-{}-{}", &c[..4], &c[4..8], &c[8..12], &c[12..]);
        tx.execute("INSERT INTO recovery_codes (username, code_hash) VALUES ($1, $2)", &[&m.user, &auth::hash_token(&auth::normalize_code(&shown))]).await?;
        codes.push(shown);
    }
    // Perangkat lain harus masuk ulang dengan dua langkah.
    let current = auth::hash_token(&m.session);
    tx.execute("DELETE FROM sessions WHERE username = $1 AND token_hash <> $2", &[&m.user, &current]).await?;
    tx.execute("UPDATE sessions SET mfa = true WHERE token_hash = $1", &[&current]).await?;
    tx.commit().await?;
    log(&**db, &m.user, &client_ip(&headers), "dua langkah diaktifkan").await;
    ok(json!({"cadangan": codes}))
}

async fn remove(db: &impl GenericClient, user: &str) -> Result<(), Error> {
    db.execute("UPDATE users SET totp_secret = NULL, totp_pending = NULL WHERE username = $1", &[&user]).await?;
    db.execute("DELETE FROM recovery_codes WHERE username = $1", &[&user]).await?;
    db.execute("DELETE FROM sessions WHERE username = $1 AND mfa", &[&user]).await?;
    Ok(())
}

async fn disable(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    let m = need!(tailnet_only(&app, &headers).await);
    let db = app.pool.get().await?;
    let key = format!("kode:{}", m.user.to_lowercase());
    if auth::locked(&**db, &key).await {
        return bad(auth::LOCKED);
    }
    if !verify(&**db, &m.user, &parse(&body).kode).await? {
        auth::note_failure(&**db, &key, auth::MAX_LOGIN_FAILURE, auth::PUBLIC_LOCKOUT_MS).await;
        return bad("Kode salah atau sudah dipakai.");
    }
    remove(&**db, &m.user).await?;
    log(&**db, &m.user, &client_ip(&headers), "dua langkah dimatikan").await;
    ok(json!({"ok": true}))
}

/// Untuk akun yang kehilangan HP dan kode cadangannya: pemilik mereset, lalu akun itu mendaftar ulang lewat Tailscale.
async fn reset(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    need!(tailnet_only(&app, &headers).await);
    let m = need!(me_admin(&app, &headers).await);
    let db = app.pool.get().await?;
    let name = parse(&body).nama;
    let Some(row) = db.query_opt("SELECT username FROM users WHERE lower(username) = lower($1)", &[&name.trim()]).await? else {
        return bad("Akun tidak ditemukan.");
    };
    let user: String = row.get(0);
    if user == m.user {
        return bad("Untuk akun sendiri, matikan dengan kode authenticator atau kode cadangan.");
    }
    remove(&**db, &user).await?;
    log(&**db, &user, &client_ip(&headers), &format!("dua langkah direset oleh {}", m.user)).await;
    ok(json!({"ok": true}))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn totp_sesuai_rfc_6238() {
        let secret = encode32(b"12345678901234567890");
        assert_eq!(secret, "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ");
        assert_eq!(decode32(&secret), b"12345678901234567890");
        // Vektor RFC 6238 (SHA-1), 6 angka terakhir.
        for (t, c) in [(59i64, "287082"), (1111111109, "081804"), (1234567890, "005924"), (20000000000, "353130")] {
            assert_eq!(code_at(&decode32(&secret), t / 30), c);
            assert_eq!(matching_step(&secret, c, t * 1000), Some(t / 30));
        }
        assert_eq!(matching_step(&secret, "287082", 59_000 + 90_000), None);
        assert_eq!(matching_step(&secret, "", 59_000), None);
    }

    #[test]
    fn hanya_tailscale_yang_dianggap_dalam() {
        let h = |list: &[(&'static str, &'static str)]| {
            let mut m = HeaderMap::new();
            for (k, v) in list {
                m.insert(*k, v.parse().unwrap());
            }
            m
        };
        assert!(!is_public(&h(&[("host", "elasticlabs.tail106db0.ts.net:8450")])));
        assert!(!is_public(&h(&[("host", "127.0.0.1:18797")])));
        assert!(is_public(&h(&[("host", "pos.ajt.my.id")])));
        assert!(is_public(&h(&[("host", "elasticlabs.tail106db0.ts.net:8450"), ("cf-connecting-ip", "203.0.113.9")])));
        assert!(is_public(&h(&[("host", "palsu.ts.net.contoh.id")])));
        assert!(is_public(&h(&[])));
    }
}
