//! Query halaman admin. Rumus sama dengan aplikasi Android:
//! stok = jumlah mutasi; ditahan = suku cadang tiket yang belum diambil; laba = total − Σ round(jumlah/100 × modal).
#![allow(dead_code)] // sebagian fungsi hanya dipakai uji atau CLI

use crate::fmt::{self, DAY_MS};
use serde::Serialize;
use tokio_postgres::{Error, GenericClient, Row};

/// Modal per baris, dibulatkan HALF_UP (sama dengan lineTotal di aplikasi).
const LINE_COST: &str = r#"(("l"."quantity" * "l"."averageCost" + 50) / 100)"#;

/// Modal barang retur yang kembali ke stok (barang rusak tetap menjadi biaya).
const RETURN_COST: &str = r#"(CASE WHEN r.resellable = 1 THEN (r.quantity * l."averageCost" + 50) / 100 ELSE 0 END)"#;

#[derive(Serialize, Default, Clone)]
pub struct Totals {
    pub sales: i64,
    pub count: i64,
    pub discount: i64,
    pub cost: i64,
    pub service: i64,
    pub profit: i64,
    /// Nilai barang yang diretur pada rentang ini; sudah dikurangkan dari `sales` (dan modalnya dari `cost` bila layak jual).
    pub returned: i64,
}

pub async fn totals(db: &impl GenericClient, from: i64, to: i64) -> Result<Totals, Error> {
    let sql = format!(
        r#"SELECT
          (SELECT COALESCE(SUM(total),0)::bigint FROM "Sale" WHERE "voidedAt" IS NULL AND "createdAt" >= $1 AND "createdAt" < $2),
          (SELECT COUNT(*) FROM "Sale" WHERE "voidedAt" IS NULL AND "createdAt" >= $1 AND "createdAt" < $2),
          (SELECT COALESCE(SUM(discount),0)::bigint FROM "Sale" WHERE "voidedAt" IS NULL AND "createdAt" >= $1 AND "createdAt" < $2),
          (SELECT COALESCE(SUM({LINE_COST}),0)::bigint FROM "SaleLine" l JOIN "Sale" s ON s.id = l."saleId"
             WHERE s."voidedAt" IS NULL AND s."createdAt" >= $1 AND s."createdAt" < $2),
          (SELECT COALESCE(SUM(price),0)::bigint FROM "Ticket" WHERE stage = 'COLLECTED' AND cancelled = 0
             AND "pickedAt" >= $1 AND "pickedAt" < $2)
          + (SELECT COALESCE(SUM(amount),0)::bigint FROM "CashEntry" WHERE kind = 'RETUR_SERVIS' AND "createdAt" >= $1 AND "createdAt" < $2),
          (SELECT COALESCE(SUM(r.amount),0)::bigint FROM "SaleReturn" r WHERE r."createdAt" >= $1 AND r."createdAt" < $2),
          (SELECT COALESCE(SUM({RETURN_COST}),0)::bigint FROM "SaleReturn" r JOIN "SaleLine" l ON l.id = r."saleLineId"
             WHERE r."createdAt" >= $1 AND r."createdAt" < $2)"#
    );
    let r = db.query_one(&sql, &[&from, &to]).await?;
    let mut t = Totals { sales: r.get(0), count: r.get(1), discount: r.get(2), cost: r.get(3), service: r.get(4), profit: 0, returned: r.get(5) };
    t.sales -= t.returned;
    t.cost -= r.get::<_, i64>(6);
    t.profit = t.sales - t.cost;
    Ok(t)
}

#[derive(Serialize)]
pub struct DayRow {
    pub day: String,
    #[serde(flatten)]
    pub t: Totals,
}

/// Ringkasan per hari WIB dalam rentang [from_day, to_day), hari kosong tetap muncul. Satu query.
pub async fn daily(db: &impl GenericClient, from_day: i64, to_day: i64) -> Result<Vec<DayRow>, Error> {
    let (from, to) = (fmt::day_start_ms(from_day), fmt::day_start_ms(to_day));
    let off = 7 * 3_600_000i64;
    let sql = format!(
        r#"WITH s AS (
             SELECT floor((s."createdAt" + $3) / {DAY_MS}.0)::bigint AS d, s.total, s.discount,
               (SELECT COALESCE(SUM({LINE_COST}),0) FROM "SaleLine" l WHERE l."saleId" = s.id) AS cost
             FROM "Sale" s WHERE s."voidedAt" IS NULL AND s."createdAt" >= $1 AND s."createdAt" < $2),
           v AS (SELECT floor(("pickedAt" + $3) / {DAY_MS}.0)::bigint AS d, price FROM "Ticket"
             WHERE stage = 'COLLECTED' AND cancelled = 0 AND "pickedAt" >= $1 AND "pickedAt" < $2
             UNION ALL SELECT floor(("createdAt" + $3) / {DAY_MS}.0)::bigint, amount FROM "CashEntry"
             WHERE kind = 'RETUR_SERVIS' AND "createdAt" >= $1 AND "createdAt" < $2),
           b AS (SELECT floor((r."createdAt" + $3) / {DAY_MS}.0)::bigint AS d, r.amount, {RETURN_COST} AS cost
             FROM "SaleReturn" r LEFT JOIN "SaleLine" l ON l.id = r."saleLineId" WHERE r."createdAt" >= $1 AND r."createdAt" < $2)
           SELECT d, SUM(total)::bigint, COUNT(*), SUM(discount)::bigint, SUM(cost)::bigint, 0::bigint, 0::bigint FROM s GROUP BY d
           UNION ALL SELECT d, 0, 0, 0, 0, COALESCE(SUM(price),0)::bigint, 0 FROM v GROUP BY d
           UNION ALL SELECT d, -SUM(amount)::bigint, 0, 0, -SUM(COALESCE(cost,0))::bigint, 0, SUM(amount)::bigint FROM b GROUP BY d"#
    );
    let rows = db.query(&sql, &[&from, &to, &off]).await?;
    let mut out: Vec<DayRow> = (from_day..to_day).map(|d| DayRow { day: fmt::iso_day(d), t: Totals::default() }).collect();
    for r in rows {
        let d: i64 = r.get(0);
        if let Some(row) = out.get_mut((d - from_day) as usize) {
            row.t.sales += r.get::<_, i64>(1);
            row.t.count += r.get::<_, i64>(2);
            row.t.discount += r.get::<_, i64>(3);
            row.t.cost += r.get::<_, i64>(4);
            row.t.service += r.get::<_, i64>(5);
            row.t.returned += r.get::<_, i64>(6);
        }
    }
    for r in &mut out {
        r.t.profit = r.t.sales - r.t.cost;
    }
    Ok(out)
}

#[derive(Serialize)]
pub struct StockRow {
    pub id: String,
    pub name: String,
    pub category: String,
    pub unit: String,
    pub barcode: String,
    pub price: i64,
    pub average_cost: i64,
    pub minimum: i64,
    pub stock: i64,
    pub reserved: i64,
    pub decimal: bool,
    pub available: i64,
    pub low: bool,
    /// Terjual dan terpakai servis 30 hari terakhir (dikurangi retur dan nota batal), pemasok terakhir, dan saran jumlah beli.
    pub sold30: i64,
    pub supplier: String,
    pub buy: i64,
}

/// Saran beli, satuan utuh. Dibeli bila stok habis atau menipis, atau tinggal cukup untuk 7 hari menurut kecepatan jual;
/// jumlahnya sampai cukup 14 hari, paling sedikit dua kali stok minimum. [days] = umur data barang, 7 sampai 30 hari.
fn suggest_buy(available: i64, minimum: i64, sold: i64, days: i64) -> i64 {
    let (have, sold, days) = (available.max(0), sold.max(0), days.clamp(7, 30));
    let low = available <= 0 || (minimum > 0 && available <= minimum);
    if !low && have * days > sold * 7 {
        return 0;
    }
    let target = ((sold * 14 + days - 1) / days).max(minimum * 2);
    let units = ((target - have).max(0) + 99) / 100 * 100;
    if low { units.max(100) } else { units }
}

const INVENTORY: &str = r#"SELECT p.id, p.name, p.category, p.unit, COALESCE(p.barcode,''), p.price, p."averageCost", p.minimum,
    COALESCE((SELECT SUM(m."quantityDelta") FROM "StockMovement" m WHERE m."productId" = p.id), 0)::bigint,
    COALESCE((SELECT SUM(COALESCE(r.consumed, r.quantity)) FROM "RepairPart" r JOIN "Ticket" t ON t.id = r."ticketId"
        WHERE r."productId" = p.id AND t.stage <> 'COLLECTED'), 0)::bigint,
    CASE p.unit WHEN 'PCS' THEN false WHEN 'METER' THEN true
        ELSE COALESCE((SELECT u."allowsDecimal" <> 0 FROM "UnitDef" u WHERE u.code = p.unit), false) END,
    COALESCE((SELECT -SUM(m."quantityDelta") FROM "StockMovement" m WHERE m."productId" = p.id AND (m.kind ILIKE '%JUAL%' OR m.kind IN ('SERVIS','RETUR'))
        AND m."createdAt" >= (extract(epoch FROM now()) * 1000)::bigint - 30 * 86400000::bigint), 0)::bigint,
    COALESCE(((extract(epoch FROM now()) * 1000)::bigint - (SELECT MIN(m."createdAt") FROM "StockMovement" m WHERE m."productId" = p.id)) / 86400000, 0)::bigint,
    COALESCE((SELECT r.supplier FROM "StockReceipt" r WHERE r."productId" = p.id AND r."reversalReason" IS NULL AND COALESCE(r.supplier,'') <> ''
        ORDER BY r."createdAt" DESC LIMIT 1), '')
    FROM "Product" p"#;

fn stock_row(r: &Row) -> StockRow {
    let (stock, reserved, minimum): (i64, i64, i64) = (r.get(8), r.get(9), r.get::<_, Option<i64>>(7).unwrap_or(0));
    let available = stock - reserved;
    StockRow {
        id: r.get(0),
        name: r.get(1),
        category: r.get::<_, Option<String>>(2).unwrap_or_default(),
        unit: r.get::<_, Option<String>>(3).unwrap_or_default(),
        barcode: r.get(4),
        price: r.get::<_, Option<i64>>(5).unwrap_or(0),
        average_cost: r.get::<_, Option<i64>>(6).unwrap_or(0),
        minimum,
        stock,
        reserved,
        decimal: r.get(10),
        available,
        low: available <= 0 || (minimum > 0 && available <= minimum),
        sold30: r.get::<_, i64>(11).max(0),
        supplier: r.get(13),
        buy: suggest_buy(available, minimum, r.get(11), r.get(12)),
    }
}

pub async fn inventory(db: &impl GenericClient, q: &str, category: &str, low_only: bool) -> Result<Vec<StockRow>, Error> {
    let sql = format!(
        r#"{INVENTORY} WHERE ($1 = '' OR p.name ILIKE '%' || $1 || '%' OR p.barcode = $1) AND ($2 = '' OR p.category = $2)
           ORDER BY lower(p.name), p.id"#
    );
    Ok(db.query(&sql, &[&q, &category]).await?.iter().map(stock_row).filter(|s| !low_only || s.low).collect())
}

pub async fn product(db: &impl GenericClient, id: &str) -> Result<Option<StockRow>, Error> {
    Ok(db.query_opt(&format!("{INVENTORY} WHERE p.id = $1"), &[&id]).await?.as_ref().map(stock_row))
}

#[derive(Serialize)]
pub struct Movement {
    pub created_at: i64,
    pub delta: i64,
    pub kind: String,
    pub reference: String,
    pub operator: String,
}

pub async fn movements(db: &impl GenericClient, product: &str, limit: i64) -> Result<Vec<Movement>, Error> {
    let rows = db
        .query(
            r#"SELECT m."createdAt", m."quantityDelta", m.kind, m."referenceId", COALESCE(o.name, m."operatorId")
               FROM "StockMovement" m LEFT JOIN "Operator" o ON o.id = m."operatorId"
               WHERE m."productId" = $1 ORDER BY m."createdAt" DESC, m.id DESC LIMIT $2"#,
            &[&product, &limit],
        )
        .await?;
    Ok(rows
        .iter()
        .map(|r| Movement {
            created_at: r.get::<_, Option<i64>>(0).unwrap_or(0),
            delta: r.get::<_, Option<i64>>(1).unwrap_or(0),
            kind: r.get::<_, Option<String>>(2).unwrap_or_default(),
            reference: r.get::<_, Option<String>>(3).unwrap_or_default(),
            operator: r.get::<_, Option<String>>(4).unwrap_or_default(),
        })
        .collect())
}

#[derive(Serialize)]
pub struct Receipt {
    pub created_at: i64,
    pub quantity: i64,
    pub amount_paid: i64,
    pub supplier: String,
    pub operator: String,
    pub reversal: String,
}

pub async fn receipts(db: &impl GenericClient, product: &str, limit: i64) -> Result<Vec<Receipt>, Error> {
    let rows = db
        .query(
            r#"SELECT r."createdAt", r.quantity, r."amountPaid", COALESCE(r.supplier,''), COALESCE(o.name, r."operatorId"),
               COALESCE(r."reversalReason",'') FROM "StockReceipt" r LEFT JOIN "Operator" o ON o.id = r."operatorId"
               WHERE r."productId" = $1 ORDER BY r."createdAt" DESC LIMIT $2"#,
            &[&product, &limit],
        )
        .await?;
    Ok(rows
        .iter()
        .map(|r| Receipt {
            created_at: r.get::<_, Option<i64>>(0).unwrap_or(0),
            quantity: r.get::<_, Option<i64>>(1).unwrap_or(0),
            amount_paid: r.get::<_, Option<i64>>(2).unwrap_or(0),
            supplier: r.get(3),
            operator: r.get::<_, Option<String>>(4).unwrap_or_default(),
            reversal: r.get(5),
        })
        .collect())
}

#[derive(Serialize)]
pub struct SaleRow {
    pub id: String,
    pub operator: String,
    pub payment_method: String,
    pub discount_reason: String,
    pub void_reason: String,
    pub voided_by: String,
    pub created_at: i64,
    pub subtotal: i64,
    pub discount: i64,
    pub total: i64,
    pub cash: i64,
    pub cost: i64,
    pub voided_at: Option<i64>,
    pub items: i64,
    pub profit: i64,
    pub change: i64,
    /// Nomor nota resmi dari server (PJ-YYMM-NNNN), dan nomor sementara bila struk sempat tercetak dengan nomor itu.
    pub number: String,
    pub temp_number: String,
}

fn sale_sql() -> String {
    format!(
        r#"SELECT s.id, COALESCE(s."operatorName",''), COALESCE(s."paymentMethod",''), COALESCE(s."discountReason",''),
           COALESCE(s."voidReason",''), COALESCE(s."voidedBy",''), COALESCE(s."createdAt",0), COALESCE(s.subtotal,0),
           COALESCE(s.discount,0), COALESCE(s.total,0), COALESCE(s."cashReceived",0),
           COALESCE((SELECT SUM({LINE_COST}) FROM "SaleLine" l WHERE l."saleId" = s.id), 0)::bigint, s."voidedAt",
           (SELECT COUNT(*) FROM "SaleLine" l WHERE l."saleId" = s.id), COALESCE(s.number,''),
           CASE WHEN s."tempPrinted" = 1 THEN COALESCE(s."tempNumber",'') ELSE '' END FROM "Sale" s"#
    )
}

fn sale_row(r: &Row) -> SaleRow {
    let (total, cash, cost): (i64, i64, i64) = (r.get(9), r.get(10), r.get(11));
    SaleRow {
        id: r.get(0),
        operator: r.get(1),
        payment_method: r.get(2),
        discount_reason: r.get(3),
        void_reason: r.get(4),
        voided_by: r.get(5),
        created_at: r.get(6),
        subtotal: r.get(7),
        discount: r.get(8),
        total,
        cash,
        cost,
        voided_at: r.get(12),
        items: r.get(13),
        profit: total - cost,
        change: cash - total,
        number: r.get(14),
        temp_number: r.get(15),
    }
}

pub async fn sales(db: &impl GenericClient, from: i64, to: i64, operator: &str, limit: i64) -> Result<Vec<SaleRow>, Error> {
    let sql = format!(
        r#"{} WHERE s."createdAt" >= $1 AND s."createdAt" < $2 AND ($3 = '' OR s."operatorName" = $3)
           ORDER BY s."createdAt" DESC, s.id DESC LIMIT $4"#,
        sale_sql()
    );
    Ok(db.query(&sql, &[&from, &to, &operator, &limit]).await?.iter().map(sale_row).collect())
}

/// Pola ILIKE "memuat [q]" dengan % dan _ dianggap huruf biasa.
fn like(q: &str) -> String {
    format!("%{}%", q.replace('\\', "\\\\").replace('%', "\\%").replace('_', "\\_"))
}

/// Nota yang nomor resmi atau nomor sementaranya memuat [q], dari semua tanggal. Yang persis sama di urutan pertama.
pub async fn sales_by_number(db: &impl GenericClient, q: &str, limit: i64) -> Result<Vec<SaleRow>, Error> {
    let sql = format!(
        r#"{} WHERE s.number ILIKE $1 OR s."tempNumber" ILIKE $1
           ORDER BY (lower(s.number) = lower($2) OR lower(COALESCE(s."tempNumber",'')) = lower($2)) DESC, s."createdAt" DESC, s.id LIMIT $3"#,
        sale_sql()
    );
    Ok(db.query(&sql, &[&like(q), &q, &limit]).await?.iter().map(sale_row).collect())
}

/// Tiket servis menurut nomor, termasuk yang sudah diambil. Lihat [sales_by_number].
pub async fn tickets_by_number(db: &impl GenericClient, q: &str, limit: i64) -> Result<Vec<TicketRow>, Error> {
    let sql = format!(
        r#"{TICKET} WHERE number ILIKE $1 OR "tempNumber" ILIKE $1 OR id ILIKE $1
           ORDER BY (lower(COALESCE(number, id)) = lower($2) OR lower(COALESCE("tempNumber",'')) = lower($2)) DESC, "createdAt" DESC, id LIMIT $3"#
    );
    Ok(db.query(&sql, &[&like(q), &q, &limit]).await?.iter().map(ticket_row).collect())
}

pub async fn sale(db: &impl GenericClient, id: &str) -> Result<Option<SaleRow>, Error> {
    Ok(db.query_opt(&format!("{} WHERE s.id = $1", sale_sql()), &[&id]).await?.as_ref().map(sale_row))
}

/// Retur untuk sekumpulan nota, dikelompokkan per id penjualan.
pub async fn returns_for(db: &impl GenericClient, ids: &[String]) -> Result<std::collections::HashMap<String, Vec<serde_json::Value>>, Error> {
    let mut out: std::collections::HashMap<String, Vec<serde_json::Value>> = std::collections::HashMap::new();
    for r in db
        .query(
            r#"SELECT r."saleId", COALESCE(r."createdAt",0), COALESCE(r."productName",''), COALESCE(r.quantity,0), COALESCE(l.unit,''), COALESCE(r.amount,0),
                      COALESCE(r.resellable,0) = 1, COALESCE(r.reason,''), COALESCE(r."operatorName",'')
               FROM "SaleReturn" r LEFT JOIN "SaleLine" l ON l.id = r."saleLineId" WHERE r."saleId" = ANY($1) ORDER BY r."createdAt", r.id"#,
            &[&ids],
        )
        .await?
    {
        out.entry(r.get(0)).or_default().push(serde_json::json!({
            "at": r.get::<_, i64>(1), "name": r.get::<_, String>(2), "quantity": r.get::<_, i64>(3), "unit": r.get::<_, String>(4),
            "amount": r.get::<_, i64>(5), "resellable": r.get::<_, bool>(6), "reason": r.get::<_, String>(7), "operator": r.get::<_, String>(8)}));
    }
    Ok(out)
}

#[derive(Serialize)]
pub struct LineRow {
    pub product_id: String,
    pub name: String,
    pub unit: String,
    pub quantity: i64,
    pub price: i64,
    pub average_cost: i64,
    pub total: i64,
    pub cost: i64,
}

pub async fn sale_lines(db: &impl GenericClient, sale: &str) -> Result<Vec<LineRow>, Error> {
    let sql = format!(
        r#"SELECT l."productId", l."productName", COALESCE(l.unit,''), COALESCE(l.quantity,0), COALESCE(l.price,0),
           COALESCE(l."averageCost",0), COALESCE(l.total,0), COALESCE({LINE_COST},0)
           FROM "SaleLine" l WHERE l."saleId" = $1 ORDER BY lower(l."productName")"#
    );
    Ok(db
        .query(&sql, &[&sale])
        .await?
        .iter()
        .map(|r| LineRow {
            product_id: r.get::<_, Option<String>>(0).unwrap_or_default(),
            name: r.get::<_, Option<String>>(1).unwrap_or_default(),
            unit: r.get(2),
            quantity: r.get(3),
            price: r.get(4),
            average_cost: r.get(5),
            total: r.get(6),
            cost: r.get(7),
        })
        .collect())
}

pub async fn operators(db: &impl GenericClient) -> Result<Vec<String>, Error> {
    Ok(db
        .query(r#"SELECT DISTINCT "operatorName" FROM "Sale" WHERE "operatorName" IS NOT NULL ORDER BY 1"#, &[])
        .await?
        .iter()
        .map(|r| r.get(0))
        .collect())
}

pub async fn categories(db: &impl GenericClient) -> Result<Vec<String>, Error> {
    Ok(db.query(r#"SELECT name FROM "Category" ORDER BY lower(name)"#, &[]).await?.iter().map(|r| r.get(0)).collect())
}

#[derive(Serialize)]
pub struct TicketRow {
    pub id: String,
    pub customer: String,
    pub phone: String,
    pub address: String,
    pub device: String,
    pub complaint: String,
    pub stage: String,
    pub technician: String,
    pub payment_method: String,
    pub created_at: i64,
    pub estimate: Option<i64>,
    pub approved: Option<i64>,
    pub price: Option<i64>,
    pub cash: Option<i64>,
    pub picked_at: Option<i64>,
    pub stage_changed_at: Option<i64>,
    pub cancelled: bool,
    pub number: String,
    pub temp_number: String,
    /// DP yang masih dipegang toko, uang servis yang sudah dikembalikan, dan nomor servis asal bila ini klaim garansi.
    pub dp: i64,
    pub refunded: i64,
    pub warranty_of: String,
}

const TICKET: &str = r#"SELECT id, COALESCE(customer,''), COALESCE(phone,''), COALESCE(address,''), COALESCE(device,''),
    COALESCE(complaint,''), COALESCE(stage,''), COALESCE(technician,''), COALESCE("paymentMethod",''), COALESCE("createdAt",0),
    estimate, approved, price, cash, "pickedAt", "stageChangedAt", COALESCE(cancelled,0) <> 0,
    COALESCE(number, id), CASE WHEN "tempPrinted" = 1 THEN COALESCE("tempNumber",'') ELSE '' END,
    COALESCE((SELECT SUM(e.amount) FROM "CashEntry" e WHERE e."referenceId" = "Ticket".id AND e.kind IN ('DP','DP_KEMBALI')),0)::bigint,
    COALESCE((SELECT -SUM(e.amount) FROM "CashEntry" e WHERE e."referenceId" = "Ticket".id AND e.kind = 'RETUR_SERVIS'),0)::bigint,
    COALESCE((SELECT COALESCE(w.number, w.id) FROM "Ticket" w WHERE w.id = "Ticket"."warrantyOf"),'') FROM "Ticket""#;

fn ticket_row(r: &Row) -> TicketRow {
    TicketRow {
        id: r.get(0),
        customer: r.get(1),
        phone: r.get(2),
        address: r.get(3),
        device: r.get(4),
        complaint: r.get(5),
        stage: r.get(6),
        technician: r.get(7),
        payment_method: r.get(8),
        created_at: r.get(9),
        estimate: r.get(10),
        approved: r.get(11),
        price: r.get(12),
        cash: r.get(13),
        picked_at: r.get(14),
        stage_changed_at: r.get(15),
        cancelled: r.get(16),
        number: r.get(17),
        temp_number: r.get(18),
        dp: r.get(19),
        refunded: r.get(20),
        warranty_of: r.get(21),
    }
}

pub async fn tickets(db: &impl GenericClient, stage: &str, q: &str, limit: i64) -> Result<Vec<TicketRow>, Error> {
    let sql = format!(
        r#"{TICKET} WHERE ($1 = '' OR stage = $1) AND ($2 = '' OR customer ILIKE '%' || $2 || '%' OR phone ILIKE '%' || $2 || '%'
           OR device ILIKE '%' || $2 || '%' OR number ILIKE '%' || $2 || '%' OR "tempNumber" ILIKE '%' || $2 || '%' OR id ILIKE '%' || $2 || '%')
           ORDER BY "createdAt" DESC LIMIT $3"#
    );
    Ok(db.query(&sql, &[&stage, &q, &limit]).await?.iter().map(ticket_row).collect())
}

pub async fn ticket(db: &impl GenericClient, id: &str) -> Result<Option<TicketRow>, Error> {
    Ok(db.query_opt(&format!("{TICKET} WHERE id = $1"), &[&id]).await?.as_ref().map(ticket_row))
}

#[derive(Serialize)]
pub struct PartRow {
    pub product_id: String,
    pub name: String,
    pub unit: String,
    pub quantity: i64,
    pub consumed: Option<i64>,
    pub unit_cost: Option<i64>,
}

pub async fn ticket_parts(db: &impl GenericClient, ticket: &str) -> Result<Vec<PartRow>, Error> {
    Ok(db
        .query(
            r#"SELECT r."productId", COALESCE(p.name, r."productId"), COALESCE(p.unit,''), COALESCE(r.quantity,0), r.consumed, r."unitCost"
               FROM "RepairPart" r LEFT JOIN "Product" p ON p.id = r."productId" WHERE r."ticketId" = $1 ORDER BY 2"#,
            &[&ticket],
        )
        .await?
        .iter()
        .map(|r| PartRow { product_id: r.get(0), name: r.get(1), unit: r.get(2), quantity: r.get(3), consumed: r.get(4), unit_cost: r.get(5) })
        .collect())
}

#[derive(Serialize)]
pub struct StageCount {
    pub key: &'static str,
    pub label: &'static str,
    pub n: i64,
}

pub async fn stage_counts(db: &impl GenericClient) -> Result<Vec<StageCount>, Error> {
    let rows = db.query(r#"SELECT stage, COUNT(*) FROM "Ticket" WHERE COALESCE(cancelled,0) = 0 GROUP BY stage"#, &[]).await?;
    Ok(fmt::STAGES
        .iter()
        .map(|(k, l)| StageCount {
            key: k,
            label: l,
            n: rows.iter().find(|r| r.get::<_, Option<String>>(0).as_deref() == Some(*k)).map(|r| r.get(1)).unwrap_or(0),
        })
        .collect())
}

#[derive(Serialize)]
pub struct AuditRow {
    pub created_at: i64,
    pub operator: String,
    pub description: String,
    pub reference: String,
}

pub async fn audits(db: &impl GenericClient, q: &str, offset: i64, limit: i64) -> Result<Vec<AuditRow>, Error> {
    Ok(db
        .query(
            r#"SELECT COALESCE("createdAt",0), COALESCE("operatorName",''), COALESCE(description,''), COALESCE("referenceId",'')
               FROM "AuditEvent" WHERE ($1 = '' OR description ILIKE '%' || $1 || '%' OR "operatorName" ILIKE '%' || $1 || '%')
               ORDER BY "createdAt" DESC, id DESC LIMIT $2 OFFSET $3"#,
            &[&q, &limit, &offset],
        )
        .await?
        .iter()
        .map(|r| AuditRow { created_at: r.get(0), operator: r.get(1), description: r.get(2), reference: r.get(3) })
        .collect())
}

#[derive(Serialize)]
pub struct DeviceRow {
    pub id: String,
    pub name: String,
    pub created_at: i64,
    pub last_sync_at: Option<i64>,
    pub last_seq: Option<i64>,
    pub revoked_at: Option<i64>,
}

pub async fn devices(db: &impl GenericClient) -> Result<Vec<DeviceRow>, Error> {
    Ok(db
        .query("SELECT id, name, created_at, last_sync_at, last_seq, revoked_at FROM devices ORDER BY revoked_at IS NOT NULL, created_at DESC", &[])
        .await?
        .iter()
        .map(|r| DeviceRow {
            id: r.get(0),
            name: r.get(1),
            created_at: r.get(2),
            last_sync_at: r.get(3),
            last_seq: r.get(4),
            revoked_at: r.get(5),
        })
        .collect())
}

pub async fn last_sync(db: &impl GenericClient) -> Option<i64> {
    db.query_one("SELECT MAX(last_sync_at) FROM devices WHERE revoked_at IS NULL", &[]).await.ok().and_then(|r| r.get(0))
}

pub async fn store_name(db: &impl GenericClient) -> String {
    db.query_opt(r#"SELECT "storeName" FROM "StoreProfile" WHERE id = 1"#, &[])
        .await
        .ok()
        .flatten()
        .and_then(|r| r.get::<_, Option<String>>(0))
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "AJT POS".into())
}

pub async fn users(db: &impl GenericClient) -> Result<Vec<String>, Error> {
    Ok(db.query("SELECT username FROM users ORDER BY lower(username)", &[]).await?.iter().map(|r| r.get(0)).collect())
}

// ---------- tambahan untuk API JSON web admin ----------

/// Baris nota untuk sekumpulan penjualan, dikelompokkan per id penjualan.
pub async fn lines_for(db: &impl GenericClient, ids: &[String]) -> Result<std::collections::HashMap<String, Vec<LineRow>>, Error> {
    let mut out: std::collections::HashMap<String, Vec<LineRow>> = std::collections::HashMap::new();
    if ids.is_empty() {
        return Ok(out);
    }
    let sql = format!(
        r#"SELECT l."saleId", l."productId", l."productName", COALESCE(l.unit,''), COALESCE(l.quantity,0), COALESCE(l.price,0),
           COALESCE(l."averageCost",0), COALESCE(l.total,0), COALESCE({LINE_COST},0)
           FROM "SaleLine" l WHERE l."saleId" = ANY($1) ORDER BY l.total DESC, lower(l."productName")"#
    );
    for r in db.query(&sql, &[&ids]).await? {
        out.entry(r.get(0)).or_default().push(LineRow {
            product_id: r.get::<_, Option<String>>(1).unwrap_or_default(),
            name: r.get::<_, Option<String>>(2).unwrap_or_default(),
            unit: r.get(3),
            quantity: r.get(4),
            price: r.get(5),
            average_cost: r.get(6),
            total: r.get(7),
            cost: r.get(8),
        });
    }
    Ok(out)
}

/// Tiket yang masih di toko (belum diambil, tidak dibatalkan), dengan nilai suku cadang yang ditahan.
pub async fn open_tickets(db: &impl GenericClient) -> Result<Vec<TicketRow>, Error> {
    let sql = format!(r#"{TICKET} WHERE stage <> 'COLLECTED' AND COALESCE(cancelled,0) = 0 ORDER BY COALESCE("stageChangedAt","createdAt")"#);
    Ok(db.query(&sql, &[]).await?.iter().map(ticket_row).collect())
}

pub async fn all_tickets(db: &impl GenericClient, limit: i64) -> Result<Vec<TicketRow>, Error> {
    let sql = format!(r#"{TICKET} WHERE COALESCE(cancelled,0) = 0 ORDER BY "createdAt" DESC LIMIT $1"#);
    Ok(db.query(&sql, &[&limit]).await?.iter().map(ticket_row).collect())
}

/// Barang servis yang menunggu diambil, termasuk servis yang batal, paling lama dulu.
pub async fn ready_tickets(db: &impl GenericClient) -> Result<Vec<TicketRow>, Error> {
    let sql = format!(r#"{TICKET} WHERE stage = 'READY' ORDER BY COALESCE("stageChangedAt","createdAt")"#);
    Ok(db.query(&sql, &[]).await?.iter().map(ticket_row).collect())
}

/// Nilai modal suku cadang yang ditahan tiket yang belum diambil.
pub async fn reserved_value(db: &impl GenericClient) -> Result<i64, Error> {
    let r = db
        .query_one(
            r#"SELECT COALESCE(SUM((COALESCE(r.consumed, r.quantity) * COALESCE(r."unitCost", p."averageCost", 0) + 50) / 100), 0)::bigint
               FROM "RepairPart" r JOIN "Ticket" t ON t.id = r."ticketId" LEFT JOIN "Product" p ON p.id = r."productId"
               WHERE t.stage <> 'COLLECTED' AND COALESCE(t.cancelled,0) = 0"#,
            &[],
        )
        .await?;
    Ok(r.get(0))
}

/// Servis yang diambil dalam rentang waktu: jumlah dan pendapatan.
pub async fn collected(db: &impl GenericClient, from: i64, to: i64) -> Result<(i64, i64), Error> {
    let r = db
        .query_one(
            r#"SELECT COUNT(*), COALESCE(SUM(price),0)::bigint FROM "Ticket"
               WHERE stage = 'COLLECTED' AND COALESCE(cancelled,0) = 0 AND "pickedAt" >= $1 AND "pickedAt" < $2"#,
            &[&from, &to],
        )
        .await?;
    Ok((r.get(0), r.get(1)))
}

/// Riwayat aktivitas untuk satu rujukan (tiket, penjualan, produk).
pub async fn audits_for(db: &impl GenericClient, reference: &str) -> Result<Vec<AuditRow>, Error> {
    Ok(db
        .query(
            r#"SELECT COALESCE("createdAt",0), COALESCE("operatorName",''), COALESCE(description,''), COALESCE("referenceId",'')
               FROM "AuditEvent" WHERE "referenceId" = $1 ORDER BY "createdAt" DESC LIMIT 50"#,
            &[&reference],
        )
        .await?
        .iter()
        .map(|r| AuditRow { created_at: r.get(0), operator: r.get(1), description: r.get(2), reference: r.get(3) })
        .collect())
}

#[derive(Serialize)]
pub struct Activity {
    pub who: String,
    pub text: String,
    pub at: i64,
}

/// Aktivitas terakhir dari HP kasir: penjualan atau kejadian log, mana yang lebih baru.
pub async fn last_activity(db: &impl GenericClient) -> Result<Option<Activity>, Error> {
    let rows = db
        .query(
            r#"(SELECT COALESCE("operatorName",''), COALESCE(description,''), COALESCE("createdAt",0), NULL::bigint FROM "AuditEvent"
                ORDER BY "createdAt" DESC NULLS LAST LIMIT 1)
               UNION ALL
               (SELECT COALESCE("operatorName",''), '', COALESCE("createdAt",0), COALESCE(total,0) FROM "Sale"
                ORDER BY "createdAt" DESC NULLS LAST LIMIT 1)"#,
            &[],
        )
        .await?;
    Ok(rows.iter().max_by_key(|r| r.get::<_, i64>(2)).map(|r| {
        let total: Option<i64> = r.get(3);
        let text = match total {
            Some(t) => format!("mencatat penjualan {}", fmt::rp(t)),
            None => {
                let d: String = r.get(1);
                let mut c = d.chars();
                c.next().map(|f| f.to_lowercase().collect::<String>() + c.as_str()).unwrap_or_default()
            }
        };
        Activity { who: r.get(0), text, at: r.get(2) }
    }))
}

#[derive(Serialize)]
pub struct Store {
    pub name: String,
    pub address: String,
    pub phone: String,
    pub footer: String,
    pub website: String,
    pub receipt_style: String,
    pub show_logo: bool,
    pub open_hours: String,
    pub service_warranty: String,
    pub return_days: i64,
}

/// Setelan toko bersama (diatur dari web admin, ditarik semua HP).
pub async fn store(db: &impl GenericClient) -> Result<Store, Error> {
    let r = db
        .query_opt(
            r#"SELECT COALESCE("storeName",''), COALESCE(address,''), COALESCE(phone,''), COALESCE(footer,''), COALESCE(website,''),
                      COALESCE("receiptStyle",'STANDARD'), COALESCE("showLogo",1) <> 0,
                      COALESCE("openHours",''), COALESCE("serviceWarranty",''), COALESCE("returnDays",7) FROM "StoreProfile" WHERE id = 1"#,
            &[],
        )
        .await?;
    Ok(match r {
        Some(r) => {
            let name: String = r.get(0);
            Store {
                name: if name.is_empty() { "AJT POS".into() } else { name },
                address: r.get(1),
                phone: r.get(2),
                footer: r.get(3),
                website: r.get(4),
                receipt_style: r.get(5),
                show_logo: r.get(6),
                open_hours: r.get(7),
                service_warranty: r.get(8),
                return_days: r.get(9),
            }
        }
        None => Store {
            name: "AJT POS".into(),
            address: String::new(),
            phone: String::new(),
            footer: String::new(),
            website: String::new(),
            receipt_style: "STANDARD".into(),
            show_logo: true,
            open_hours: String::new(),
            service_warranty: String::new(),
            return_days: crate::kas::RETURN_DAYS,
        },
    })
}

#[derive(Serialize)]
pub struct NamedSum {
    pub name: String,
    pub total: i64,
    pub cost: i64,
    pub count: i64,
}

/// Penjualan per kategori produk (jumlah baris nota, sebelum diskon nota).
pub async fn by_category(db: &impl GenericClient, from: i64, to: i64) -> Result<Vec<NamedSum>, Error> {
    let sql = format!(
        r#"SELECT COALESCE(NULLIF(p.category,''), 'Tanpa kategori'), COALESCE(SUM(l.total),0)::bigint, COALESCE(SUM({LINE_COST}),0)::bigint,
           COUNT(DISTINCT s.id) FROM "SaleLine" l JOIN "Sale" s ON s.id = l."saleId" LEFT JOIN "Product" p ON p.id = l."productId"
           WHERE s."voidedAt" IS NULL AND s."createdAt" >= $1 AND s."createdAt" < $2 GROUP BY 1 ORDER BY 2 DESC"#
    );
    Ok(db
        .query(&sql, &[&from, &to])
        .await?
        .iter()
        .map(|r| NamedSum { name: r.get(0), total: r.get(1), cost: r.get(2), count: r.get(3) })
        .collect())
}

/// Penjualan per cara bayar.
pub async fn by_payment(db: &impl GenericClient, from: i64, to: i64) -> Result<Vec<NamedSum>, Error> {
    Ok(db
        .query(
            r#"SELECT COALESCE(NULLIF("paymentMethod",''), 'Tunai'), COALESCE(SUM(total),0)::bigint, 0::bigint, COUNT(*) FROM "Sale"
               WHERE "voidedAt" IS NULL AND "createdAt" >= $1 AND "createdAt" < $2 GROUP BY 1 ORDER BY 2 DESC"#,
            &[&from, &to],
        )
        .await?
        .iter()
        .map(|r| NamedSum { name: r.get(0), total: r.get(1), cost: r.get(2), count: r.get(3) })
        .collect())
}

/// Penjualan yang dibatalkan (menurut waktu penjualan): jumlah dan nilai.
pub async fn voided(db: &impl GenericClient, from: i64, to: i64) -> Result<(i64, i64), Error> {
    let r = db
        .query_one(
            r#"SELECT COUNT(*), COALESCE(SUM(total),0)::bigint FROM "Sale" WHERE "voidedAt" IS NOT NULL AND "createdAt" >= $1 AND "createdAt" < $2"#,
            &[&from, &to],
        )
        .await?;
    Ok((r.get(0), r.get(1)))
}

#[derive(Serialize)]
pub struct UserRow {
    pub name: String,
    pub created_at: i64,
    pub sessions: i64,
}

pub async fn user_rows(db: &impl GenericClient) -> Result<Vec<UserRow>, Error> {
    Ok(db
        .query(
            "SELECT u.username, u.created_at, (SELECT COUNT(*) FROM sessions s WHERE s.username = u.username AND s.expires_at > $1)
             FROM users u ORDER BY lower(u.username)",
            &[&crate::auth::now_ms()],
        )
        .await?
        .iter()
        .map(|r| UserRow { name: r.get(0), created_at: r.get(1), sessions: r.get(2) })
        .collect())
}

#[cfg(test)]
mod tests {
    use super::suggest_buy;

    #[test]
    fn saran_beli_mengikuti_kecepatan_jual() {
        assert_eq!(suggest_buy(10_000, 0, 0, 30), 0, "tidak laku dan masih ada");
        assert_eq!(suggest_buy(3_000, 0, 7_000, 1), 11_000, "barang baru dihitung paling sedikit 7 hari");
        assert_eq!(suggest_buy(3_000, 0, 3_000, 30), 0, "cukup untuk 30 hari");
        assert_eq!(suggest_buy(600, 0, 3_000, 30), 800, "sisa 6 hari, isi sampai 14 hari");
        assert_eq!(suggest_buy(200, 500, 0, 30), 800, "menipis tanpa penjualan: dua kali minimum");
        assert_eq!(suggest_buy(0, 0, 0, 30), 100, "habis tanpa minimum: satu");
        assert_eq!(suggest_buy(-300, 100, 50, 30), 200, "stok minus dihitung nol");
    }
}
