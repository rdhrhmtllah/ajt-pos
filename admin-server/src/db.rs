//! Skema Postgres dan penerapan perubahan sinkron dari HP.

use serde::Deserialize;
use serde_json::Value;
use std::collections::HashMap;
use tokio_postgres::types::ToSql;

/// Tabel cermin dari database Room di HP (skema versi 7). Hanya kolom di sini yang diterima;
/// kolom lain (misalnya hash PIN petugas) dibuang.
pub struct TableDef {
    pub name: &'static str,
    pub pk: &'static [&'static str],
    pub cols: &'static [&'static str],
    pub ints: &'static [&'static str],
}

impl TableDef {
    pub fn is_int(&self, col: &str) -> bool {
        self.ints.contains(&col)
    }
}

pub const TABLES: &[TableDef] = &[
    TableDef { name: "Operator", pk: &["id"], cols: &["id", "name"], ints: &[] },
    TableDef {
        name: "Product",
        pk: &["id"],
        cols: &["id", "name", "category", "unit", "price", "averageCost", "minimum", "barcode", "purchaseUnit", "purchaseFactor"],
        ints: &["price", "averageCost", "minimum", "purchaseFactor"],
    },
    TableDef {
        name: "StockMovement",
        pk: &["id"],
        cols: &["id", "productId", "quantityDelta", "kind", "referenceId", "operatorId", "createdAt"],
        ints: &["quantityDelta", "createdAt"],
    },
    TableDef {
        name: "StockReceipt",
        pk: &["id"],
        cols: &["id", "productId", "quantity", "amountPaid", "supplier", "operatorId", "createdAt", "priorCost", "reversalReason"],
        ints: &["quantity", "amountPaid", "createdAt", "priorCost"],
    },
    TableDef {
        name: "Sale",
        pk: &["id"],
        cols: &["id", "operatorId", "operatorName", "createdAt", "subtotal", "discount", "discountReason", "total", "cashReceived",
            "paymentMethod", "voidedAt", "voidReason", "voidedBy", "number", "tempNumber", "tempPrinted"],
        ints: &["createdAt", "subtotal", "discount", "total", "cashReceived", "voidedAt", "tempPrinted"],
    },
    TableDef {
        name: "SaleLine",
        pk: &["id"],
        cols: &["id", "saleId", "productId", "productName", "quantity", "unit", "price", "averageCost", "total"],
        ints: &["quantity", "price", "averageCost", "total"],
    },
    TableDef {
        name: "AuditEvent",
        pk: &["id"],
        cols: &["id", "operatorId", "operatorName", "referenceId", "description", "createdAt"],
        ints: &["createdAt"],
    },
    TableDef {
        name: "Ticket",
        pk: &["id"],
        cols: &["id", "customer", "phone", "address", "device", "complaint", "createdAt", "stage", "technician", "estimate", "approved",
            "price", "cancelled", "cash", "pickedAt", "revision", "paymentMethod", "stageChangedAt", "number", "tempNumber", "tempPrinted", "warrantyOf"],
        ints: &["createdAt", "estimate", "approved", "price", "cancelled", "cash", "pickedAt", "revision", "stageChangedAt", "tempPrinted"],
    },
    TableDef {
        name: "RepairPart",
        pk: &["ticketId", "productId"],
        cols: &["ticketId", "productId", "quantity", "consumed", "unitCost"],
        ints: &["quantity", "consumed", "unitCost"],
    },
    // Uang di luar penjualan dan pengambilan servis (lihat kas.rs). amount positif = masuk, negatif = keluar. Hanya ditambah.
    TableDef {
        name: "CashEntry",
        pk: &["id"],
        cols: &["id", "kind", "amount", "method", "referenceId", "note", "operatorId", "operatorName", "createdAt"],
        ints: &["amount", "createdAt"],
    },
    // Hitungan uang fisik di laci toko. `expected` = hitungan sistem yang dilihat petugas saat itu.
    TableDef {
        name: "CashCount",
        pk: &["id"],
        cols: &["id", "counted", "expected", "note", "operatorId", "operatorName", "createdAt"],
        ints: &["counted", "expected", "createdAt"],
    },
    // Retur per baris nota. resellable = 1 kembali ke stok, 0 rusak (tidak menambah stok).
    TableDef {
        name: "SaleReturn",
        pk: &["id"],
        cols: &["id", "groupId", "saleId", "saleLineId", "productId", "productName", "quantity", "amount", "resellable", "reason", "operatorId",
            "operatorName", "createdAt"],
        ints: &["quantity", "amount", "resellable", "createdAt"],
    },
    TableDef { name: "Category", pk: &["name"], cols: &["name"], ints: &[] },
    TableDef { name: "UnitDef", pk: &["code"], cols: &["code", "allowsDecimal"], ints: &["allowsDecimal"] },
    TableDef {
        name: "ReceiptSettings",
        pk: &["id"],
        cols: &["id", "printerName", "paperColumns", "autoPrint", "cutPaper", "storeName", "address", "phone", "footer"],
        ints: &["id", "paperColumns", "autoPrint", "cutPaper"],
    },
    // Setelan toko bersama: hanya diubah dari web admin, ditarik semua HP (lihat pusat.rs).
    TableDef {
        name: "StoreProfile",
        pk: &["id"],
        cols: &["id", "storeName", "address", "phone", "website", "footer", "receiptStyle", "showLogo", "openHours", "serviceWarranty", "returnDays"],
        ints: &["id", "showLogo", "returnDays"],
    },
];

pub fn table(name: &str) -> Option<&'static TableDef> {
    TABLES.iter().find(|t| t.name == name)
}

pub fn q(ident: &str) -> String {
    format!("\"{}\"", ident.replace('"', "\"\""))
}

const APP_SCHEMA: &str = r#"
CREATE TABLE IF NOT EXISTS users (
  username TEXT PRIMARY KEY, salt BYTEA NOT NULL, hash BYTEA NOT NULL, created_at BIGINT NOT NULL);
CREATE UNIQUE INDEX IF NOT EXISTS users_lower ON users (lower(username));
CREATE TABLE IF NOT EXISTS sessions (
  token_hash TEXT PRIMARY KEY, username TEXT NOT NULL, expires_at BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS devices (
  id TEXT PRIMARY KEY, name TEXT NOT NULL, token_hash TEXT UNIQUE, created_at BIGINT NOT NULL,
  last_sync_at BIGINT, last_seq BIGINT, revoked_at BIGINT);
CREATE TABLE IF NOT EXISTS pair_codes (
  code_hash TEXT PRIMARY KEY, created_by TEXT NOT NULL, expires_at BIGINT NOT NULL);
CREATE TABLE IF NOT EXISTS login_failures (
  key TEXT PRIMARY KEY, failures INT NOT NULL, until BIGINT NOT NULL);
"#;

pub fn schema_sql() -> String {
    let mut s = String::from(APP_SCHEMA);
    for t in TABLES {
        let mut cols: Vec<String> = t
            .cols
            .iter()
            .map(|c| format!("{} {}", q(c), if t.is_int(c) { "BIGINT" } else { "TEXT" }))
            .collect();
        cols.push("\"_device\" TEXT".into());
        cols.push("\"_syncedAt\" BIGINT".into());
        let pk: Vec<String> = t.pk.iter().map(|c| q(c)).collect();
        s.push_str(&format!("CREATE TABLE IF NOT EXISTS {} ({}, PRIMARY KEY ({}));\n", q(t.name), cols.join(", "), pk.join(", ")));
        // Kolom yang ditambahkan belakangan (mis. nomor nota) masuk ke tabel lama tanpa menyentuh datanya.
        for c in t.cols {
            s.push_str(&format!("ALTER TABLE {} ADD COLUMN IF NOT EXISTS {} {};\n", q(t.name), q(c), if t.is_int(c) { "BIGINT" } else { "TEXT" }));
        }
    }
    s.push_str(
        r#"
CREATE INDEX IF NOT EXISTS idx_sale_created ON "Sale" ("createdAt");
CREATE INDEX IF NOT EXISTS idx_line_sale ON "SaleLine" ("saleId");
CREATE INDEX IF NOT EXISTS idx_move_product ON "StockMovement" ("productId", "createdAt");
CREATE INDEX IF NOT EXISTS idx_receipt_product ON "StockReceipt" ("productId", "createdAt");
CREATE INDEX IF NOT EXISTS idx_audit_created ON "AuditEvent" ("createdAt");
CREATE INDEX IF NOT EXISTS idx_ticket_created ON "Ticket" ("createdAt");
CREATE INDEX IF NOT EXISTS idx_cash_created ON "CashEntry" ("createdAt");
CREATE INDEX IF NOT EXISTS idx_cash_ref ON "CashEntry" ("referenceId");
CREATE INDEX IF NOT EXISTS idx_count_created ON "CashCount" ("createdAt");
CREATE INDEX IF NOT EXISTS idx_return_sale ON "SaleReturn" ("saleId");
CREATE INDEX IF NOT EXISTS idx_part_product ON "RepairPart" ("productId");
"#,
    );
    s
}

/// Satu perubahan dari antrean HP.
#[derive(Deserialize)]
pub struct Change {
    #[serde(rename = "t")]
    pub table: String,
    pub op: String,
    #[serde(rename = "k", default)]
    pub key: Vec<Value>,
    #[serde(rename = "r", default)]
    pub row: HashMap<String, Value>,
}

#[derive(Deserialize)]
pub struct SyncRequest {
    #[serde(default)]
    pub seq: i64,
    #[serde(default)]
    pub changes: Vec<Change>,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Val {
    Null,
    Int(i64),
    Text(String),
}

impl Val {
    pub fn param(&self) -> Box<dyn ToSql + Sync + Send> {
        match self {
            Val::Null => Box::new(None::<String>),
            Val::Int(n) => Box::new(Some(*n)),
            Val::Text(s) => Box::new(Some(s.clone())),
        }
    }
    /// Param bertipe kolom: NULL harus sesuai tipe kolom agar Postgres menerima.
    pub fn param_for(&self, int: bool) -> Box<dyn ToSql + Sync + Send> {
        match (self, int) {
            (Val::Null, true) => Box::new(None::<i64>),
            _ => self.param(),
        }
    }
}

/// Ubah nilai JSON ke tipe kolom. Boolean dari HP diterima sebagai 0/1.
pub fn decode(v: &Value, int: bool) -> Result<Val, ()> {
    match v {
        Value::Null => Ok(Val::Null),
        Value::Bool(b) if int => Ok(Val::Int(*b as i64)),
        Value::Number(n) if int => n.as_i64().map(Val::Int).ok_or(()),
        Value::String(s) if int => s.trim().parse().map(Val::Int).map_err(|_| ()),
        Value::String(s) => Ok(Val::Text(s.clone())),
        Value::Number(n) => Ok(Val::Text(n.to_string())),
        _ => Err(()),
    }
}

#[derive(Debug)]
pub enum ApplyError {
    Bad(String),
    Db(tokio_postgres::Error),
}

impl From<tokio_postgres::Error> for ApplyError {
    fn from(e: tokio_postgres::Error) -> Self {
        ApplyError::Db(e)
    }
}

/// Simpan satu batch dalam transaksi yang diberikan. Kirim ulang batch yang sama aman (idempoten).
pub async fn apply_changes(tx: &tokio_postgres::Transaction<'_>, device: &str, now: i64, changes: &[Change]) -> Result<(), ApplyError> {
    for (i, c) in changes.iter().enumerate() {
        let Some(t) = table(&c.table) else { continue }; // tabel yang tidak disinkron (PinAttempts) diabaikan
        let bad = |what: &str| ApplyError::Bad(format!("perubahan tidak valid: #{i} {what} {}", c.table));
        if c.key.len() != t.pk.len() {
            return Err(bad("kunci"));
        }
        let mut key = Vec::new();
        for (j, k) in c.key.iter().enumerate() {
            match decode(k, t.is_int(t.pk[j])) {
                Ok(Val::Null) | Err(_) => return Err(bad("kunci")),
                Ok(v) => key.push(v),
            }
        }
        let wheres: Vec<String> = t.pk.iter().enumerate().map(|(j, p)| format!("{} = ${}", q(p), j + 1)).collect();
        match c.op.as_str() {
            "d" => {
                let params: Vec<Box<dyn ToSql + Sync + Send>> = key.iter().map(|v| v.param()).collect();
                let refs: Vec<&(dyn ToSql + Sync)> = params.iter().map(|b| b.as_ref() as &(dyn ToSql + Sync)).collect();
                tx.execute(&format!("DELETE FROM {} WHERE {}", q(t.name), wheres.join(" AND ")), &refs).await?;
            }
            "u" => {
                for (j, p) in t.pk.iter().enumerate() {
                    match c.row.get(*p).map(|v| decode(v, t.is_int(p))) {
                        Some(Ok(v)) if v == key[j] => {}
                        _ => return Err(bad("kunci baris")),
                    }
                }
                let mut cols = Vec::new();
                let mut params: Vec<Box<dyn ToSql + Sync + Send>> = Vec::new();
                for col in t.cols {
                    let Some(raw) = c.row.get(*col) else { continue };
                    let v = decode(raw, t.is_int(col)).map_err(|_| ApplyError::Bad(format!("perubahan tidak valid: #{i} kolom {}.{col}", c.table)))?;
                    cols.push(q(col));
                    params.push(v.param_for(t.is_int(col)));
                }
                cols.push("\"_device\"".into());
                params.push(Box::new(Some(device.to_string())));
                cols.push("\"_syncedAt\"".into());
                params.push(Box::new(Some(now)));
                let ph: Vec<String> = (1..=cols.len()).map(|n| format!("${n}")).collect();
                let pk: Vec<String> = t.pk.iter().map(|c| q(c)).collect();
                let set: Vec<String> = cols.iter().filter(|c| !pk.contains(c)).map(|c| format!("{c} = EXCLUDED.{c}")).collect();
                let sql = format!(
                    "INSERT INTO {} ({}) VALUES ({}) ON CONFLICT ({}) DO UPDATE SET {}",
                    q(t.name),
                    cols.join(", "),
                    ph.join(", "),
                    pk.join(", "),
                    set.join(", ")
                );
                let refs: Vec<&(dyn ToSql + Sync)> = params.iter().map(|b| b.as_ref() as &(dyn ToSql + Sync)).collect();
                tx.execute(&sql, &refs).await?;
            }
            other => return Err(ApplyError::Bad(format!("perubahan tidak valid: #{i} op {other:?}"))),
        }
    }
    Ok(())
}
