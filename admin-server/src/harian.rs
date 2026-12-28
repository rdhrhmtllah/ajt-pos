//! Ringkasan harian untuk HP pemilik: `ajt-admin ringkasan-harian` mencetak teksnya, pengirimannya diatur di luar (timer).

use crate::{fmt, kabar, kas, queries as qy};
use serde_json::Value;
use tokio_postgres::{Error, GenericClient};

pub async fn text(db: &impl GenericClient, now: i64) -> Result<String, Error> {
    let day = fmt::wib_day(now);
    let (from, to) = (fmt::day_start_ms(day), fmt::day_start_ms(day + 1));
    let t = qy::totals(db, from, to).await?;
    let (picked, _) = qy::collected(db, from, to).await?;
    let state = kas::state(db, day, now).await?;
    let iso = fmt::iso_day(day);
    let today = state["days"].as_array().and_then(|l| l.iter().find(|d| d["day"] == iso.as_str())).cloned().unwrap_or(Value::Null);
    let voided = db
        .query_one(r#"SELECT COUNT(*), COALESCE(SUM(total),0)::bigint FROM "Sale" WHERE "voidedAt" >= $1 AND "voidedAt" < $2"#, &[&from, &to])
        .await?;
    let returns: i64 = db
        .query_one(r#"SELECT COUNT(DISTINCT "groupId") FROM "SaleReturn" WHERE "createdAt" >= $1 AND "createdAt" < $2"#, &[&from, &to])
        .await?
        .get(0);
    let ready = kabar::items(db, now).await?;
    let to_tell = ready.iter().filter(|x| !x["jenis"].is_null()).count();
    let old = ready.iter().filter(|x| x["hari"].as_i64() >= Some(7)).count();
    let buy = qy::inventory(db, "", "", false).await?.iter().filter(|p| p.buy > 0).count();

    let mut out = vec![format!("{} · {}", qy::store_name(db).await, fmt::date_label(&iso))];
    out.push(format!("Penjualan {} ({} nota)", fmt::rp(t.sales), t.count));
    out.push(format!("Laba barang {}", fmt::rp(t.profit)));
    if picked > 0 || t.service != 0 {
        out.push(format!("Servis {} ({picked} diambil)", fmt::rp(t.service)));
    }
    if let Some(m) = today["methods"].as_object().filter(|m| !m.is_empty()) {
        out.push(format!("Uang masuk bersih: {}", m.iter().map(|(k, v)| format!("{k} {}", fmt::rp(v.as_i64().unwrap_or(0)))).collect::<Vec<_>>().join(", ")));
    }
    out.push(match today["status"].as_str() {
        Some("dihitung") => match today["difference"].as_i64().unwrap_or(0) {
            0 => "Laci cocok".into(),
            d => format!("Laci selisih {}", fmt::rp(d)),
        },
        Some("berjalan") => format!("Laci belum dihitung, seharusnya {}", fmt::rp(state["expected"].as_i64().unwrap_or(0))),
        Some("sebelum_mulai") => "Laci belum pernah dihitung".into(),
        _ => "Tidak ada uang tunai masuk atau keluar".into(),
    });
    let (n, sum): (i64, i64) = (voided.get(0), voided.get(1));
    if n > 0 {
        out.push(format!("Nota batal {n} ({})", fmt::rp(sum)));
    }
    if returns > 0 {
        out.push(format!("Retur {returns} ({})", fmt::rp(t.returned)));
    }
    if to_tell > 0 {
        out.push(format!("{to_tell} pelanggan servis perlu dikabari"));
    }
    if old > 0 {
        out.push(format!("{old} barang servis belum diambil 7 hari atau lebih"));
    }
    if buy > 0 {
        out.push(format!("{buy} barang perlu dibeli"));
    }
    // Tanpa kiriman hari ini, angka nol bisa berarti HP tidak tersambung, bukan toko sepi.
    match qy::last_sync(db).await {
        Some(at) if at >= from => {}
        Some(at) => out.push(format!("Perhatian: data terakhir dari HP kasir {}. Angka hari ini bisa belum lengkap.", fmt::dt(at))),
        None => out.push("Perhatian: belum ada data dari HP kasir.".into()),
    }
    Ok(out.join("\n"))
}
