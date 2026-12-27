//! Web admin: akun (satu akun untuk web dan HP), peran + kebijakan, setelan toko bersama, dan stok minus dari penjualan offline.
//! Mengubah data di sini butuh izin `admin_kelola`, kecuali mengganti sandi sendiri.

use crate::akses::{self, Policy, PERMISSIONS};
use crate::api::{me, me_admin, me_post};
use crate::auth::{self, now_ms};
use crate::need;
use crate::queries as qy;
use crate::web::{jerr, App, R, S};
use axum::body::Bytes;
use axum::extract::{Path, State};
use axum::http::{HeaderMap, StatusCode};
use axum::response::IntoResponse;
use axum::routing::{get, post};
use axum::{Json, Router};
use serde_json::{json, Value};
use std::sync::Arc;

pub fn routes() -> Router<Arc<App>> {
    Router::new()
        .route("/api/admin/pengguna", get(pengguna).post(simpan_pengguna))
        .route("/api/admin/peran", get(peran).post(simpan_peran))
        .route("/api/admin/peran/{id}/hapus", post(hapus_peran))
        .route("/api/admin/toko", get(toko).post(simpan_toko))
        .route("/api/admin/stok-minus", get(stok_minus))
        .route("/api/admin/stok-minus/{id}/selesai", post(stok_minus_selesai))
}

fn ok(v: Value) -> R {
    Ok(Json(v).into_response())
}

fn bad(msg: &str) -> R {
    Ok(jerr(StatusCode::BAD_REQUEST, msg))
}

async fn roles_json(db: &impl tokio_postgres::GenericClient) -> Result<Vec<Value>, tokio_postgres::Error> {
    Ok(db
        .query(
            "SELECT r.id, r.name, r.permissions, r.policy, r.builtin,
                    (SELECT COUNT(*) FROM users u WHERE u.role = r.id AND u.disabled_at IS NULL)
             FROM roles r ORDER BY r.sort, lower(r.name)",
            &[],
        )
        .await?
        .iter()
        .map(|r| {
            let perms: Vec<String> = r.get(2);
            let policy: Value = r.get(3);
            json!({"id": r.get::<_, String>(0), "name": r.get::<_, String>(1), "izin": perms, "kebijakan": policy,
                   "bawaan": r.get::<_, bool>(4), "akun": r.get::<_, i64>(5)})
        })
        .collect())
}

/// Masih ada akun aktif yang bisa mengatur akun? Dicek sebelum perubahan disimpan (dalam transaksi).
async fn admins_left(db: &impl tokio_postgres::GenericClient) -> Result<i64, tokio_postgres::Error> {
    Ok(db
        .query_one(
            "SELECT COUNT(*) FROM users u JOIN roles r ON r.id = u.role WHERE u.disabled_at IS NULL AND 'admin_kelola' = ANY(r.permissions)",
            &[],
        )
        .await?
        .get(0))
}

// ---------- akun ----------

async fn pengguna(State(app): S, headers: HeaderMap) -> R {
    let m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let users: Vec<Value> = db
        .query(
            "SELECT u.username, COALESCE(u.display_name,''), COALESCE(u.role,''), u.created_at, u.disabled_at,
                    (SELECT COUNT(*) FROM sessions s WHERE s.username = u.username AND s.expires_at > $1),
                    (SELECT COUNT(DISTINCT device) FROM mobile_sessions ms WHERE lower(ms.username) = lower(u.username) AND ms.revoked_at IS NULL),
                    (SELECT MAX(last_used_at) FROM mobile_sessions ms WHERE lower(ms.username) = lower(u.username)),
                    u.totp_secret IS NOT NULL
             FROM users u ORDER BY u.disabled_at IS NOT NULL, lower(u.username)",
            &[&now_ms()],
        )
        .await?
        .iter()
        .map(|r| {
            json!({"name": r.get::<_, String>(0), "tampil": r.get::<_, String>(1), "peran": r.get::<_, String>(2),
                   "created_at": r.get::<_, i64>(3), "disabled_at": r.get::<_, Option<i64>>(4), "sessions": r.get::<_, i64>(5),
                   "hp": r.get::<_, i64>(6), "hp_terakhir": r.get::<_, Option<i64>>(7), "dua_langkah": r.get::<_, bool>(8)})
        })
        .collect();
    ok(json!({"users": users, "roles": roles_json(&**db).await?, "me": m.user, "bisaKelola": m.acc.can("admin_kelola")}))
}

async fn simpan_pengguna(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct B {
        #[serde(default)]
        nama: String,
        #[serde(default)]
        tampil: Option<String>,
        #[serde(default)]
        peran: Option<String>,
        #[serde(default)]
        sandi: String,
        #[serde(default)]
        ulang: String,
        #[serde(default)]
        aktif: Option<bool>,
    }
    let m = need!(me_post(&app, &headers).await);
    let Ok(b) = serde_json::from_slice::<B>(&body) else { return bad("Permintaan tidak valid.") };
    let name = b.nama.trim().to_string();
    if name.is_empty() {
        return bad("Isi nama pengguna.");
    }
    let own = name.eq_ignore_ascii_case(&m.user);
    let only_password = b.tampil.is_none() && b.peran.is_none() && b.aktif.is_none();
    if !(m.acc.can("admin_kelola") || (own && only_password)) {
        return Ok(jerr(StatusCode::FORBIDDEN, "Hanya akun dengan izin mengatur akun yang bisa mengubah akun lain."));
    }
    if !b.sandi.is_empty() || !b.ulang.is_empty() {
        if b.sandi != b.ulang {
            return bad("Ulangi sandi tidak sama.");
        }
    }
    let mut db = app.pool.get().await?;
    let tx = db.transaction().await?;
    let exists = tx.query_opt("SELECT username FROM users WHERE lower(username) = lower($1)", &[&name]).await?;
    if exists.is_none() && b.sandi.is_empty() {
        return bad("Akun baru perlu sandi (minimal 10 karakter).");
    }
    if !b.sandi.is_empty() {
        if let Err(e) = auth::set_password(&*tx, &name, &b.sandi).await {
            return bad(&e);
        }
        // Sandi diganti: perangkat lain yang memakai akun ini harus masuk ulang.
        tx.execute("DELETE FROM sessions WHERE lower(username) = lower($1) AND token_hash <> $2", &[&name, &auth::hash_token(&m.session)]).await?;
    }
    let username: String = tx.query_one("SELECT username FROM users WHERE lower(username) = lower($1)", &[&name]).await?.get(0);
    if let Some(t) = &b.tampil {
        let t: String = t.trim().chars().take(60).collect();
        tx.execute("UPDATE users SET display_name = NULLIF($2,'') WHERE username = $1", &[&username, &t]).await?;
    }
    if let Some(p) = &b.peran {
        if tx.query_opt("SELECT 1 FROM roles WHERE id = $1", &[p]).await?.is_none() {
            return bad("Peran tidak dikenal.");
        }
        tx.execute("UPDATE users SET role = $2 WHERE username = $1", &[&username, p]).await?;
    } else if exists.is_none() {
        tx.execute("UPDATE users SET role = 'kasir' WHERE username = $1", &[&username]).await?;
    }
    if let Some(active) = b.aktif {
        if !active && own {
            return bad("Anda tidak bisa menonaktifkan akun sendiri.");
        }
        let now = now_ms();
        if active {
            tx.execute("UPDATE users SET disabled_at = NULL WHERE username = $1", &[&username]).await?;
        } else {
            tx.execute("UPDATE users SET disabled_at = COALESCE(disabled_at, $2) WHERE username = $1", &[&username, &now]).await?;
            // Akun nonaktif keluar dari semua HP dan web.
            tx.execute("UPDATE mobile_sessions SET revoked_at = $2 WHERE lower(username) = lower($1) AND revoked_at IS NULL", &[&username, &now]).await?;
            tx.execute("DELETE FROM sessions WHERE username = $1", &[&username]).await?;
        }
    }
    if admins_left(&*tx).await? == 0 {
        tx.rollback().await?;
        return bad("Harus tetap ada satu akun aktif yang bisa mengatur akun (mis. Pemilik).");
    }
    akses::refresh_directory(&*tx).await?;
    tx.commit().await?;
    let msg = if own && only_password { "Sandi Anda diganti.".to_string() } else { format!("Akun {username} disimpan.") };
    ok(json!({"ok": true, "message": msg}))
}

// ---------- peran ----------

async fn peran(State(app): S, headers: HeaderMap) -> R {
    let _m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let devices: Vec<Value> = qy::devices(&**db)
        .await?
        .into_iter()
        .filter(|d| d.revoked_at.is_none())
        .map(|d| json!({"id": d.id, "name": d.name}))
        .collect();
    let perms: Vec<Value> = PERMISSIONS.iter().map(|(k, l)| json!({"id": k, "label": l})).collect();
    ok(json!({"roles": roles_json(&**db).await?, "izin": perms, "perangkat": devices}))
}

fn slug(name: &str) -> String {
    let s: String = name.trim().to_lowercase().chars().map(|c| if c.is_ascii_alphanumeric() { c } else { '_' }).collect();
    let s = s.trim_matches('_').to_string();
    if s.is_empty() { format!("peran_{}", now_ms() % 100000) } else { s.chars().take(40).collect() }
}

async fn simpan_peran(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct B {
        #[serde(default)]
        id: String,
        #[serde(default)]
        nama: String,
        #[serde(default)]
        izin: Vec<String>,
        #[serde(default)]
        kebijakan: Policy,
    }
    let _m = need!(me_admin(&app, &headers).await);
    let Ok(b) = serde_json::from_slice::<B>(&body) else { return bad("Permintaan tidak valid.") };
    let name: String = b.nama.trim().chars().take(40).collect();
    if name.is_empty() {
        return bad("Isi nama peran.");
    }
    if let Some(p) = b.izin.iter().find(|p| !akses::known(p)) {
        return bad(&format!("Izin tidak dikenal: {p}"));
    }
    let mut pol = b.kebijakan;
    if let Some(d) = pol.max_discount_pct {
        if !(0..=100).contains(&d) {
            return bad("Batas diskon 0–100%.");
        }
    }
    for h in [pol.hour_from, pol.hour_to].into_iter().flatten() {
        if !(0..=24).contains(&h) {
            return bad("Jam kerja 0–24.");
        }
    }
    if pol.hour_from.is_some() != pol.hour_to.is_some() {
        return bad("Isi jam mulai dan jam selesai, atau kosongkan keduanya.");
    }
    pol.devices.retain(|d| !d.trim().is_empty());
    let policy = serde_json::to_value(&pol).unwrap_or_default();
    let mut db = app.pool.get().await?;
    let tx = db.transaction().await?;
    let id = if b.id.is_empty() { slug(&name) } else { b.id.clone() };
    if b.id.is_empty() && tx.query_opt("SELECT 1 FROM roles WHERE id = $1", &[&id]).await?.is_some() {
        return bad("Nama peran sudah dipakai.");
    }
    tx.execute(
        "INSERT INTO roles (id, name, permissions, policy) VALUES ($1, $2, $3, $4)
         ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, permissions = EXCLUDED.permissions, policy = EXCLUDED.policy",
        &[&id, &name, &b.izin, &policy],
    )
    .await?;
    if admins_left(&*tx).await? == 0 {
        tx.rollback().await?;
        return bad("Harus tetap ada satu akun aktif yang bisa mengatur akun. Izin itu tidak bisa dicabut dari peran ini.");
    }
    tx.commit().await?;
    ok(json!({"ok": true, "id": id, "message": format!("Peran {name} disimpan.")}))
}

async fn hapus_peran(State(app): S, headers: HeaderMap, Path(id): Path<String>) -> R {
    let _m = need!(me_admin(&app, &headers).await);
    let db = app.pool.get().await?;
    let used: i64 = db.query_one("SELECT COUNT(*) FROM users WHERE role = $1", &[&id]).await?.get(0);
    if used > 0 {
        return bad("Peran masih dipakai akun. Pindahkan akunnya ke peran lain dulu.");
    }
    let n = db.execute("DELETE FROM roles WHERE id = $1 AND NOT builtin", &[&id]).await?;
    if n == 0 {
        return bad("Peran bawaan tidak bisa dihapus.");
    }
    ok(json!({"ok": true}))
}

// ---------- setelan toko bersama ----------

async fn toko(State(app): S, headers: HeaderMap) -> R {
    let m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    ok(json!({"store": qy::store(&**db).await?, "bisaKelola": m.acc.can("admin_kelola")}))
}

async fn simpan_toko(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct B {
        #[serde(default)]
        name: String,
        #[serde(default)]
        address: String,
        #[serde(default)]
        phone: String,
        #[serde(default)]
        website: String,
        #[serde(default)]
        footer: String,
        #[serde(default)]
        receipt_style: String,
        #[serde(default = "yes")]
        show_logo: bool,
        #[serde(default)]
        open_hours: String,
        #[serde(default)]
        service_warranty: String,
        #[serde(default = "return_days")]
        return_days: i64,
    }
    fn return_days() -> i64 {
        crate::kas::RETURN_DAYS
    }
    fn yes() -> bool {
        true
    }
    let _m = need!(me_admin(&app, &headers).await);
    let Ok(b) = serde_json::from_slice::<B>(&body) else { return bad("Permintaan tidak valid.") };
    let clip = |s: &str, n: usize| -> String { s.trim().chars().take(n).collect() };
    let name = clip(&b.name, 60);
    if name.is_empty() {
        return bad("Isi nama toko.");
    }
    if !(0..=365).contains(&b.return_days) {
        return bad("Batas retur 0–365 hari.");
    }
    let style = if b.receipt_style == "COMPACT" { "COMPACT" } else { "STANDARD" };
    let db = app.pool.get().await?;
    db.execute(
        r#"INSERT INTO "StoreProfile" (id, "storeName", address, phone, website, footer, "receiptStyle", "showLogo", "_device", "_syncedAt",
             "openHours", "serviceWarranty", "returnDays")
           VALUES (1, $1, $2, $3, $4, $5, $6, $7, 'web', $8, $9, $10, $11)
           ON CONFLICT (id) DO UPDATE SET "storeName" = EXCLUDED."storeName", address = EXCLUDED.address, phone = EXCLUDED.phone,
             website = EXCLUDED.website, footer = EXCLUDED.footer, "receiptStyle" = EXCLUDED."receiptStyle", "showLogo" = EXCLUDED."showLogo",
             "_device" = 'web', "_syncedAt" = EXCLUDED."_syncedAt", "openHours" = EXCLUDED."openHours",
             "serviceWarranty" = EXCLUDED."serviceWarranty", "returnDays" = EXCLUDED."returnDays""#,
        &[&name, &clip(&b.address, 160), &clip(&b.phone, 40), &clip(&b.website, 80), &clip(&b.footer, 160), &style, &(b.show_logo as i64), &now_ms(),
          &clip(&b.open_hours, 80), &clip(&b.service_warranty, 80), &b.return_days],
    )
    .await?;
    ok(json!({"ok": true, "message": "Setelan toko disimpan. HP kasir memakainya saat tersambung."}))
}

// ---------- stok minus dari penjualan offline ----------

async fn stok_minus(State(app): S, headers: HeaderMap) -> R {
    let m = need!(me(&app, &headers).await);
    let db = app.pool.get().await?;
    let rows: Vec<Value> = db
        .query(
            r#"SELECT f.id, f.product_id, COALESCE(p.name, '(barang dihapus)'), COALESCE(d.name, f.device), COALESCE(f.username,''),
                      f.available_after, f.created_at, f.resolved_at, COALESCE(f.resolved_by,''), COALESCE(f.note,''),
                      COALESCE((SELECT e.result->'nomor'->0->>'number' FROM events e WHERE e.id = f.event_id), ''),
                      COALESCE((SELECT e.result->'nomor'->0->>'tempNumber' FROM events e WHERE e.id = f.event_id), '')
               FROM stock_flags f LEFT JOIN "Product" p ON p.id = f.product_id LEFT JOIN devices d ON d.id = f.device
               ORDER BY f.resolved_at IS NOT NULL, f.created_at DESC LIMIT 200"#,
            &[],
        )
        .await?
        .iter()
        .map(|r| {
            json!({"id": r.get::<_, i64>(0), "productId": r.get::<_, String>(1), "barang": r.get::<_, String>(2), "hp": r.get::<_, String>(3),
                   "akun": r.get::<_, String>(4), "tersedia": r.get::<_, i64>(5), "created_at": r.get::<_, i64>(6),
                   "resolved_at": r.get::<_, Option<i64>>(7), "resolved_by": r.get::<_, String>(8), "catatan": r.get::<_, String>(9),
                   "nota": r.get::<_, String>(10), "sementara": r.get::<_, String>(11)})
        })
        .collect();
    let mut out = Vec::new();
    for mut v in rows {
        let pid = v["productId"].as_str().unwrap_or("").to_string();
        let (now_avail, _) = crate::pusat::available(&**db, &pid).await?;
        v["tersediaSekarang"] = json!(now_avail);
        out.push(v);
    }
    ok(json!({"flags": out, "bisaKelola": m.acc.can("admin_kelola")}))
}

async fn stok_minus_selesai(State(app): S, headers: HeaderMap, Path(id): Path<i64>, body: Bytes) -> R {
    #[derive(serde::Deserialize, Default)]
    struct B {
        #[serde(default)]
        catatan: String,
    }
    let m = need!(me_admin(&app, &headers).await);
    let b: B = serde_json::from_slice(&body).unwrap_or_default();
    let db = app.pool.get().await?;
    let note: String = b.catatan.trim().chars().take(200).collect();
    let n = db
        .execute(
            "UPDATE stock_flags SET resolved_at = $2, resolved_by = $3, note = NULLIF($4,'') WHERE id = $1 AND resolved_at IS NULL",
            &[&id, &now_ms(), &m.user, &note],
        )
        .await?;
    if n == 0 {
        return bad("Catatan stok minus tidak ditemukan atau sudah diselesaikan.");
    }
    ok(json!({"ok": true}))
}
