//! Sandi admin, sesi, kode pairing, dan token perangkat. Format sama dengan versi Go
//! (PBKDF2-SHA256 310.000 iterasi; token disimpan sebagai hash SHA-256), jadi data lama tetap berlaku.

use base64::Engine;
use rand::RngCore;
use sha2::{Digest, Sha256};
use subtle::ConstantTimeEq;
use tokio_postgres::GenericClient;

pub const PBKDF_ITERATIONS: u32 = 310_000;
pub const SESSION_MS: i64 = 30 * 24 * 3600 * 1000;
/// Sesi dari alamat publik: harus masuk ulang tiap 12 jam.
pub const PUBLIC_SESSION_MS: i64 = 12 * 3600 * 1000;
pub const PUBLIC_LOCKOUT_MS: i64 = 15 * 60 * 1000;
pub const LOCKED: &str = "Terlalu banyak percobaan. Coba lagi beberapa menit lagi.";
const PAIR_MS: i64 = 10 * 60 * 1000;
pub const MAX_LOGIN_FAILURE: i32 = 5;
const LOCKOUT_MS: i64 = 5 * 60 * 1000;
const PAIR_ALPHABET: &[u8] = b"ABCDEFGHJKMNPQRSTUVWXYZ23456789";

pub fn now_ms() -> i64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap().as_millis() as i64
}

pub fn random_token(n: usize) -> String {
    let mut b = vec![0u8; n];
    rand::thread_rng().fill_bytes(&mut b);
    base64::engine::general_purpose::URL_SAFE_NO_PAD.encode(b)
}

pub fn hash_token(t: &str) -> String {
    hex::encode(Sha256::digest(t.as_bytes()))
}

pub fn hash_password(password: &str, salt: &[u8]) -> Vec<u8> {
    let mut out = vec![0u8; 32];
    pbkdf2::pbkdf2_hmac::<Sha256>(password.as_bytes(), salt, PBKDF_ITERATIONS, &mut out);
    out
}

pub fn csrf_for(session: &str) -> String {
    hash_token(&format!("csrf:{session}"))[..32].to_string()
}

pub async fn set_password(db: &impl GenericClient, username: &str, password: &str) -> Result<(), String> {
    let username = username.trim();
    if username.is_empty() || username.chars().count() > 64 {
        return Err("nama pengguna 1–64 karakter".into());
    }
    if password.chars().count() < 10 {
        return Err("sandi minimal 10 karakter".into());
    }
    let mut salt = vec![0u8; 16];
    rand::thread_rng().fill_bytes(&mut salt);
    let hash = tokio::task::block_in_place(|| hash_password(password, &salt));
    // Nama pengguna tidak membedakan huruf besar/kecil; ganti sandi bila sudah ada.
    let updated = db
        .execute("UPDATE users SET salt = $2, hash = $3 WHERE lower(username) = lower($1)", &[&username, &salt, &hash])
        .await
        .map_err(|e| e.to_string())?;
    if updated == 0 {
        db.execute("INSERT INTO users (username, salt, hash, created_at) VALUES ($1, $2, $3, $4)", &[&username, &salt, &hash, &now_ms()])
            .await
            .map_err(|e| e.to_string())?;
    }
    Ok(())
}

pub async fn note_failure(db: &impl GenericClient, key: &str, max: i32, lock_ms: i64) {
    let row = db.query_opt("SELECT failures FROM login_failures WHERE key = $1", &[&key]).await.ok().flatten();
    let mut failures: i32 = row.map(|r| r.get(0)).unwrap_or(0) + 1;
    let mut until = 0i64;
    if failures >= max {
        until = now_ms() + lock_ms;
        failures = 0;
    }
    let _ = db
        .execute(
            "INSERT INTO login_failures (key, failures, until) VALUES ($1, $2, $3)
             ON CONFLICT (key) DO UPDATE SET failures = EXCLUDED.failures, until = EXCLUDED.until",
            &[&key, &failures, &until],
        )
        .await;
}

pub async fn locked(db: &impl GenericClient, key: &str) -> bool {
    db.query_opt("SELECT until FROM login_failures WHERE key = $1", &[&key])
        .await
        .ok()
        .flatten()
        .map(|r| r.get::<_, i64>(0) > now_ms())
        .unwrap_or(false)
}

/// Mengembalikan nama pengguna resmi bila cocok. Percobaan gagal dibatasi per nama pengguna.
pub async fn check_login(db: &impl GenericClient, username: &str, password: &str) -> Result<String, String> {
    check_login_keyed(db, username, password, &username.trim().to_lowercase(), LOCKOUT_MS).await
}

/// [lock]: kunci pembatas percobaan. Login publik memakai kunci sendiri supaya tebakan dari internet tidak mengunci HP kasir.
pub async fn check_login_keyed(db: &impl GenericClient, username: &str, password: &str, lock: &str, lock_ms: i64) -> Result<String, String> {
    let key = username.trim().to_lowercase();
    if locked(db, lock).await {
        return Err(LOCKED.into());
    }
    let row = db
        .query_opt("SELECT username, salt, hash FROM users WHERE lower(username) = $1", &[&key])
        .await
        .map_err(|e| e.to_string())?;
    let (name, salt, hash): (String, Vec<u8>, Vec<u8>) = match &row {
        Some(r) => (r.get(0), r.get(1), r.get(2)),
        None => (String::new(), vec![0; 16], vec![0; 32]), // samakan waktu proses
    };
    let pw = password.to_string();
    let computed = tokio::task::block_in_place(|| hash_password(&pw, &salt));
    if row.is_some() && bool::from(computed.ct_eq(&hash)) {
        let _ = db.execute("DELETE FROM login_failures WHERE key = $1", &[&lock]).await;
        Ok(name)
    } else {
        note_failure(db, lock, MAX_LOGIN_FAILURE, lock_ms).await;
        Err("Nama pengguna atau sandi salah.".into())
    }
}

pub async fn create_session(db: &impl GenericClient, username: &str, mfa: bool, ms: i64) -> Result<String, tokio_postgres::Error> {
    let token = random_token(32);
    db.execute("DELETE FROM sessions WHERE expires_at < $1", &[&now_ms()]).await?;
    db.execute(
        "INSERT INTO sessions (token_hash, username, expires_at, mfa) VALUES ($1, $2, $3, $4)",
        &[&hash_token(&token), &username, &(now_ms() + ms), &mfa],
    )
    .await?;
    Ok(token)
}

/// Pemilik sesi dan apakah sesi itu dibuat dengan dua langkah.
pub async fn session_user(db: &impl GenericClient, token: &str) -> Option<(String, bool)> {
    if token.is_empty() {
        return None;
    }
    db.query_opt(
        "SELECT s.username, s.mfa FROM sessions s JOIN users u ON u.username = s.username WHERE s.token_hash = $1 AND s.expires_at > $2",
        &[&hash_token(token), &now_ms()],
    )
    .await
    .ok()
    .flatten()
    .map(|r| (r.get(0), r.get(1)))
}

pub fn normalize_code(code: &str) -> String {
    code.trim().replace(['-', ' '], "").to_uppercase()
}

/// Kode pairing 8 huruf/angka tanpa karakter mirip (0/O, 1/I/L), berlaku 10 menit, sekali pakai.
pub async fn create_pair_code(db: &impl GenericClient, by: &str) -> Result<(String, i64), tokio_postgres::Error> {
    let mut b = [0u8; 8];
    rand::thread_rng().fill_bytes(&mut b);
    let mut code = String::new();
    for (i, x) in b.iter().enumerate() {
        if i == 4 {
            code.push('-');
        }
        code.push(PAIR_ALPHABET[*x as usize % PAIR_ALPHABET.len()] as char);
    }
    let exp = now_ms() + PAIR_MS;
    db.execute("DELETE FROM pair_codes WHERE expires_at < $1", &[&now_ms()]).await?;
    db.execute(
        "INSERT INTO pair_codes (code_hash, created_by, expires_at) VALUES ($1, $2, $3)",
        &[&hash_token(&normalize_code(&code)), &by, &exp],
    )
    .await?;
    Ok((code, exp))
}

pub enum PairError {
    BadCode,
    Locked,
    Db(tokio_postgres::Error),
}

impl From<tokio_postgres::Error> for PairError {
    fn from(e: tokio_postgres::Error) -> Self {
        PairError::Db(e)
    }
}

/// Tukar kode pairing dengan token perangkat. Token hanya dikirim sekali; server menyimpan hash-nya.
/// Tebakan kode dibatasi: 10 gagal lalu dikunci 5 menit.
pub async fn pair_device(db: &mut deadpool_postgres::Object, code: &str, name: &str) -> Result<(String, String), PairError> {
    if locked(&***db, "pair").await {
        return Err(PairError::Locked);
    }
    let tx = db.transaction().await?;
    let n = tx
        .execute("DELETE FROM pair_codes WHERE code_hash = $1 AND expires_at > $2", &[&hash_token(&normalize_code(code)), &now_ms()])
        .await?;
    if n != 1 {
        tx.rollback().await?;
        note_failure(&***db, "pair", 10, LOCKOUT_MS).await;
        return Err(PairError::BadCode);
    }
    let mut name: String = name.trim().chars().take(60).collect();
    if name.is_empty() {
        name = "HP kasir".into();
    }
    let (id, token) = (random_token(9), random_token(32));
    tx.execute(
        "INSERT INTO devices (id, name, token_hash, created_at) VALUES ($1, $2, $3, $4)",
        &[&id, &name, &hash_token(&token), &now_ms()],
    )
    .await?;
    tx.commit().await?;
    Ok((id, token))
}

/// Pendaftaran otomatis HP kasir dengan kunci pendaftaran yang tertanam di APK (tanpa kode pairing).
/// Kunci salah dikunci seperti kode pairing; paling banyak 20 HP baru per jam agar kunci yang bocor tidak bisa dipakai membanjiri.
pub async fn enroll_device(db: &mut deadpool_postgres::Object, expected: &str, key: &str, name: &str) -> Result<(String, String), PairError> {
    if locked(&***db, "daftar").await {
        return Err(PairError::Locked);
    }
    let ok = !expected.is_empty() && bool::from(expected.as_bytes().ct_eq(key.trim().as_bytes()));
    if !ok {
        note_failure(&***db, "daftar", 10, LOCKOUT_MS).await;
        return Err(PairError::BadCode);
    }
    let recent: i64 = db
        .query_one("SELECT COUNT(*) FROM devices WHERE created_at > $1", &[&(now_ms() - 3_600_000)])
        .await?
        .get(0);
    if recent >= 20 {
        return Err(PairError::Locked);
    }
    let mut name: String = name.trim().chars().take(60).collect();
    if name.is_empty() {
        name = "HP kasir".into();
    }
    let (id, token) = (random_token(9), random_token(32));
    db.execute(
        "INSERT INTO devices (id, name, token_hash, created_at) VALUES ($1, $2, $3, $4)",
        &[&id, &name, &hash_token(&token), &now_ms()],
    )
    .await?;
    Ok((id, token))
}

pub async fn device_for_token(db: &impl GenericClient, token: &str) -> Option<String> {
    if token.is_empty() {
        return None;
    }
    db.query_opt("SELECT id FROM devices WHERE token_hash = $1 AND revoked_at IS NULL", &[&hash_token(token)])
        .await
        .ok()
        .flatten()
        .map(|r| r.get(0))
}
