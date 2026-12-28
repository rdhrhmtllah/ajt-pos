//! Kabar pelanggan lewat WhatsApp: siapa yang perlu dikabari, isi pesannya, dan catatan sudah dikabari.
//! Pesan dikirim orang dari WhatsApp-nya sendiri (tautan wa.me). Catatannya baris log biasa (`AuditEvent`) berawalan
//! [MARK], jadi HP dan web melihat riwayat yang sama tanpa tabel baru. Kalimat dan aturannya harus sama dengan Kabar.kt.

use crate::api::{me, me_post};
use crate::fmt::{self, DAY_MS};
use crate::need;
use crate::queries::{self as qy, Store, TicketRow};
use crate::web::{jerr, App, WebError};
use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode};
use axum::response::{IntoResponse, Response};
use axum::routing::{get, post};
use axum::{Json, Router};
use serde_json::{json, Value};
use std::sync::Arc;
use tokio_postgres::{Error, GenericClient};

pub const MARK: &str = "Pelanggan dikabari";

pub fn routes() -> Router<Arc<App>> {
    Router::new().route("/api/admin/kabar", get(daftar)).route("/api/admin/servis/{id}/kabar", post(terkirim))
}

/// Tahap kabar: (hari sejak siap diambil, kunci, label). Terbaru yang sudah tercapai yang berlaku.
const STEPS: &[(i64, &str, &str)] = &[(30, "ingat30", "pengingat 30 hari"), (7, "ingat7", "pengingat 7 hari"), (0, "siap", "siap diambil")];

fn step(ready_at: i64, now: i64) -> (i64, &'static str, &'static str) {
    let days = (now - ready_at) / DAY_MS;
    STEPS.iter().copied().find(|s| days >= s.0).unwrap_or(STEPS[2])
}

/// Kabar yang perlu dikirim sekarang, atau None bila tahap ini sudah dikabari.
pub fn due(ready_at: i64, last: Option<i64>, now: i64) -> Option<&'static str> {
    let s = step(ready_at, now);
    (last.is_none_or(|l| l < ready_at + s.0 * DAY_MS)).then_some(s.1)
}

/// Nomor untuk wa.me (kode negara, tanpa tanda). None bila bukan nomor HP yang lengkap.
pub fn wa_number(phone: &str) -> Option<String> {
    let d: String = phone.chars().filter(|c| c.is_ascii_digit()).collect();
    let n = if let Some(rest) = d.strip_prefix("0").filter(|r| r.starts_with('8')) {
        format!("62{rest}")
    } else if d.starts_with('8') && !phone.trim_start().starts_with('+') {
        format!("62{d}")
    } else if d.starts_with("628") || phone.trim_start().starts_with('+') {
        d
    } else {
        return None;
    };
    (10..=15).contains(&n.len()).then_some(n)
}

pub fn message(t: &TicketRow, s: &Store, days: i64) -> String {
    let item = format!("{} dengan nomor servis {}", t.device.trim(), t.number);
    let mut m = format!("Halo Kak {}, ", t.customer.trim());
    m += &if t.cancelled {
        format!("{item} tidak jadi diservis dan bisa diambil di {}.", s.name)
    } else if days >= 7 {
        format!("kami mengingatkan {item} sudah siap diambil di {} sejak {days} hari lalu.", s.name)
    } else {
        format!("{item} sudah selesai dan bisa diambil di {}.", s.name)
    };
    m += "\n";
    if t.cancelled {
        if t.dp > 0 {
            m += &format!("\nDP {} dikembalikan saat barang diambil.", fmt::rp(t.dp));
        }
    } else if let Some(price) = t.price {
        m += &if price == 0 { "\nBiaya: gratis".to_string() } else { format!("\nBiaya: {}", fmt::rp(price)) };
        if t.dp > 0 {
            m += &format!("\nDP: {}\nSisa bayar: {}", fmt::rp(t.dp), fmt::rp((price - t.dp).max(0)));
        }
    }
    if !s.open_hours.trim().is_empty() {
        m += &format!("\nJam buka: {}", s.open_hours.trim());
    }
    m.trim_end().to_string() + "\n\nTerima kasih."
}

/// Semua barang yang siap diambil (termasuk servis batal), paling lama dulu. `jenis` terisi bila perlu dikabari sekarang.
pub async fn items(db: &impl GenericClient, now: i64) -> Result<Vec<Value>, Error> {
    let store = qy::store(db).await?;
    let last: std::collections::HashMap<String, i64> = db
        .query(
            r#"SELECT a."referenceId", MAX(a."createdAt") FROM "AuditEvent" a JOIN "Ticket" t ON t.id = a."referenceId"
               WHERE t.stage = 'READY' AND a.description LIKE '%' || $1 || '%' GROUP BY 1"#,
            &[&MARK],
        )
        .await?
        .iter()
        .filter_map(|r| Some((r.get(0), r.get::<_, Option<i64>>(1)?)))
        .collect();
    Ok(qy::ready_tickets(db)
        .await?
        .into_iter()
        .map(|t| {
            let ready = t.stage_changed_at.unwrap_or(t.created_at);
            let (days, sent) = (((now - ready) / DAY_MS).max(0), last.get(&t.id).copied());
            json!({"jenis": due(ready, sent, now), "hari": days, "terakhir": sent, "wa": wa_number(&t.phone), "teks": message(&t, &store, days), "ticket": t})
        })
        .collect())
}

async fn daftar(State(app): State<Arc<App>>, headers: HeaderMap) -> Result<Response, WebError> {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let now = crate::auth::now_ms();
    Ok(Json(json!({"now": now, "items": items(&**db, now).await?})).into_response())
}

/// Dicatat setelah orangnya menyatakan pesan sudah terkirim; server tidak bisa mengetahuinya sendiri.
async fn terkirim(State(app): State<Arc<App>>, headers: HeaderMap, Path(id): Path<String>) -> Result<Response, WebError> {
    let m = need!(me_post(&app, &headers).await);
    let db = app.pool.get().await?;
    let Some(t) = qy::ticket(&**db, &id).await?.filter(|t| t.stage == "READY") else {
        return Ok(jerr(StatusCode::BAD_REQUEST, "Servis ini tidak sedang menunggu diambil."));
    };
    let now = crate::auth::now_ms();
    let label = step(t.stage_changed_at.unwrap_or(t.created_at), now).2;
    db.execute(
        r#"INSERT INTO "AuditEvent" (id, "operatorId", "operatorName", "referenceId", description, "createdAt", "_device", "_syncedAt")
           VALUES ($1, $2, $2, $3, $4, $5, 'web', $5)"#,
        &[&format!("kabar-{}", crate::auth::random_token(16)), &m.user, &id, &format!("{id} · {MARK}: {label}"), &now],
    )
    .await?;
    Ok(Json(json!({"ok": true})).into_response())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tahap_kabar_ditagih_sekali_saja() {
        let r = 1_000 * DAY_MS;
        assert_eq!(due(r, None, r), Some("siap"));
        assert_eq!(due(r, Some(r - 1), r + 5), Some("siap"), "kabar dari sebelum siap (dikerjakan ulang) tidak berlaku");
        assert_eq!(due(r, Some(r + 1), r + 6 * DAY_MS), None);
        assert_eq!(due(r, Some(r + 1), r + 7 * DAY_MS), Some("ingat7"));
        assert_eq!(due(r, Some(r + 7 * DAY_MS), r + 29 * DAY_MS), None);
        assert_eq!(due(r, Some(r + 7 * DAY_MS), r + 30 * DAY_MS), Some("ingat30"));
        assert_eq!(due(r, Some(r + 31 * DAY_MS), r + 90 * DAY_MS), None);
    }

    #[test]
    fn nomor_wa() {
        assert_eq!(wa_number("0812-3456-7890").as_deref(), Some("6281234567890"));
        assert_eq!(wa_number("+62 812 3456 7890").as_deref(), Some("6281234567890"));
        assert_eq!(wa_number("81234567890").as_deref(), Some("6281234567890"));
        assert_eq!(wa_number("+60 12 345 6789").as_deref(), Some("60123456789"));
        for bad in ["", "0800", "021 5551234", "-"] {
            assert_eq!(wa_number(bad), None, "{bad}");
        }
    }
}
