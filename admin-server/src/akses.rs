//! Akun, peran (RBAC) dan kebijakan (ABAC) untuk web admin dan HP. Satu akun berlaku di web dan HP.
//! Peran berisi daftar izin; kebijakan membatasi lebih rinci (diskon maks, batal hari yang sama, HP tertentu, jam kerja).
//! Keputusan hak akses selalu di server: setiap peristiwa dari HP dicek ulang di pusat.rs.

use crate::auth::{self, now_ms};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use tokio_postgres::GenericClient;

/// Izin yang dikenal. Urutan ini juga urutan tampil di web admin.
pub const PERMISSIONS: &[(&str, &str)] = &[
    ("jual", "Jualan di kasir"),
    ("diskon", "Memberi diskon"),
    ("batal_nota", "Membatalkan nota"),
    ("retur", "Retur barang dan pengembalian uang servis"),
    ("kas", "Mencatat uang masuk/keluar dan menghitung laci"),
    ("stok_masuk", "Mencatat stok masuk"),
    ("stok_koreksi", "Koreksi stok dan stok awal"),
    ("barang_kelola", "Menambah dan mengubah barang, harga, kategori, satuan"),
    ("servis_terima", "Menerima servis baru"),
    ("servis_kelola", "Mengerjakan servis (tahap, estimasi, suku cadang)"),
    ("servis_ambil", "Menyerahkan servis dan menerima bayaran"),
    ("riwayat_lihat", "Melihat riwayat transaksi"),
    ("laporan_lihat", "Melihat laporan dan keuntungan"),
    ("web_admin", "Masuk web admin"),
    ("admin_kelola", "Mengatur akun, peran, setelan toko, dan HP"),
];

pub fn known(p: &str) -> bool {
    PERMISSIONS.iter().any(|(k, _)| *k == p)
}

/// Kebijakan (ABAC) sebuah peran. Kosong = tanpa batas tambahan.
#[derive(Serialize, Deserialize, Clone, Default, Debug)]
#[serde(default)]
pub struct Policy {
    /// Diskon paling besar dalam persen dari subtotal (None = tanpa batas; perlu izin `diskon`).
    #[serde(rename = "diskonMaksPersen", skip_serializing_if = "Option::is_none")]
    pub max_discount_pct: Option<i64>,
    /// Batal nota hanya pada hari yang sama dengan nota dibuat (WIB).
    #[serde(rename = "batalHariSama")]
    pub void_same_day: bool,
    /// Batal nota hanya untuk nota buatan sendiri.
    #[serde(rename = "batalMilikSendiri")]
    pub void_own_only: bool,
    /// Hanya boleh dipakai di HP ini (id perangkat). Kosong = semua HP.
    #[serde(rename = "perangkat", skip_serializing_if = "Vec::is_empty")]
    pub devices: Vec<String>,
    /// Jam kerja WIB [mulai, selesai), mis. 8 dan 21. None = kapan saja.
    #[serde(rename = "jamMulai", skip_serializing_if = "Option::is_none")]
    pub hour_from: Option<i64>,
    #[serde(rename = "jamSelesai", skip_serializing_if = "Option::is_none")]
    pub hour_to: Option<i64>,
}

impl Policy {
    pub fn hour_ok(&self, at_ms: i64) -> bool {
        let hour = ((at_ms + crate::fmt::WIB_MS).rem_euclid(86_400_000)) / 3_600_000;
        match (self.hour_from, self.hour_to) {
            (Some(a), Some(b)) if a < b => hour >= a && hour < b,
            (Some(a), Some(b)) if a > b => hour >= a || hour < b, // melewati tengah malam
            _ => true,
        }
    }
    pub fn device_ok(&self, device: &str) -> bool {
        self.devices.is_empty() || self.devices.iter().any(|d| d == device)
    }
}

#[derive(Serialize, Clone, Debug)]
pub struct Access {
    pub username: String,
    pub name: String,
    pub role: String,
    #[serde(rename = "roleName")]
    pub role_name: String,
    #[serde(rename = "izin")]
    pub permissions: Vec<String>,
    #[serde(rename = "kebijakan")]
    pub policy: Policy,
}

impl Access {
    pub fn can(&self, p: &str) -> bool {
        self.permissions.iter().any(|x| x == p)
    }
}

pub const SCHEMA: &str = r#"
CREATE TABLE IF NOT EXISTS roles (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, permissions TEXT[] NOT NULL DEFAULT '{}', policy JSONB NOT NULL DEFAULT '{}',
  builtin BOOLEAN NOT NULL DEFAULT false, sort INT NOT NULL DEFAULT 100);
ALTER TABLE users ADD COLUMN IF NOT EXISTS role TEXT;
ALTER TABLE users ADD COLUMN IF NOT EXISTS display_name TEXT;
ALTER TABLE users ADD COLUMN IF NOT EXISTS disabled_at BIGINT;
CREATE TABLE IF NOT EXISTS mobile_sessions (
  token_hash TEXT PRIMARY KEY, username TEXT NOT NULL, device TEXT NOT NULL, created_at BIGINT NOT NULL,
  last_used_at BIGINT, revoked_at BIGINT);
CREATE INDEX IF NOT EXISTS mobile_sessions_user ON mobile_sessions (lower(username), device);
INSERT INTO roles (id, name, permissions, policy, builtin, sort) VALUES
  ('pemilik', 'Pemilik', ARRAY['jual','diskon','batal_nota','stok_masuk','stok_koreksi','barang_kelola','servis_terima','servis_kelola',
     'servis_ambil','riwayat_lihat','laporan_lihat','web_admin','admin_kelola'], '{}', true, 1),
  ('kepala_toko', 'Kepala Toko', ARRAY['jual','diskon','batal_nota','stok_masuk','stok_koreksi','barang_kelola','servis_terima',
     'servis_kelola','servis_ambil','riwayat_lihat','laporan_lihat','web_admin'], '{}', true, 2),
  ('kasir', 'Kasir', ARRAY['jual','diskon','batal_nota','stok_masuk','servis_terima','servis_ambil','riwayat_lihat'],
     '{"diskonMaksPersen": 10, "batalHariSama": true, "batalMilikSendiri": true}', true, 3),
  ('teknisi', 'Teknisi', ARRAY['servis_terima','servis_kelola','riwayat_lihat'], '{}', true, 4),
  ('teknisi_kasir', 'Teknisi + Kasir', ARRAY['jual','diskon','batal_nota','stok_masuk','servis_terima','servis_kelola','servis_ambil','riwayat_lihat'],
     '{"diskonMaksPersen": 10, "batalHariSama": true, "batalMilikSendiri": true}', true, 5)
ON CONFLICT (id) DO NOTHING;
-- Izin retur dan kas (2026-12-27): sekali saja, diberikan ke semua peran yang boleh jualan. Setelah itu diatur dari web admin.
CREATE TABLE IF NOT EXISTS ajt_migrations (name TEXT PRIMARY KEY, at BIGINT NOT NULL);
DO $f$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM ajt_migrations WHERE name = 'izin-kas-retur') THEN
    UPDATE roles SET permissions = permissions || ARRAY['retur','kas'] WHERE 'jual' = ANY(permissions) AND NOT ('kas' = ANY(permissions));
    INSERT INTO ajt_migrations (name, at) VALUES ('izin-kas-retur', (extract(epoch from now()) * 1000)::bigint);
  END IF;
END $f$;
-- Akun web admin yang sudah ada sebelum peran dikenal adalah pemilik (keputusan Tuan 2026-12-27). Sekali saja:
-- akun baru tanpa peran tidak punya izin apa pun sampai diberi peran dari web admin.
CREATE TABLE IF NOT EXISTS ajt_migrations (name TEXT PRIMARY KEY, at BIGINT NOT NULL);
-- Saat data terpusat pertama dipasang: HP yang terdaftar setelahnya tidak boleh memakai jalur sinkron lama (lihat pusat.rs).
INSERT INTO ajt_migrations (name, at) VALUES ('tutup-sinkron-lama', (extract(epoch from now()) * 1000)::bigint) ON CONFLICT DO NOTHING;
DO $f$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM ajt_migrations WHERE name = 'peran-awal') THEN
    UPDATE users SET role = 'pemilik' WHERE role IS NULL;
    INSERT INTO ajt_migrations (name, at) VALUES ('peran-awal', (extract(epoch from now()) * 1000)::bigint);
  END IF;
END $f$;
"#;

/// Hak akses akun aktif, atau None bila akun tidak ada/dinonaktifkan.
pub async fn access(db: &impl GenericClient, username: &str) -> Result<Option<Access>, tokio_postgres::Error> {
    let row = db
        .query_opt(
            "SELECT u.username, COALESCE(NULLIF(u.display_name,''), u.username), COALESCE(r.id,''), COALESCE(r.name,''),
                    COALESCE(r.permissions, '{}'), COALESCE(r.policy, '{}'::jsonb)
             FROM users u LEFT JOIN roles r ON r.id = u.role WHERE lower(u.username) = lower($1) AND u.disabled_at IS NULL",
            &[&username],
        )
        .await?;
    Ok(row.map(|r| {
        let policy: Value = r.get(5);
        Access {
            username: r.get(0),
            name: r.get(1),
            role: r.get(2),
            role_name: r.get(3),
            permissions: r.get(4),
            policy: serde_json::from_value(policy).unwrap_or_default(),
        }
    }))
}

/// Login di HP: sandi sama dengan web admin. Mengembalikan token sesi HP (hanya sekali dikirim; server menyimpan hash-nya).
pub async fn mobile_login(db: &impl GenericClient, device: &str, username: &str, password: &str) -> Result<(String, Access), String> {
    let user = auth::check_login(db, username, password).await?;
    let acc = access(db, &user).await.map_err(|e| e.to_string())?.ok_or("Akun ini dinonaktifkan. Hubungi pemilik toko.")?;
    if !acc.policy.device_ok(device) {
        return Err("Akun ini tidak diizinkan dipakai di HP ini.".into());
    }
    let token = auth::random_token(32);
    db.execute(
        "INSERT INTO mobile_sessions (token_hash, username, device, created_at, last_used_at) VALUES ($1, $2, $3, $4, $4)",
        &[&auth::hash_token(&token), &acc.username, &device, &now_ms()],
    )
    .await
    .map_err(|e| e.to_string())?;
    Ok((token, acc))
}

/// Sesi HP yang masih berlaku (akun aktif, sesi tidak dicabut, HP sama).
pub async fn mobile_session(db: &impl GenericClient, device: &str, token: &str) -> Option<Access> {
    if token.is_empty() {
        return None;
    }
    let row = db
        .query_opt(
            "UPDATE mobile_sessions SET last_used_at = $3 WHERE token_hash = $1 AND device = $2 AND revoked_at IS NULL RETURNING username",
            &[&auth::hash_token(token), &device, &now_ms()],
        )
        .await
        .ok()
        .flatten()?;
    let user: String = row.get(0);
    access(db, &user).await.ok().flatten()
}

/// Pernah login di HP ini dan belum dicabut: syarat peristiwa offline atas nama akun ini diterima.
pub async fn known_on_device(db: &impl GenericClient, device: &str, username: &str) -> Result<bool, tokio_postgres::Error> {
    Ok(db
        .query_opt(
            "SELECT 1 FROM mobile_sessions WHERE lower(username) = lower($1) AND device = $2 AND revoked_at IS NULL LIMIT 1",
            &[&username, &device],
        )
        .await?
        .is_some())
}

/// Daftar petugas yang ditarik HP (nama di nota dan riwayat). Dijaga sama dengan tabel users.
pub async fn refresh_directory(db: &impl GenericClient) -> Result<(), tokio_postgres::Error> {
    db.batch_execute(
        r#"INSERT INTO "Operator" (id, name) SELECT username, COALESCE(NULLIF(display_name,''), username) FROM users
             ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name WHERE "Operator".name IS DISTINCT FROM EXCLUDED.name;"#,
    )
    .await
}
