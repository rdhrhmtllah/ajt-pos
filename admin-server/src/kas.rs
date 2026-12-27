//! Kas toko: satu laci untuk seluruh toko. Uang masuk/keluar berasal dari penjualan, pengambilan servis, dan `CashEntry`
//! (DP, retur, uang keluar, setoran). `CashCount` adalah hitungan uang fisik; saldo sistem berjalan dari hitungan terakhir.
//! Hari tertutup sendiri saat lewat tengah malam WIB; yang uangnya belum dihitung berstatus "belum".

use crate::fmt;
use crate::pusat::{Event, Fail};
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, BTreeSet};
use tokio_postgres::{Error, GenericClient};

pub const RETURN_DAYS: i64 = 7;

/// Izin untuk menambah catatan kas menurut jenisnya. None = jenis tidak dikenal.
pub fn permission(kind: &str) -> Option<&'static str> {
    Some(match kind {
        "MASUK" | "KELUAR" | "SETOR" => "kas",
        "DP" => "servis_terima",
        "DP_KEMBALI" => "servis_ambil",
        "RETUR" | "RETUR_SERVIS" => "retur",
        _ => return None,
    })
}

fn text<'a>(m: &'a Map<String, Value>, k: &str) -> &'a str {
    m.get(k).and_then(|v| v.as_str()).unwrap_or("")
}

fn int(m: &Map<String, Value>, k: &str) -> i64 {
    m.get(k).and_then(|v| v.as_i64()).unwrap_or(0)
}

fn reject<T>(s: impl Into<String>) -> Result<T, Fail> {
    Err(Fail::Reject(s.into()))
}

/// Bagian uang nota untuk [qty] dari satu baris, setelah diskon nota, dibulatkan ke bawah.
fn share(line_total: i64, line_qty: i64, qty: i64, subtotal: i64, total: i64) -> i64 {
    if line_qty <= 0 || subtotal <= 0 {
        return 0;
    }
    ((line_total as i128 * qty as i128 * total as i128) / (line_qty as i128 * subtotal as i128)) as i64
}

/// Aturan uang setelah semua baris peristiwa tersimpan: jumlah, batas, dan pasangannya harus cocok.
pub async fn check(tx: &tokio_postgres::Transaction<'_>, ev: &Event) -> Result<(), Fail> {
    let mut sales = BTreeSet::new();
    let mut tickets = BTreeSet::new();
    for c in ev.changes.iter() {
        let method = if c.t == "CashEntry" { "method" } else { "paymentMethod" };
        if c.op != "d" && !matches!(text(&c.set, method).to_lowercase().as_str(), "" | "tunai" | "qris" | "transfer") {
            return reject("Cara bayar tidak dikenal.");
        }
        match (c.t.as_str(), c.op.as_str()) {
            ("CashEntry", "i") => {
                let (kind, amount, reference) = (text(&c.set, "kind"), int(&c.set, "amount"), text(&c.set, "referenceId"));
                let incoming = matches!(kind, "MASUK" | "DP");
                if amount == 0 || (amount > 0) != incoming {
                    return reject("Jumlah uang tidak sesuai jenis catatannya.");
                }
                if matches!(kind, "MASUK" | "KELUAR" | "RETUR_SERVIS") && text(&c.set, "note").trim().is_empty() {
                    return reject("Isi keterangan uang masuk atau keluar.");
                }
                match kind {
                    "RETUR" => { sales.insert(reference.to_string()); }
                    "DP" | "DP_KEMBALI" | "RETUR_SERVIS" => { tickets.insert(reference.to_string()); }
                    _ => {}
                }
            }
            ("SaleReturn", "i") => {
                if text(&c.set, "reason").trim().is_empty() {
                    return reject("Isi alasan retur.");
                }
                if int(&c.set, "quantity") <= 0 || int(&c.set, "amount") < 0 {
                    return reject("Jumlah retur tidak valid.");
                }
                sales.insert(text(&c.set, "saleId").to_string());
            }
            ("CashCount", "i") if int(&c.set, "counted") < 0 => return reject("Jumlah uang di laci tidak valid."),
            ("Sale", "u") if c.set.contains_key("voidedAt") => {
                let id = c.k.first().and_then(|v| v.as_str()).unwrap_or("");
                if tx.query_opt(r#"SELECT 1 FROM "SaleReturn" WHERE "saleId" = $1 LIMIT 1"#, &[&id]).await?.is_some() {
                    return reject("Nota yang sudah ada returnya tidak bisa dibatalkan.");
                }
            }
            _ => {}
        }
    }
    for id in &sales {
        check_return(tx, ev, id).await?;
    }
    for id in &tickets {
        check_ticket(tx, ev, id).await?;
    }
    Ok(())
}

async fn check_return(tx: &tokio_postgres::Transaction<'_>, ev: &Event, sale: &str) -> Result<(), Fail> {
    let Some(s) = tx
        .query_opt(r#"SELECT "voidedAt", COALESCE("createdAt",0), COALESCE(subtotal,0), COALESCE(total,0) FROM "Sale" WHERE id = $1 FOR UPDATE"#, &[&sale])
        .await?
    else {
        return reject("Nota untuk retur tidak ditemukan.");
    };
    if s.get::<_, Option<i64>>(0).is_some() {
        return reject("Nota ini sudah dibatalkan, tidak bisa diretur.");
    }
    let days: i64 = tx.query_opt(r#"SELECT "returnDays" FROM "StoreProfile" WHERE id = 1"#, &[]).await?.and_then(|r| r.get(0)).unwrap_or(RETURN_DAYS);
    if fmt::wib_day(ev.created_at) - fmt::wib_day(s.get(1)) > days {
        return reject(format!("Batas retur {days} hari sudah lewat untuk nota ini."));
    }
    let (subtotal, total): (i64, i64) = (s.get(2), s.get(3));
    let rows = tx
        .query(
            r#"SELECT r."saleLineId", l.quantity, l.total, SUM(r.quantity)::bigint, SUM(r.amount)::bigint, bool_and(r."productId" = l."productId")
               FROM "SaleReturn" r LEFT JOIN "SaleLine" l ON l.id = r."saleLineId" AND l."saleId" = r."saleId"
               WHERE r."saleId" = $1 GROUP BY 1, 2, 3"#,
            &[&sale],
        )
        .await?;
    let mut refund = 0i64;
    for r in &rows {
        let (Some(qty), Some(line_total), Some(true)) = (r.get::<_, Option<i64>>(1), r.get::<_, Option<i64>>(2), r.get::<_, Option<bool>>(5)) else {
            return reject("Barang yang diretur tidak ada di nota ini.");
        };
        let (returned, amount): (i64, i64) = (r.get(3), r.get(4));
        if returned > qty {
            return reject("Jumlah retur melebihi yang dibeli. Mungkin sudah diretur di HP lain.");
        }
        if amount > share(line_total, qty, returned, subtotal, total) {
            return reject("Uang retur melebihi yang dibayar pelanggan.");
        }
        refund += amount;
    }
    let paid: i64 = tx
        .query_one(r#"SELECT COALESCE(-SUM(amount),0)::bigint FROM "CashEntry" WHERE kind = 'RETUR' AND "referenceId" = $1"#, &[&sale])
        .await?
        .get(0);
    if paid != refund {
        return reject("Uang yang dikembalikan tidak sama dengan nilai retur.");
    }
    // Barang layak jual harus tepat kembali ke stok, yang rusak tidak.
    let mismatch = tx
        .query_opt(
            r#"SELECT 1 FROM (SELECT "productId" AS p, SUM(quantity) FILTER (WHERE resellable = 1) AS q FROM "SaleReturn" WHERE "saleId" = $1 GROUP BY 1) a
               FULL JOIN (SELECT "productId" AS p, SUM("quantityDelta") AS q FROM "StockMovement" WHERE kind = 'RETUR' AND "referenceId" = $1 GROUP BY 1) b
               ON a.p = b.p WHERE COALESCE(a.q,0) <> COALESCE(b.q,0) LIMIT 1"#,
            &[&sale],
        )
        .await?;
    if mismatch.is_some() {
        return reject("Stok retur tidak sesuai dengan barang yang dikembalikan.");
    }
    Ok(())
}

async fn check_ticket(tx: &tokio_postgres::Transaction<'_>, ev: &Event, ticket: &str) -> Result<(), Fail> {
    let Some(t) = tx
        .query_opt(r#"SELECT stage, COALESCE(price,0), COALESCE(cancelled,0) FROM "Ticket" WHERE id = $1 FOR UPDATE"#, &[&ticket])
        .await?
    else {
        return reject("Tiket servis tidak ditemukan.");
    };
    let (stage, price, cancelled): (String, i64, i64) = (t.get(0), t.get(1), t.get(2));
    let r = tx
        .query_one(
            r#"SELECT COALESCE(SUM(amount) FILTER (WHERE kind IN ('DP','DP_KEMBALI')),0)::bigint,
                      COALESCE(-SUM(amount) FILTER (WHERE kind = 'RETUR_SERVIS'),0)::bigint FROM "CashEntry" WHERE "referenceId" = $1"#,
            &[&ticket],
        )
        .await?;
    let (dp, refunded): (i64, i64) = (r.get(0), r.get(1));
    let adds = |kind: &str| ev.changes.iter().any(|c| c.t == "CashEntry" && text(&c.set, "kind") == kind);
    if adds("DP") && (stage == "COLLECTED" || cancelled != 0) {
        return reject("Servis ini sudah selesai atau batal, DP tidak bisa ditambah.");
    }
    // Saat barang diambil, kelebihan DP boleh kembali di peristiwa yang sama; sesudahnya DP sudah menjadi pembayaran.
    let collecting = ev.changes.iter().any(|c| c.t == "Ticket" && text(&c.set, "stage") == "COLLECTED");
    if adds("DP_KEMBALI") && stage == "COLLECTED" && cancelled == 0 && !collecting {
        return reject("DP sudah dipakai membayar servis ini.");
    }
    if dp < 0 {
        return reject("DP yang dikembalikan melebihi DP yang diterima.");
    }
    if refunded > 0 && (stage != "COLLECTED" || cancelled != 0 || refunded > price) {
        return reject("Uang servis yang dikembalikan melebihi yang dibayar, atau servisnya belum diambil.");
    }
    Ok(())
}

/// Seluruh gerak uang toko, semua cara bayar. Penjualan batal muncul sebagai uang keluar pada waktu pembatalan.
const MOVES: &str = r#"(
  SELECT COALESCE("createdAt",0) AS at, COALESCE(total,0) AS amount, COALESCE(NULLIF("paymentMethod",''),'Tunai') AS method, 'JUAL' AS kind,
    id AS ref, COALESCE("operatorName",'') AS who, '' AS note FROM "Sale"
  UNION ALL SELECT "voidedAt", -COALESCE(total,0), COALESCE(NULLIF("paymentMethod",''),'Tunai'), 'BATAL', id, COALESCE("voidedBy",''), COALESCE("voidReason",'')
    FROM "Sale" WHERE "voidedAt" IS NOT NULL
  UNION ALL SELECT t."pickedAt", COALESCE(t.price,0) - COALESCE((SELECT SUM(e.amount) FROM "CashEntry" e WHERE e."referenceId" = t.id
      AND e.kind IN ('DP','DP_KEMBALI')),0)::bigint, COALESCE(NULLIF(t."paymentMethod",''),'Tunai'), 'SERVIS', t.id, '', ''
    FROM "Ticket" t WHERE t.stage = 'COLLECTED' AND COALESCE(t.cancelled,0) = 0 AND t."pickedAt" IS NOT NULL
  UNION ALL SELECT COALESCE("createdAt",0), COALESCE(amount,0), COALESCE(NULLIF(method,''),'Tunai'), kind, COALESCE("referenceId",''),
    COALESCE("operatorName",''), COALESCE(note,'') FROM "CashEntry")"#;

#[derive(Clone)]
struct Count {
    at: i64,
    counted: i64,
    who: String,
    note: String,
}

#[derive(Default)]
struct Day {
    opening: i64,
    cash_in: i64,
    cash_out: i64,
    closing: i64,
    methods: BTreeMap<String, i64>,
    /// Semua hitungan hari itu (selisih tidak boleh hilang walau laci dihitung lebih dari sekali).
    counts: Vec<Value>,
    /// Tidak ada gerak tunai setelah hitungan terakhir.
    counted: bool,
}

/// Susun saldo per hari dari gerak tunai per (waktu, jumlah) dan hitungan fisik, keduanya urut waktu.
/// Hitungan berlaku untuk hari terakhir yang punya gerak tunai sejak hitungan sebelumnya (boleh dihitung keesokan harinya).
fn build_days(start: i64, moves: &[(i64, i64, String)], counts: &[Count]) -> (BTreeMap<i64, Day>, i64, Option<Count>) {
    let mut days: BTreeMap<i64, Day> = BTreeMap::new();
    let (mut balance, mut last, mut pending) = (0i64, None::<Count>, None::<i64>);
    let mut c = counts.iter().peekable();
    let mut close = |upto: i64, balance: &mut i64, pending: &mut Option<i64>, last: &mut Option<Count>, days: &mut BTreeMap<i64, Day>| {
        while let Some(x) = c.next_if(|x| x.at < upto) {
            let day = pending.take().unwrap_or_else(|| fmt::wib_day(x.at));
            if day >= start {
                let d = days.entry(day).or_insert_with(|| Day { opening: *balance, closing: *balance, ..Day::default() });
                let diff = last.as_ref().map(|_| x.counted - *balance);
                if d.cash_in == 0 && d.cash_out == 0 {
                    (d.opening, d.closing) = (x.counted, x.counted); // dihitung sebelum ada gerak: ini modal awal hari itu
                }
                d.counted = true;
                d.counts.push(json!({"at": x.at, "counted": x.counted, "expected": *balance, "difference": diff, "operator": x.who, "note": x.note}));
            }
            *balance = x.counted;
            *last = Some(x.clone());
        }
    };
    for (at, amount, method) in moves {
        close(*at, &mut balance, &mut pending, &mut last, &mut days);
        let day = fmt::wib_day(*at);
        let cash = method.eq_ignore_ascii_case("tunai");
        if day >= start {
            let d = days.entry(day).or_insert_with(|| Day { opening: balance, closing: balance, ..Day::default() });
            *d.methods.entry(if cash { "Tunai".into() } else { method.clone() }).or_default() += amount;
            if cash {
                if *amount >= 0 { d.cash_in += amount } else { d.cash_out -= amount }
                d.closing = balance + amount;
                d.counted = false; // ada gerak setelah hitungan: hari ini perlu dihitung lagi
            }
        }
        if cash {
            balance += amount;
            pending = Some(day);
        }
    }
    close(i64::MAX, &mut balance, &mut pending, &mut last, &mut days);
    (days, balance, last)
}

/// Keadaan laci sekarang dan riwayat per hari sejak hari WIB [start].
pub async fn state(db: &impl GenericClient, start: i64, now: i64) -> Result<Value, Error> {
    let counts: Vec<Count> = db
        .query(r#"SELECT COALESCE("createdAt",0), COALESCE(counted,0), COALESCE("operatorName",''), COALESCE(note,'') FROM "CashCount" ORDER BY "createdAt", id"#, &[])
        .await?
        .iter()
        .map(|r| Count { at: r.get(0), counted: r.get(1), who: r.get(2), note: r.get(3) })
        .collect();
    let first = counts.first().map(|c| fmt::wib_day(c.at));
    // Cukup baca gerak sejak hitungan terakhir sebelum rentang; sebelumnya sudah terangkum di hitungan itu.
    let from = counts.iter().rev().find(|c| c.at < fmt::day_start_ms(start)).map(|c| c.at).unwrap_or(0);
    let moves: Vec<(i64, i64, String)> = db
        .query(&format!("SELECT at, amount, method FROM {MOVES} m WHERE at >= $1 AND amount <> 0 ORDER BY at, kind DESC"), &[&from])
        .await?
        .iter()
        .map(|r| (r.get(0), r.get(1), r.get(2)))
        .collect();
    let relevant: Vec<Count> = counts.into_iter().filter(|c| c.at >= from).collect();
    let (days, balance, last) = build_days(start, &moves, &relevant);
    let today = fmt::wib_day(now);
    // Pencatatan kas dimulai saat laci pertama kali dihitung; hari sebelumnya tidak ditagih.
    let list: Vec<Value> = days
        .into_iter()
        .rev()
        .map(|(day, d)| {
            let cash_moved = d.cash_in != 0 || d.cash_out != 0;
            let status = if first.is_none_or(|f| day < f && !d.counted) { "sebelum_mulai" } else if d.counted { "dihitung" } else if day == today { "berjalan" }
                else if cash_moved { "belum" } else { "tanpa_tunai" };
            let difference: i64 = d.counts.iter().filter_map(|c| c["difference"].as_i64()).sum();
            json!({"day": fmt::iso_day(day), "opening": d.opening, "in": d.cash_in, "out": d.cash_out, "closing": d.closing,
                   "methods": d.methods, "counts": d.counts, "difference": difference, "status": status})
        })
        .collect();
    Ok(json!({"expected": balance, "days": list,
              "last_count": last.map(|c| json!({"at": c.at, "counted": c.counted, "operator": c.who, "note": c.note}))}))
}

/// Uang di luar penjualan biasa (pembatalan, DP, retur, uang keluar, setoran), terbaru dulu.
pub async fn entries(db: &impl GenericClient, from: i64, limit: i64) -> Result<Vec<Value>, Error> {
    let sql = format!(
        r#"SELECT m.at, m.amount, m.method, m.kind, m.ref, m.who, m.note, COALESCE(s.number, t.number, '') FROM {MOVES} m
           LEFT JOIN "Sale" s ON s.id = m.ref LEFT JOIN "Ticket" t ON t.id = m.ref
           WHERE m.at >= $1 AND m.kind NOT IN ('JUAL','SERVIS') ORDER BY m.at DESC LIMIT $2"#
    );
    Ok(db
        .query(&sql, &[&from, &limit])
        .await?
        .iter()
        .map(|r| {
            json!({"at": r.get::<_, i64>(0), "amount": r.get::<_, i64>(1), "method": r.get::<_, String>(2), "kind": r.get::<_, String>(3),
                   "ref": r.get::<_, String>(4), "operator": r.get::<_, String>(5), "note": r.get::<_, String>(6), "number": r.get::<_, String>(7)})
        })
        .collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    const D: i64 = 86_400_000;
    fn at(day: i64, hour: i64) -> i64 {
        fmt::day_start_ms(day) + hour * 3_600_000
    }
    fn count(at: i64, counted: i64) -> Count {
        Count { at, counted, who: "A".into(), note: String::new() }
    }

    #[test]
    fn hari_tertutup_sendiri_dan_hitungan_pagi_berlaku_untuk_kemarin() {
        assert_eq!(D, 24 * 3_600_000);
        let m = |d, h, a: i64, w: &str| (at(d, h), a, w.to_string());
        let moves = vec![m(100, 9, 50_000, "TUNAI"), m(100, 10, 70_000, "QRIS"), m(101, 9, 20_000, "Tunai"), m(101, 12, -5_000, "Tunai"), m(102, 9, 1_000, "Tunai")];
        // Modal awal dihitung hari 100 pagi; hari 101 baru dihitung hari 102 pukul 08 dan kurang 2.000.
        let (days, balance, _) = build_days(100, &moves, &[count(at(100, 8), 100_000), count(at(102, 8), 163_000)]);
        assert_eq!((days[&100].opening, days[&100].closing), (100_000, 150_000));
        assert!(!days[&100].counted, "hari 100 tidak dihitung lagi setelah ada penjualan");
        assert_eq!(days[&100].methods["QRIS"], 70_000);
        assert_eq!((days[&101].cash_in, days[&101].cash_out, days[&101].closing), (20_000, 5_000, 165_000));
        assert_eq!(days[&101].counts[0]["difference"], -2_000);
        assert_eq!(balance, 164_000);
    }

    #[test]
    fn selisih_hitungan_siang_tidak_hilang() {
        let m = |h, a: i64| (at(100, h), a, "Tunai".to_string());
        let (days, balance, _) = build_days(100, &[m(9, 50_000), m(15, 10_000)], &[count(at(100, 8), 0), count(at(100, 12), 45_000), count(at(100, 21), 55_000)]);
        let d = &days[&100];
        assert!(d.counted);
        assert_eq!(d.counts.iter().map(|c| c["difference"].as_i64()).collect::<Vec<_>>(), vec![None, Some(-5_000), Some(0)]);
        assert_eq!(balance, 55_000);
    }

    #[test]
    fn bagian_uang_retur_mengikuti_diskon_nota() {
        assert_eq!(share(100_000, 200, 100, 100_000, 90_000), 45_000);
        assert_eq!(share(100_000, 300, 300, 100_000, 100_000), 100_000);
        assert_eq!(share(0, 0, 100, 0, 0), 0);
    }
}
