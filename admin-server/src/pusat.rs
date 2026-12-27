//! Data terpusat: server sumber kebenaran, HP sebagai konsumen (lihat docs/data-terpusat.md).
//!
//! - Setiap baris punya `_rev` dari satu sequence global, ditulis trigger Postgres untuk semua jalur penulisan.
//!   Trigger juga memegang advisory lock, sehingga urutan `_rev` = urutan commit dan penarik tidak pernah melompati data.
//! - Hapus dicatat di `tombstones` agar HP lain ikut menghapus.
//! - Nomor nota (PJ-YYMM-NNNN) dan servis (SV-NNNNN) diterbitkan trigger BEFORE INSERT dari `counters`, dijaga indeks UNIQUE.
//! - HP mengirim peristiwa (satu tindakan bisnis = satu peristiwa). Server menerapkannya satu per satu: cek akun dan izin,
//!   tabrakan per kolom, stok, kebijakan; lalu menjawab diterima/ditolak beserta baris resmi untuk kunci yang disentuh.

use crate::akses::{self, Access};
use crate::db::{self, decode, q, TableDef, Val};
use serde::Deserialize;
use serde_json::{json, Map, Value};
use std::collections::{HashMap, HashSet};
use tokio_postgres::types::ToSql;
use tokio_postgres::Transaction;

/// Kunci advisory untuk semua penulis data toko.
pub const LOCK: i64 = 7_231_001;

/// Tabel yang ditarik HP, berurutan agar kunci asing di HP terpenuhi (induk dulu).
pub const PULL_TABLES: &[&str] = &[
    "Operator", "StoreProfile", "Category", "UnitDef", "Product", "StockReceipt", "StockMovement", "Sale", "SaleLine", "Ticket",
    "RepairPart", "CashEntry", "CashCount", "SaleReturn", "AuditEvent",
];

/// Kolom yang hanya diisi server; nilai kiriman HP untuk kolom ini dibuang.
const SERVER_COLS: &[&str] = &["number"];

pub fn schema_sql() -> String {
    let mut s = String::from(
        r#"
CREATE SEQUENCE IF NOT EXISTS ajt_rev;
CREATE TABLE IF NOT EXISTS tombstones (tbl TEXT NOT NULL, k1 TEXT NOT NULL, k2 TEXT NOT NULL DEFAULT '', "_rev" BIGINT NOT NULL,
  PRIMARY KEY (tbl, k1, k2));
CREATE INDEX IF NOT EXISTS tombstones_rev ON tombstones ("_rev");
CREATE TABLE IF NOT EXISTS counters (series TEXT PRIMARY KEY, value BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS events (
  id TEXT PRIMARY KEY, device TEXT NOT NULL, username TEXT, kind TEXT, created_at BIGINT, received_at BIGINT NOT NULL,
  offline BOOLEAN NOT NULL DEFAULT false, status TEXT NOT NULL, reason TEXT, result JSONB);
CREATE INDEX IF NOT EXISTS events_received ON events (received_at);
CREATE INDEX IF NOT EXISTS events_device ON events (device);
CREATE TABLE IF NOT EXISTS stock_flags (
  id BIGSERIAL PRIMARY KEY, product_id TEXT NOT NULL, event_id TEXT NOT NULL, device TEXT NOT NULL, username TEXT,
  available_after BIGINT NOT NULL, created_at BIGINT NOT NULL, resolved_at BIGINT, resolved_by TEXT, note TEXT);
ALTER TABLE devices ADD COLUMN IF NOT EXISTS code TEXT;
CREATE UNIQUE INDEX IF NOT EXISTS devices_code ON devices (code);

CREATE OR REPLACE FUNCTION ajt_set_rev() RETURNS trigger LANGUAGE plpgsql AS $f$
BEGIN
  PERFORM pg_advisory_xact_lock(7231001);
  NEW."_rev" := nextval('ajt_rev');
  RETURN NEW;
END $f$;

CREATE OR REPLACE FUNCTION ajt_tomb() RETURNS trigger LANGUAGE plpgsql AS $f$
DECLARE vk1 TEXT; vk2 TEXT := '';
BEGIN
  IF TG_OP = 'DELETE' THEN
    PERFORM pg_advisory_xact_lock(7231001);
    EXECUTE format('SELECT ($1).%I::text', TG_ARGV[0]) USING OLD INTO vk1;
    IF TG_NARGS > 1 THEN EXECUTE format('SELECT ($1).%I::text', TG_ARGV[1]) USING OLD INTO vk2; END IF;
    INSERT INTO tombstones (tbl, k1, k2, "_rev") VALUES (TG_TABLE_NAME, vk1, vk2, nextval('ajt_rev'))
      ON CONFLICT (tbl, k1, k2) DO UPDATE SET "_rev" = EXCLUDED."_rev";
    RETURN OLD;
  END IF;
  EXECUTE format('SELECT ($1).%I::text', TG_ARGV[0]) USING NEW INTO vk1;
  IF TG_NARGS > 1 THEN EXECUTE format('SELECT ($1).%I::text', TG_ARGV[1]) USING NEW INTO vk2; END IF;
  DELETE FROM tombstones WHERE tbl = TG_TABLE_NAME AND tombstones.k1 = vk1 AND tombstones.k2 = vk2;
  RETURN NEW;
END $f$;

CREATE OR REPLACE FUNCTION ajt_next(s TEXT) RETURNS BIGINT LANGUAGE sql AS $f$
  INSERT INTO counters (series, value) VALUES (s, 1) ON CONFLICT (series) DO UPDATE SET value = counters.value + 1 RETURNING value
$f$;

CREATE OR REPLACE FUNCTION ajt_pad(n BIGINT, w INT) RETURNS TEXT LANGUAGE sql IMMUTABLE AS $f$
  SELECT CASE WHEN length(n::text) >= w THEN n::text ELSE lpad(n::text, w, '0') END
$f$;

CREATE OR REPLACE FUNCTION ajt_sale_number() RETURNS trigger LANGUAGE plpgsql AS $f$
DECLARE p TEXT;
BEGIN
  IF NEW.number IS NULL OR NEW.number = '' THEN
    p := to_char(to_timestamp(COALESCE(NEW."createdAt", 0) / 1000.0) AT TIME ZONE 'Asia/Jakarta', 'YYMM');
    NEW.number := 'PJ-' || p || '-' || ajt_pad(ajt_next('PJ-' || p), 4);
  END IF;
  RETURN NEW;
END $f$;

CREATE OR REPLACE FUNCTION ajt_ticket_number() RETURNS trigger LANGUAGE plpgsql AS $f$
BEGIN
  IF NEW.number IS NULL OR NEW.number = '' THEN
    IF NEW."tempNumber" IS NULL AND NEW.id LIKE 'AJT-%' THEN
      NEW.number := NEW.id; -- tiket dari aplikasi lama: kodenya sudah dipegang pelanggan
    ELSE
      NEW.number := 'SV-' || ajt_pad(ajt_next('SV'), 5);
    END IF;
  END IF;
  RETURN NEW;
END $f$;
"#,
    );
    for t in db::TABLES {
        let n = q(t.name);
        let args: Vec<String> = t.pk.iter().map(|c| format!("'{c}'")).collect();
        let snake = t.name.to_lowercase();
        s.push_str(&format!(
            r#"ALTER TABLE {n} ADD COLUMN IF NOT EXISTS "_rev" BIGINT;
CREATE INDEX IF NOT EXISTS {snake}_rev ON {n} ("_rev");
DROP TRIGGER IF EXISTS ajt_rev ON {n};
CREATE TRIGGER ajt_rev BEFORE INSERT OR UPDATE ON {n} FOR EACH ROW EXECUTE FUNCTION ajt_set_rev();
DROP TRIGGER IF EXISTS ajt_tomb ON {n};
CREATE TRIGGER ajt_tomb AFTER INSERT OR DELETE ON {n} FOR EACH ROW EXECUTE FUNCTION ajt_tomb({args});
"#,
            args = args.join(", ")
        ));
    }
    s.push_str(
        r#"
DROP TRIGGER IF EXISTS ajt_number ON "Sale";
CREATE TRIGGER ajt_number BEFORE INSERT ON "Sale" FOR EACH ROW EXECUTE FUNCTION ajt_sale_number();
DROP TRIGGER IF EXISTS ajt_number ON "Ticket";
CREATE TRIGGER ajt_number BEFORE INSERT ON "Ticket" FOR EACH ROW EXECUTE FUNCTION ajt_ticket_number();
CREATE UNIQUE INDEX IF NOT EXISTS sale_number ON "Sale" (number);
CREATE UNIQUE INDEX IF NOT EXISTS ticket_number ON "Ticket" (number);
CREATE INDEX IF NOT EXISTS sale_temp ON "Sale" ("tempNumber");
CREATE INDEX IF NOT EXISTS ticket_temp ON "Ticket" ("tempNumber");
"#,
    );
    s
}

/// Isian awal yang hanya berjalan sekali per baris: `_rev` baris lama, nomor nota/tiket lama (urut waktu), setelan toko bersama.
pub const BACKFILL: &str = r#"
DO $f$
DECLARE r RECORD; p TEXT;
BEGIN
  PERFORM pg_advisory_xact_lock(7231001);
  FOR r IN SELECT id, "createdAt" FROM "Sale" WHERE number IS NULL ORDER BY "createdAt", id LOOP
    p := to_char(to_timestamp(COALESCE(r."createdAt", 0) / 1000.0) AT TIME ZONE 'Asia/Jakarta', 'YYMM');
    UPDATE "Sale" SET number = 'PJ-' || p || '-' || ajt_pad(ajt_next('PJ-' || p), 4) WHERE id = r.id;
  END LOOP;
  FOR r IN SELECT id, "tempNumber" FROM "Ticket" WHERE number IS NULL ORDER BY "createdAt", id LOOP
    UPDATE "Ticket" SET number = CASE WHEN r."tempNumber" IS NULL AND r.id LIKE 'AJT-%' THEN r.id
      ELSE 'SV-' || ajt_pad(ajt_next('SV'), 5) END WHERE id = r.id;
  END LOOP;
  IF NOT EXISTS (SELECT 1 FROM "StoreProfile" WHERE id = 1) THEN
    INSERT INTO "StoreProfile" (id, "storeName", address, phone, website, footer, "receiptStyle", "showLogo")
    SELECT 1, COALESCE((SELECT "storeName" FROM "ReceiptSettings" WHERE id = 1 AND "storeName" <> '' LIMIT 1), 'AJT Elektronik'),
      COALESCE((SELECT address FROM "ReceiptSettings" WHERE id = 1 LIMIT 1), ''),
      COALESCE((SELECT phone FROM "ReceiptSettings" WHERE id = 1 LIMIT 1), ''), '',
      COALESCE((SELECT footer FROM "ReceiptSettings" WHERE id = 1 LIMIT 1), ''), 'STANDARD', 1;
  END IF;
END $f$;
"#;

/// Isi `_rev` yang masih kosong (baris dari sebelum trigger dipasang). Trigger memberi nomor baru saat UPDATE.
pub fn backfill_rev_sql() -> String {
    db::TABLES.iter().map(|t| format!("UPDATE {} SET \"_rev\" = NULL WHERE \"_rev\" IS NULL;\n", q(t.name))).collect()
}

// ---------- kode HP untuk nomor sementara ----------

const CODE_ALPHABET: &[u8] = b"ABCDEFGHJKMNPQRSTUVWXYZ23456789";

/// Kode 2 huruf HP (dipakai di nomor sementara S-<kode>-<urut>). Diberikan sekali, tidak pernah berubah.
pub async fn device_code(db: &impl tokio_postgres::GenericClient, device: &str) -> Result<String, tokio_postgres::Error> {
    if let Some(r) = db.query_opt("SELECT code FROM devices WHERE id = $1 AND code IS NOT NULL", &[&device]).await? {
        return Ok(r.get(0));
    }
    use rand::Rng;
    for attempt in 0..200 {
        let len = if attempt < 100 { 2 } else { 3 };
        let code: String = (0..len).map(|_| CODE_ALPHABET[rand::thread_rng().gen_range(0..CODE_ALPHABET.len())] as char).collect();
        let n = db
            .execute(
                "UPDATE devices SET code = $2 WHERE id = $1 AND code IS NULL AND NOT EXISTS (SELECT 1 FROM devices WHERE code = $2)",
                &[&device, &code],
            )
            .await;
        match n {
            Ok(1) => return Ok(code),
            Ok(_) => {
                if let Some(r) = db.query_opt("SELECT code FROM devices WHERE id = $1 AND code IS NOT NULL", &[&device]).await? {
                    return Ok(r.get(0));
                }
            }
            Err(e) if e.code() == Some(&tokio_postgres::error::SqlState::UNIQUE_VIOLATION) => {}
            Err(e) => return Err(e),
        }
    }
    Ok(device.chars().take(4).collect())
}

// ---------- HP lama ----------

/// HP terdaftar sebelum data terpusat dipasang.
async fn old_device(db: &impl tokio_postgres::GenericClient, device: &str) -> Result<bool, tokio_postgres::Error> {
    Ok(db
        .query_opt("SELECT 1 FROM devices d, ajt_migrations m WHERE d.id = $1 AND m.name = 'tutup-sinkron-lama' AND d.created_at < m.at", &[&device])
        .await?
        .is_some())
}

/// Jalur sinkron v1 tidak mengenal akun dan izin, jadi hanya untuk HP lama yang belum pernah mengirim peristiwa v2.
pub async fn legacy_allowed(db: &impl tokio_postgres::GenericClient, device: &str) -> Result<bool, tokio_postgres::Error> {
    Ok(old_device(db, device).await? && db.query_opt("SELECT 1 FROM events WHERE device = $1 LIMIT 1", &[&device]).await?.is_none())
}

const MIGRATION_DAYS: i64 = 7;

/// Batas waktu data yang boleh dipindahkan HP ini tanpa cek izin: saat akun pertama kali login di HP itu. None bila tidak boleh:
/// sudah lewat [MIGRATION_DAYS] hari, atau HP baru yang dipakai akun tanpa izin mengatur akun.
async fn migration_until(db: &impl tokio_postgres::GenericClient, device: &str, user: &Access, now: i64) -> Result<Option<i64>, tokio_postgres::Error> {
    let first: Option<i64> = db.query_one("SELECT MIN(created_at) FROM mobile_sessions WHERE device = $1", &[&device]).await?.get(0);
    let Some(first) = first.filter(|t| now - t <= MIGRATION_DAYS * 86_400_000) else { return Ok(None) };
    Ok((user.can("admin_kelola") || old_device(db, device).await?).then_some(first))
}

// ---------- tarik ----------

/// Kolom yang dikirim ke HP untuk tabel ini.
fn pull_cols(t: &TableDef) -> Vec<&'static str> {
    t.cols.to_vec()
}

/// Perubahan sejak `since` (eksklusif), paling banyak `limit` baris+hapus, terurut `_rev`.
pub async fn pull(db: &impl tokio_postgres::GenericClient, since: i64, limit: i64) -> Result<Value, tokio_postgres::Error> {
    let mut items: Vec<(i64, Value)> = Vec::new();
    for name in PULL_TABLES {
        let t = db::table(name).expect("tabel tarik");
        let cols: Vec<String> = pull_cols(t).iter().map(|c| q(c)).collect();
        let sql = format!(
            "SELECT \"_rev\", json_build_object({}) FROM {} WHERE \"_rev\" > $1 ORDER BY \"_rev\" LIMIT $2",
            pull_cols(t).iter().zip(&cols).map(|(c, qc)| format!("'{c}', {qc}")).collect::<Vec<_>>().join(", "),
            q(t.name)
        );
        for r in db.query(&sql, &[&since, &limit]).await? {
            let rev: i64 = r.get(0);
            let row: Value = r.get(1);
            items.push((rev, json!({"t": name, "rev": rev, "r": row})));
        }
    }
    for r in db.query("SELECT tbl, k1, k2, \"_rev\" FROM tombstones WHERE \"_rev\" > $1 ORDER BY \"_rev\" LIMIT $2", &[&since, &limit]).await? {
        let rev: i64 = r.get(3);
        let (tbl, k1, k2): (String, String, String) = (r.get(0), r.get(1), r.get(2));
        let mut k = vec![Value::String(k1)];
        if !k2.is_empty() {
            k.push(Value::String(k2));
        }
        items.push((rev, json!({"t": tbl, "rev": rev, "hapus": k})));
    }
    items.sort_by_key(|(rev, _)| *rev);
    let more = items.len() as i64 > limit;
    items.truncate(limit as usize);
    // Setiap daftar per tabel adalah awalan terurut; potong di `_rev` ke-limit agar tidak ada yang terlewat.
    let until = items.last().map(|(r, _)| *r).unwrap_or(since);
    let max: i64 = db.query_one("SELECT COALESCE(last_value, 0) FROM ajt_rev", &[]).await?.get(0);
    Ok(json!({
        "perubahan": items.into_iter().map(|(_, v)| v).collect::<Vec<_>>(),
        "sampai": until,
        "lagi": more,
        "terbaru": max,
    }))
}

// ---------- kirim peristiwa ----------

#[derive(Deserialize)]
pub struct Event {
    pub id: String,
    #[serde(default)]
    pub user: String,
    #[serde(rename = "createdAt", default)]
    pub created_at: i64,
    #[serde(default)]
    pub offline: bool,
    #[serde(default)]
    pub kind: String,
    /// Atasan yang menyetujui di HP (memasukkan PIN-nya) bila akun pembuat tidak punya izin.
    #[serde(default)]
    pub approver: String,
    #[serde(default)]
    pub changes: Vec<Change>,
}

#[derive(Deserialize)]
pub struct Change {
    pub t: String,
    /// i = baris baru, u = ubah, d = hapus.
    pub op: String,
    #[serde(default)]
    pub k: Vec<Value>,
    /// `_rev` baris resmi yang terakhir dilihat HP (0 = belum pernah).
    #[serde(default)]
    pub base: i64,
    /// Kolom baru (i: seluruh baris; u: kolom yang berubah saja).
    #[serde(default)]
    pub set: Map<String, Value>,
    /// Nilai kolom tersebut pada baris resmi yang terakhir dilihat HP.
    #[serde(default)]
    pub was: Map<String, Value>,
}

/// Peristiwa gagal: ditolak (alasan untuk HP, tersimpan permanen) atau galat database (seluruh kiriman diulang HP).
pub enum Fail {
    Reject(String),
    Db(tokio_postgres::Error),
}

impl From<tokio_postgres::Error> for Fail {
    fn from(e: tokio_postgres::Error) -> Self {
        Fail::Db(e)
    }
}

#[allow(non_snake_case)]
fn Reject(s: String) -> Fail {
    Fail::Reject(s)
}

/// Galat database yang membuat seluruh kiriman diulang (bukan penolakan peristiwa).
pub enum PushError {
    Db(tokio_postgres::Error),
}

impl From<tokio_postgres::Error> for PushError {
    fn from(e: tokio_postgres::Error) -> Self {
        PushError::Db(e)
    }
}

fn wib_day(ms: i64) -> i64 {
    crate::fmt::wib_day(ms)
}

fn key_params(t: &TableDef, key: &[Val]) -> (String, Vec<Box<dyn ToSql + Sync + Send>>) {
    let wheres: Vec<String> = t.pk.iter().enumerate().map(|(j, p)| format!("{} = ${}", q(p), j + 1)).collect();
    (wheres.join(" AND "), key.iter().map(|v| v.param()).collect())
}

fn refs(params: &[Box<dyn ToSql + Sync + Send>]) -> Vec<&(dyn ToSql + Sync)> {
    params.iter().map(|b| b.as_ref() as &(dyn ToSql + Sync)).collect()
}

/// Baris resmi saat ini (beserta `_rev` dan `_device`), dikunci untuk transaksi ini.
async fn current(tx: &Transaction<'_>, t: &TableDef, key: &[Val], lock: bool) -> Result<Option<Map<String, Value>>, tokio_postgres::Error> {
    let (w, params) = key_params(t, key);
    let mut cols: Vec<String> = t.cols.iter().map(|c| format!("'{c}', {}", q(c))).collect();
    cols.push("'_rev', \"_rev\"".into());
    cols.push("'_device', \"_device\"".into());
    let sql = format!("SELECT json_build_object({}) FROM {} WHERE {w}{}", cols.join(", "), q(t.name), if lock { " FOR UPDATE" } else { "" });
    Ok(tx.query_opt(&sql, &refs(&params)).await?.and_then(|r| match r.get::<_, Value>(0) {
        Value::Object(m) => Some(m),
        _ => None,
    }))
}

fn same(a: Option<&Value>, b: Option<&Value>, int: bool) -> bool {
    let d = |v: Option<&Value>| v.map(|v| decode(v, int).unwrap_or(Val::Null)).unwrap_or(Val::Null);
    d(a) == d(b)
}

fn text(m: &Map<String, Value>, k: &str) -> String {
    match m.get(k) {
        Some(Value::String(s)) => s.clone(),
        Some(Value::Number(n)) => n.to_string(),
        _ => String::new(),
    }
}

fn int(m: &Map<String, Value>, k: &str) -> Option<i64> {
    m.get(k).and_then(|v| decode(v, true).ok()).and_then(|v| if let Val::Int(n) = v { Some(n) } else { None })
}

/// Izin yang dibutuhkan satu perubahan, ditentukan dari isinya (bukan dari label HP).
fn needed(t: &str, op: &str, set: &Map<String, Value>, cur: Option<&Map<String, Value>>) -> Result<Vec<&'static str>, Fail> {
    let has = |c: &str| set.contains_key(c);
    // Penanda bahwa struk bernomor sementara sudah dicetak: catatan dari HP pembuatnya, bukan perubahan nota atau tiket.
    if matches!(t, "Sale" | "Ticket") && op == "u" && !set.is_empty() && set.keys().all(|c| c == "tempPrinted") {
        return Ok(vec![]);
    }
    Ok(match t {
        "Sale" if op == "i" => {
            let mut v = vec!["jual"];
            if int(set, "discount").unwrap_or(0) > 0 {
                v.push("diskon");
            }
            v
        }
        "Sale" if has("voidedAt") && int(set, "voidedAt").is_some() => vec!["batal_nota"],
        "Sale" => vec!["jual"],
        "SaleLine" => vec!["jual"],
        "StockMovement" => {
            if op != "i" {
                return Err(Reject("Catatan stok tidak bisa diubah atau dihapus.".into()));
            }
            let kind = text(set, "kind").to_uppercase();
            if kind == "RETUR" {
                vec!["retur"]
            } else if kind.contains("BATAL JUAL") {
                vec!["batal_nota"]
            } else if kind.contains("JUAL") {
                vec!["jual"]
            } else if kind.contains("BATAL MASUK") || kind.contains("MASUK") {
                vec!["stok_masuk"]
            } else if kind.contains("SERVIS") || kind.contains("PART") {
                vec!["servis_kelola"]
            } else {
                vec!["stok_koreksi"]
            }
        }
        "StockReceipt" => vec!["stok_masuk"],
        "Product" if op == "u" && set.keys().all(|c| c == "averageCost") => vec!["stok_masuk"],
        "Product" | "Category" | "UnitDef" => vec!["barang_kelola"],
        "Ticket" if op == "i" => vec!["servis_terima"],
        "Ticket" => {
            let pickup = ["pickedAt", "cash", "paymentMethod"].iter().any(|c| has(c));
            let other = set.keys().any(|c| !["pickedAt", "cash", "paymentMethod", "stage", "stageChangedAt", "revision"].contains(&c.as_str()));
            let to_collected = text(set, "stage") == "COLLECTED";
            let mut v = Vec::new();
            if pickup || to_collected {
                v.push("servis_ambil");
            }
            if other || (has("stage") && !to_collected) {
                v.push("servis_kelola");
            }
            if v.is_empty() {
                v.push("servis_kelola");
            }
            let _ = cur;
            v
        }
        "RepairPart" => vec!["servis_kelola"],
        "CashEntry" | "CashCount" | "SaleReturn" if op != "i" => return Err(Reject("Catatan kas dan retur tidak bisa diubah atau dihapus.".into())),
        "SaleReturn" => vec!["retur"],
        "CashCount" => vec!["kas"],
        "CashEntry" => vec![crate::kas::permission(&text(set, "kind")).ok_or_else(|| Reject("Jenis catatan kas tidak dikenal.".into()))?],
        "AuditEvent" if op == "i" => vec![],
        "AuditEvent" => return Err(Reject("Catatan aktivitas tidak bisa diubah.".into())),
        "Operator" | "StoreProfile" | "ReceiptSettings" => return Err(Reject("Data ini diatur dari web admin.".into())),
        _ => return Err(Reject(format!("Data {t} tidak dikenal server."))),
    })
}

fn perm_label(p: &str) -> &'static str {
    akses::PERMISSIONS.iter().find(|(k, _)| *k == p).map(|(_, d)| *d).unwrap_or("tindakan ini")
}

/// Ringkasan satu peristiwa yang sudah diterapkan, untuk cek stok dan jawaban ke HP.
#[derive(Default)]
struct Applied {
    keys: Vec<(&'static TableDef, Vec<Val>)>,
    stock_products: HashSet<String>,
    numbers: Vec<Value>,
    cost_conflicts: Vec<String>,
    /// Peristiwa migrasi: hanya data yang dibuat sebelum waktu ini (lihat migration_until), dan jumlah baris yang dilewati.
    migrate_until: Option<i64>,
    skipped: usize,
}

/// Terapkan satu perubahan. Tabrakan per kolom: nilai server sudah diubah pihak lain sejak dilihat HP dan berbeda dari nilai baru.
async fn apply_change(
    tx: &Transaction<'_>,
    device: &str,
    user: &Access,
    approver: Option<&Access>,
    ev: &Event,
    c: &Change,
    now: i64,
    out: &mut Applied,
) -> Result<(), Fail> {
    let t = db::table(&c.t).ok_or_else(|| Reject(format!("Data {} tidak dikenal server.", c.t)))?;
    if c.k.len() != t.pk.len() {
        return Err(Reject("Kiriman tidak valid (kunci).".into()));
    }
    let mut key = Vec::new();
    for (j, k) in c.k.iter().enumerate() {
        match decode(k, t.is_int(t.pk[j])) {
            Ok(Val::Null) | Err(_) => return Err(Reject("Kiriman tidak valid (kunci).".into())),
            Ok(v) => key.push(v),
        }
    }
    let mut set = c.set.clone();
    for col in SERVER_COLS {
        set.remove(*col);
    }
    set.retain(|col, _| t.cols.contains(&col.as_str()) && !t.pk.contains(&col.as_str()));
    let cur = current(tx, t, &key, true).await?;
    // Migrasi data lama dari HP saat pertama pindah ke data terpusat: hanya menambah baris yang belum ada di server,
    // tidak pernah menimpa atau menghapus. Tanpa cek izin agar data toko yang hanya ada di HP itu tidak hilang, jadi dibatasi:
    // hanya saat HP pindah dan hanya data dari sebelum pindah. Baris di luar itu dilewati; HP tetap menyimpannya.
    if ev.kind == "migrasi" {
        if c.op != "i" {
            return Err(Reject("Migrasi hanya boleh menambah data.".into()));
        }
        if matches!(t.name, "Operator" | "StoreProfile" | "ReceiptSettings") {
            return Ok(());
        }
        if cur.is_none() {
            if !migratable(tx, t.name, &set, &c.k, device, out.migrate_until).await? {
                out.skipped += 1;
                return Ok(());
            }
            let mut row = set.clone();
            for (j, p) in t.pk.iter().enumerate() {
                row.insert((*p).into(), c.k[j].clone());
            }
            if let Some(Value::String(tn)) = c.set.get("tempNumber") {
                row.insert("tempNumber".into(), Value::String(tn.clone()));
            }
            insert(tx, t, &row, device, now).await?;
            out.keys.push((t, key));
        }
        return Ok(());
    }
    let mut approved = false;
    for p in needed(t.name, &c.op, &set, cur.as_ref())? {
        if user.can(p) {
            continue;
        }
        match approver {
            Some(a) if a.can(p) => approved = true,
            Some(a) => return Err(Reject(format!("{} tidak punya izin menyetujui: {}.", a.name, perm_label(p)))),
            None => return Err(Reject(format!("Akun {} tidak punya izin: {}.", user.name, perm_label(p)))),
        }
    }
    let mine = cur.as_ref().map(|m| text(m, "_device") == device).unwrap_or(false);
    let changed_by_other = cur.as_ref().map(|m| !mine && int(m, "_rev").unwrap_or(0) > c.base).unwrap_or(false);
    let label = conflict_label(t.name);

    match (c.op.as_str(), cur.as_ref()) {
        ("d", None) => return Ok(()), // sudah terhapus: hasil sama
        ("d", Some(_)) if changed_by_other => return Err(Reject(format!("{label} sudah diubah di HP lain, tidak jadi dihapus."))),
        ("d", Some(_)) => {
            let (w, params) = key_params(t, &key);
            tx.execute(&format!("DELETE FROM {} WHERE {w}", q(t.name)), &refs(&params)).await?;
        }
        ("u", None) if c.base > 0 => return Err(Reject(format!("{label} sudah dihapus di HP lain."))),
        ("i" | "u", None) => {
            // Baris baru. Kunci dari HP (UUID atau nama master); sertakan kunci di baris.
            let mut row = set.clone();
            for (j, p) in t.pk.iter().enumerate() {
                row.insert((*p).into(), c.k[j].clone());
            }
            if t.name == "Sale" || t.name == "Ticket" {
                if let Some(Value::String(tn)) = c.set.get("tempNumber") {
                    row.insert("tempNumber".into(), Value::String(tn.clone()));
                }
            }
            insert(tx, t, &row, device, now).await?;
        }
        ("i" | "u", Some(m)) => {
            // Ubah: hanya kolom yang berubah. Tabrakan bila pihak lain sudah mengubah kolom yang sama ke nilai lain.
            let mut cols = Map::new();
            for (col, v) in &set {
                let int = t.is_int(col);
                if same(m.get(col), Some(v), int) {
                    continue; // sudah sama
                }
                let was = c.was.get(col);
                let conflict = if mine {
                    false
                } else if c.op == "i" || was.is_none() {
                    changed_by_other
                } else {
                    !same(m.get(col), was, int)
                };
                if conflict {
                    if t.name == "Product" && col == "averageCost" {
                        out.cost_conflicts.push(text(m, "id"));
                        continue; // dihitung ulang setelah stok masuk (lihat recompute_cost)
                    }
                    return Err(Reject(format!("{label} sudah diubah di HP lain ({}). Perubahan Anda tidak disimpan.", col_label(col))));
                }
                cols.insert(col.clone(), v.clone());
            }
            if t.name == "Sale" && cols.contains_key("voidedAt") && int(m, "voidedAt").is_some() {
                return Err(Reject("Nota ini sudah dibatalkan di HP lain.".into()));
            }
            if !cols.is_empty() {
                update(tx, t, &key, &cols, device, now).await?;
            }
        }
        (other, _) => return Err(Reject(format!("Kiriman tidak valid (op {other})."))),
    }

    // Kebijakan (ABAC) yang bergantung pada isi.
    let after = current(tx, t, &key, false).await?;
    if let Some(a) = &after {
        // Kebijakan pembuat; bila atasan menyetujui tindakan ini, batas atasan yang berlaku untuk isi tindakan.
        policy_check(t.name, c, a, user, device, ev, approver)?;
        let _ = approved;
        if t.name == "StockMovement" {
            out.stock_products.insert(text(a, "productId"));
        }
        if t.name == "RepairPart" {
            out.stock_products.insert(text(a, "productId"));
        }
        if (t.name == "Sale" || t.name == "Ticket") && c.op == "i" {
            out.numbers.push(json!({"t": t.name, "id": text(a, "id"), "number": text(a, "number"), "tempNumber": a.get("tempNumber")}));
        }
    }
    out.keys.push((t, key));
    Ok(())
}

/// Bolehkah baris yang belum ada di server ini ditambahkan sebagai data lama HP?
async fn migratable(tx: &Transaction<'_>, t: &str, set: &Map<String, Value>, k: &[Value], device: &str, until: Option<i64>) -> Result<bool, tokio_postgres::Error> {
    let Some(until) = until else { return Ok(false) };
    // Baris anak ikut induknya: induknya harus ada dan berasal dari HP ini.
    let parent = match t {
        "SaleLine" => Some(("Sale", text(set, "saleId"))),
        "RepairPart" => Some(("Ticket", k.first().and_then(|v| v.as_str()).unwrap_or("").to_string())),
        _ => None,
    };
    if let Some((table, id)) = parent {
        let sql = format!("SELECT 1 FROM {} WHERE id = $1 AND \"_device\" = $2 AND \"createdAt\" < $3", q(table));
        return Ok(tx.query_opt(&sql, &[&id, &device, &until]).await?.is_some());
    }
    let dated = db::table(t).map(|d| d.cols.contains(&"createdAt")).unwrap_or(false);
    Ok(!dated || int(set, "createdAt").map(|at| at < until).unwrap_or(false))
}

fn conflict_label(t: &str) -> &'static str {
    match t {
        "Product" => "Barang ini",
        "Category" => "Kategori ini",
        "UnitDef" => "Satuan ini",
        "Ticket" => "Tiket servis ini",
        "RepairPart" => "Suku cadang servis ini",
        "Sale" | "SaleLine" => "Nota ini",
        "StockReceipt" => "Catatan stok masuk ini",
        _ => "Data ini",
    }
}

fn col_label(c: &str) -> &str {
    match c {
        "name" => "nama",
        "price" => "harga",
        "category" => "kategori",
        "unit" => "satuan",
        "minimum" => "stok minimum",
        "barcode" => "barcode",
        "stage" => "tahap",
        "technician" => "teknisi",
        "estimate" => "estimasi",
        "approved" => "persetujuan",
        "pickedAt" | "cash" => "pengambilan",
        "cancelled" => "pembatalan",
        "quantity" => "jumlah",
        other => other,
    }
}

fn policy_check(t: &str, c: &Change, row: &Map<String, Value>, user: &Access, device: &str, ev: &Event, approver: Option<&Access>) -> Result<(), Fail> {
    if !user.policy.device_ok(device) {
        return Err(Reject(format!("Akun {} tidak diizinkan dipakai di HP ini.", user.name)));
    }
    if !user.policy.hour_ok(ev.created_at) {
        return Err(Reject(format!("Akun {} hanya boleh dipakai pada jam kerja.", user.name)));
    }
    let user = approver.unwrap_or(user);
    let p = &user.policy;
    if t == "Sale" && c.op == "i" {
        if let Some(max) = p.max_discount_pct {
            let (disc, sub) = (int(row, "discount").unwrap_or(0), int(row, "subtotal").unwrap_or(0));
            if disc > 0 && disc * 100 > max * sub {
                return Err(Reject(format!("Diskon melebihi batas {max}% untuk akun {}.", user.name)));
            }
        }
    }
    if t == "Sale" && c.set.contains_key("voidedAt") && int(row, "voidedAt").is_some() {
        if p.void_same_day && wib_day(int(row, "createdAt").unwrap_or(0)) != wib_day(int(row, "voidedAt").unwrap_or(0)) {
            return Err(Reject("Nota hanya bisa dibatalkan pada hari yang sama.".into()));
        }
        if p.void_own_only && !text(row, "operatorId").eq_ignore_ascii_case(&user.username) {
            return Err(Reject("Hanya nota buatan sendiri yang bisa dibatalkan.".into()));
        }
    }
    Ok(())
}

async fn insert(tx: &Transaction<'_>, t: &TableDef, row: &Map<String, Value>, device: &str, now: i64) -> Result<(), Fail> {
    let mut cols = Vec::new();
    let mut params: Vec<Box<dyn ToSql + Sync + Send>> = Vec::new();
    for col in t.cols {
        let Some(raw) = row.get(*col) else { continue };
        let v = decode(raw, t.is_int(col)).map_err(|_| Reject(format!("Kiriman tidak valid (kolom {col}).")))?;
        cols.push(q(col));
        params.push(v.param_for(t.is_int(col)));
    }
    cols.push("\"_device\"".into());
    params.push(Box::new(Some(device.to_string())));
    cols.push("\"_syncedAt\"".into());
    params.push(Box::new(Some(now)));
    let ph: Vec<String> = (1..=cols.len()).map(|n| format!("${n}")).collect();
    let sql = format!("INSERT INTO {} ({}) VALUES ({})", q(t.name), cols.join(", "), ph.join(", "));
    tx.execute(&sql, &refs(&params)).await.map_err(|e| {
        if e.code() == Some(&tokio_postgres::error::SqlState::UNIQUE_VIOLATION) {
            Reject(format!("{} dengan nama/kode yang sama sudah ada.", conflict_label(t.name)))
        } else if e.code() == Some(&tokio_postgres::error::SqlState::NOT_NULL_VIOLATION) {
            Reject("Kiriman tidak lengkap.".into())
        } else {
            Fail::Db(e)
        }
    })?;
    Ok(())
}

async fn update(tx: &Transaction<'_>, t: &TableDef, key: &[Val], cols: &Map<String, Value>, device: &str, now: i64) -> Result<(), Fail> {
    let mut params: Vec<Box<dyn ToSql + Sync + Send>> = key.iter().map(|v| v.param()).collect();
    let mut sets = Vec::new();
    for (col, raw) in cols {
        let int = t.is_int(col);
        let v = decode(raw, int).map_err(|_| Reject(format!("Kiriman tidak valid (kolom {col}).")))?;
        params.push(v.param_for(int));
        sets.push(format!("{} = ${}", q(col), params.len()));
    }
    params.push(Box::new(Some(device.to_string())));
    sets.push(format!("\"_device\" = ${}", params.len()));
    params.push(Box::new(Some(now)));
    sets.push(format!("\"_syncedAt\" = ${}", params.len()));
    let (w, _) = key_params(t, key);
    tx.execute(&format!("UPDATE {} SET {} WHERE {w}", q(t.name), sets.join(", ")), &refs(&params)).await?;
    Ok(())
}

/// Stok tersedia = jumlah gerak stok − suku cadang servis yang masih dicadangkan (sama dengan HP dan web admin).
pub async fn available(tx: &impl tokio_postgres::GenericClient, product: &str) -> Result<(i64, String), tokio_postgres::Error> {
    let r = tx
        .query_one(
            r#"SELECT COALESCE((SELECT SUM("quantityDelta") FROM "StockMovement" WHERE "productId" = $1), 0)::bigint
                 - COALESCE((SELECT SUM(COALESCE(r.consumed, r.quantity)) FROM "RepairPart" r JOIN "Ticket" t ON t.id = r."ticketId"
                      WHERE r."productId" = $1 AND t.stage <> 'COLLECTED'), 0)::bigint,
                COALESCE((SELECT name FROM "Product" WHERE id = $1), '')"#,
            &[&product],
        )
        .await?;
    Ok((r.get(0), r.get(1)))
}

/// Dua HP mencatat stok masuk bersamaan: harga pokok rata-rata dihitung ulang di server dari nilai resmi terkini,
/// dengan rumus yang sama seperti HP (jumlah disimpan x100).
async fn recompute_cost(tx: &Transaction<'_>, product: &str, received: i64, paid: i64) -> Result<(), tokio_postgres::Error> {
    let r = tx
        .query_one(
            r#"SELECT COALESCE((SELECT SUM("quantityDelta") FROM "StockMovement" WHERE "productId" = $1), 0)::bigint,
                      COALESCE((SELECT "averageCost" FROM "Product" WHERE id = $1), 0)::bigint"#,
            &[&product],
        )
        .await?;
    let (after, cost): (i64, i64) = (r.get(0), r.get(1));
    let before = (after - received) as i128;
    let total = before + received as i128;
    if total <= 0 {
        return Ok(());
    }
    let num = before * cost as i128 + paid as i128 * 100;
    let avg = ((num * 2 + total) / (total * 2)) as i64; // bulat setengah ke atas
    tx.execute(r#"UPDATE "Product" SET "averageCost" = $2 WHERE id = $1 AND "averageCost" IS DISTINCT FROM $2"#, &[&product, &avg]).await?;
    Ok(())
}

/// Baris resmi untuk kunci yang disentuh (null = tidak ada), agar HP menyamakan salinannya.
async fn official_rows(tx: &Transaction<'_>, ev: &Event) -> Result<Vec<Value>, tokio_postgres::Error> {
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    for c in &ev.changes {
        let Some(t) = db::table(&c.t) else { continue };
        if c.k.len() != t.pk.len() {
            continue;
        }
        let key: Option<Vec<Val>> = c.k.iter().enumerate().map(|(j, k)| decode(k, t.is_int(t.pk[j])).ok()).collect();
        let Some(key) = key else { continue };
        if !seen.insert(format!("{}:{:?}", t.name, key)) {
            continue;
        }
        let row = current(tx, t, &key, false).await?;
        let rev = row.as_ref().and_then(|m| int(m, "_rev"));
        let row = row.map(|mut m| {
            m.remove("_device");
            m.remove("_rev");
            Value::Object(m)
        });
        out.push(json!({"t": t.name, "k": c.k, "rev": rev, "r": row.unwrap_or(Value::Null)}));
    }
    Ok(out)
}

/// Catatan server tentang satu peristiwa, di log aktivitas web admin.
async fn audit(tx: &Transaction<'_>, id: &str, ev: &Event, device: &str, now: i64, description: &str) -> Result<(), tokio_postgres::Error> {
    tx.execute(
        r#"INSERT INTO "AuditEvent" (id, "operatorId", "operatorName", "referenceId", description, "createdAt", "_device", "_syncedAt")
           VALUES ($1, $2, $2, $3, $4, $5, $6, $5)"#,
        &[&id, &ev.user, &ev.id, &description, &now, &device],
    )
    .await?;
    Ok(())
}

/// Terapkan kiriman peristiwa dari satu HP, berurutan. Jawaban per peristiwa.
pub async fn push(db: &mut deadpool_postgres::Object, device: &str, events: Vec<Event>, now: i64) -> Result<Vec<Value>, PushError> {
    let mut results = Vec::new();
    let mut users: HashMap<String, Option<Access>> = HashMap::new();
    for ev in events {
        let tx = db.transaction().await?;
        tx.execute("SELECT pg_advisory_xact_lock($1)", &[&LOCK]).await?;
        // Kirim ulang peristiwa yang sama: jawab dengan hasil yang tersimpan.
        if let Some(r) = tx.query_opt("SELECT status, reason, result FROM events WHERE id = $1", &[&ev.id]).await? {
            let (status, reason, result): (String, Option<String>, Option<Value>) = (r.get(0), r.get(1), r.get(2));
            let rows = official_rows(&tx, &ev).await?;
            tx.commit().await?;
            let mut v = result.unwrap_or_else(|| json!({}));
            v["id"] = json!(ev.id);
            v["status"] = json!(status);
            v["alasan"] = json!(reason);
            v["baris"] = json!(rows);
            results.push(v);
            continue;
        }
        if ev.id.is_empty() || ev.id.len() > 64 {
            tx.rollback().await?;
            results.push(json!({"id": ev.id, "status": "ditolak", "alasan": "Peristiwa tanpa ID."}));
            continue;
        }
        let acc = match users.get(&ev.user.to_lowercase()) {
            Some(a) => a.clone(),
            None => {
                let a = if akses::known_on_device(&*tx, device, &ev.user).await? { akses::access(&*tx, &ev.user).await? } else { None };
                users.insert(ev.user.to_lowercase(), a.clone());
                a
            }
        };
        let appr = if ev.approver.is_empty() {
            None
        } else if akses::known_on_device(&*tx, device, &ev.approver).await? {
            akses::access(&*tx, &ev.approver).await?
        } else {
            None
        };
        let bad_approver = !ev.approver.is_empty() && appr.is_none();
        tx.execute("SAVEPOINT ev", &[]).await?;
        let outcome: Result<Applied, Fail> = async {
            let Some(acc) = acc.as_ref() else {
                return Err(Reject(format!("Akun {} belum login di HP ini atau sudah dinonaktifkan.", ev.user)));
            };
            if bad_approver {
                return Err(Reject(format!("Penyetuju {} belum login di HP ini atau sudah dinonaktifkan.", ev.approver)));
            }
            let mut applied = Applied::default();
            if ev.kind == "migrasi" {
                applied.migrate_until = migration_until(&*tx, device, acc, now).await?;
            }
            for c in &ev.changes {
                apply_change(&tx, device, acc, appr.as_ref(), &ev, c, now, &mut applied).await?;
            }
            // Stok masuk bersamaan dari dua HP: harga pokok dihitung ulang dari nilai resmi.
            for p in applied.cost_conflicts.clone() {
                for c in ev.changes.iter().filter(|c| c.t == "StockReceipt" && c.op == "i" && text(&c.set, "productId") == p) {
                    recompute_cost(&tx, &p, int(&c.set, "quantity").unwrap_or(0), int(&c.set, "amountPaid").unwrap_or(0)).await?;
                }
            }
            if ev.kind != "migrasi" {
                crate::kas::check(&tx, &ev).await?;
            }
            Ok(applied)
        }
        .await;
        let mut flags = Vec::new();
        let outcome = match outcome {
            Ok(applied) => {
                // Cek stok setelah peristiwa: online ditolak bila kurang; offline diterima dan ditandai.
                let sold: HashSet<String> = ev
                    .changes
                    .iter()
                    .filter(|c| (c.t == "StockMovement" && int(&c.set, "quantityDelta").unwrap_or(0) < 0) || c.t == "RepairPart")
                    .filter_map(|c| c.set.get("productId").and_then(|v| v.as_str()).map(String::from).or_else(|| c.k.get(1).and_then(|v| v.as_str()).map(String::from)))
                    .filter(|p| applied.stock_products.contains(p))
                    .collect();
                let mut short = None;
                for p in sold.iter().filter(|_| ev.kind != "migrasi") {
                    let (avail, name) = available(&*tx, p).await?;
                    if avail < 0 {
                        if ev.offline {
                            flags.push((p.clone(), avail));
                        } else {
                            short = Some(format!("Stok {name} tidak cukup (kurang {}). Mungkin sudah terjual di HP lain.", -avail));
                            break;
                        }
                    }
                }
                match short {
                    Some(msg) => Err(Reject(msg)),
                    None => Ok(applied),
                }
            }
            Err(e) => Err(e),
        };
        match outcome {
            Ok(applied) => {
                tx.execute("RELEASE SAVEPOINT ev", &[]).await?;
                for (p, avail) in &flags {
                    tx.execute(
                        "INSERT INTO stock_flags (product_id, event_id, device, username, available_after, created_at) VALUES ($1,$2,$3,$4,$5,$6)",
                        &[p, &ev.id, &device, &ev.user, avail, &now],
                    )
                    .await?;
                }
                if applied.skipped > 0 {
                    audit(&tx, &format!("lewati-{}", ev.id), &ev, device, now,
                        &format!("{} data lama dari HP ini tidak dipindahkan: dibuat setelah HP pindah, atau HP tidak berhak memindahkan data", applied.skipped)).await?;
                }
                let result = json!({"nomor": applied.numbers, "stokMinus": flags.iter().map(|(p, a)| json!({"productId": p, "tersedia": a})).collect::<Vec<_>>()});
                tx.execute(
                    "INSERT INTO events (id, device, username, kind, created_at, received_at, offline, status, result) VALUES ($1,$2,$3,$4,$5,$6,$7,'diterima',$8)",
                    &[&ev.id, &device, &ev.user, &ev.kind, &ev.created_at, &now, &ev.offline, &result],
                )
                .await?;
                let rows = official_rows(&tx, &ev).await?;
                tx.commit().await?;
                let mut v = result;
                v["id"] = json!(ev.id);
                v["status"] = json!("diterima");
                v["baris"] = json!(rows);
                results.push(v);
            }
            Err(Fail::Db(e)) => {
                tx.rollback().await.ok();
                return Err(PushError::Db(e));
            }
            Err(Fail::Reject(reason)) => {
                tx.execute("ROLLBACK TO SAVEPOINT ev", &[]).await?;
                tx.execute(
                    "INSERT INTO events (id, device, username, kind, created_at, received_at, offline, status, reason) VALUES ($1,$2,$3,$4,$5,$6,$7,'ditolak',$8)",
                    &[&ev.id, &device, &ev.user, &ev.kind, &ev.created_at, &now, &ev.offline, &reason],
                )
                .await?;
                // Catat di log aktivitas agar terlihat di web admin.
                audit(&tx, &format!("tolak-{}", ev.id), &ev, device, now,
                    &format!("Server menolak {}: {reason}", if ev.kind.is_empty() { "perubahan" } else { &ev.kind })).await?;
                let rows = official_rows(&tx, &ev).await?;
                tx.commit().await?;
                results.push(json!({"id": ev.id, "status": "ditolak", "alasan": reason, "baris": rows}));
            }
        }
    }
    Ok(results)
}

