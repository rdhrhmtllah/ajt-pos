//! API HP versi 2 (data terpusat): login akun, kirim peristiwa, tarik perubahan.
//! Semua butuh token perangkat (Authorization: Bearer). Login akun memberi token sesi (header X-Sesi).
//! API versi 1 (/api/v1/sync) tetap ada untuk aplikasi 0.8.x sampai semua HP diperbarui.

use crate::akses;
use crate::auth::{self, now_ms};
use crate::pusat;
use crate::web::{jerr, App, R, S};
use axum::body::Bytes;
use axum::extract::{Query, State};
use axum::http::{header, HeaderMap, StatusCode};
use axum::response::IntoResponse;
use axum::routing::{get, post};
use axum::{Json, Router};
use serde_json::json;
use std::collections::HashMap;
use std::sync::Arc;

pub fn routes() -> Router<Arc<App>> {
    Router::new()
        .route("/api/v2/masuk", post(masuk))
        .route("/api/v2/saya", get(saya))
        .route("/api/v2/keluar", post(keluar))
        .route("/api/v2/kirim", post(kirim))
        .route("/api/v2/tarik", get(tarik))
}

const MAX_BODY: usize = 8 << 20;

fn bearer(headers: &HeaderMap) -> String {
    headers
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
        .and_then(|v| v.strip_prefix("Bearer "))
        .map(|s| s.trim().to_string())
        .unwrap_or_default()
}

fn session(headers: &HeaderMap) -> String {
    headers.get("x-sesi").and_then(|v| v.to_str().ok()).map(|s| s.trim().to_string()).unwrap_or_default()
}

fn no_device() -> axum::response::Response {
    jerr(StatusCode::UNAUTHORIZED, "Perangkat belum terdaftar atau aksesnya dicabut.")
}

async fn device_info(db: &impl tokio_postgres::GenericClient, device: &str) -> Result<serde_json::Value, tokio_postgres::Error> {
    let code = pusat::device_code(db, device).await?;
    Ok(json!({"id": device, "kode": code}))
}

async fn masuk(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct B {
        #[serde(default)]
        nama: String,
        #[serde(default)]
        sandi: String,
    }
    let db = app.pool.get().await?;
    let Some(device) = auth::device_for_token(&**db, &bearer(&headers)).await else { return Ok(no_device()) };
    if body.len() > 4096 {
        return Ok(jerr(StatusCode::PAYLOAD_TOO_LARGE, "Permintaan terlalu besar."));
    }
    let Ok(b) = serde_json::from_slice::<B>(&body) else { return Ok(jerr(StatusCode::BAD_REQUEST, "Permintaan tidak valid.")) };
    match akses::mobile_login(&**db, &device, b.nama.trim(), &b.sandi).await {
        Ok((token, acc)) => {
            eprintln!("login HP {device}: {}", acc.username);
            Ok(Json(json!({"sesi": token, "akun": acc, "perangkat": device_info(&**db, &device).await?, "serverTime": now_ms()})).into_response())
        }
        Err(e) => Ok(jerr(StatusCode::UNAUTHORIZED, &e)),
    }
}

async fn saya(State(app): S, headers: HeaderMap) -> R {
    let db = app.pool.get().await?;
    let Some(device) = auth::device_for_token(&**db, &bearer(&headers)).await else { return Ok(no_device()) };
    match akses::mobile_session(&**db, &device, &session(&headers)).await {
        Some(acc) => Ok(Json(json!({"akun": acc, "perangkat": device_info(&**db, &device).await?, "serverTime": now_ms()})).into_response()),
        None => Ok(jerr(StatusCode::FORBIDDEN, "Sesi berakhir atau akun dinonaktifkan. Silakan login lagi.")),
    }
}

async fn keluar(State(app): S, headers: HeaderMap) -> R {
    let db = app.pool.get().await?;
    let Some(device) = auth::device_for_token(&**db, &bearer(&headers)).await else { return Ok(no_device()) };
    db.execute(
        "UPDATE mobile_sessions SET revoked_at = $3 WHERE token_hash = $1 AND device = $2 AND revoked_at IS NULL",
        &[&auth::hash_token(&session(&headers)), &device, &now_ms()],
    )
    .await?;
    Ok(Json(json!({"ok": true})).into_response())
}

async fn kirim(State(app): S, headers: HeaderMap, body: Bytes) -> R {
    #[derive(serde::Deserialize)]
    struct B {
        #[serde(default, rename = "peristiwa")]
        events: Vec<pusat::Event>,
    }
    let mut db = app.pool.get().await?;
    let Some(device) = auth::device_for_token(&**db, &bearer(&headers)).await else { return Ok(no_device()) };
    if body.len() > MAX_BODY {
        return Ok(jerr(StatusCode::PAYLOAD_TOO_LARGE, "Kiriman terlalu besar."));
    }
    let b = match serde_json::from_slice::<B>(&body) {
        Ok(b) => b,
        Err(e) => {
            eprintln!("kirim {device}: {e}");
            return Ok(jerr(StatusCode::BAD_REQUEST, "Isi kiriman tidak valid."));
        }
    };
    if b.events.len() > 200 {
        return Ok(jerr(StatusCode::PAYLOAD_TOO_LARGE, "Paling banyak 200 peristiwa per kiriman."));
    }
    let now = now_ms();
    let results = match pusat::push(&mut db, &device, b.events, now).await {
        Ok(r) => r,
        Err(pusat::PushError::Db(e)) => return Err(e.into()),
    };
    db.execute("UPDATE devices SET last_sync_at = $1 WHERE id = $2", &[&now, &device]).await?;
    Ok(Json(json!({"hasil": results, "serverTime": now})).into_response())
}

async fn tarik(State(app): S, headers: HeaderMap, Query(q): Query<HashMap<String, String>>) -> R {
    let db = app.pool.get().await?;
    let Some(device) = auth::device_for_token(&**db, &bearer(&headers)).await else { return Ok(no_device()) };
    let since: i64 = q.get("sejak").and_then(|s| s.parse().ok()).unwrap_or(0).max(0);
    let limit: i64 = q.get("batas").and_then(|s| s.parse().ok()).unwrap_or(500).clamp(1, 2000);
    let mut v = pusat::pull(&**db, since, limit).await?;
    v["serverTime"] = json!(now_ms());
    db.execute("UPDATE devices SET last_sync_at = $1 WHERE id = $2", &[&now_ms(), &device]).await?;
    Ok(Json(v).into_response())
}
