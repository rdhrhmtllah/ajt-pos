//! ajt-admin: server pusat AJT POS (Rust + Postgres). Menerima sinkron dari HP kasir dan menyajikan web admin (hanya baca).

mod auth;
mod db;
mod fmt;
mod queries;
mod web;

use deadpool_postgres::{Manager, ManagerConfig, Pool, RecyclingMethod};
use std::io::BufRead;
use std::sync::Arc;

fn usage() -> ! {
    eprintln!(
        "Pemakaian (DATABASE_URL wajib di lingkungan):
  ajt-admin serve [ALAMAT]        default 127.0.0.1:18797; dibuka ke tailnet lewat tailscale serve
  ajt-admin user add NAMA         sandi dibaca dari stdin (minimal 10 karakter)
  ajt-admin user list
  ajt-admin pair-code             buat kode pairing HP (berlaku 10 menit)"
    );
    std::process::exit(2)
}

pub async fn connect(url: &str, max: usize) -> Result<Pool, String> {
    let cfg: tokio_postgres::Config = url.parse().map_err(|e| format!("DATABASE_URL tidak valid: {e}"))?;
    let mgr = Manager::from_config(cfg, tokio_postgres::NoTls, ManagerConfig { recycling_method: RecyclingMethod::Fast });
    let pool = Pool::builder(mgr).max_size(max).build().map_err(|e| e.to_string())?;
    let client = pool.get().await.map_err(|e| format!("tidak bisa terhubung ke database: {e}"))?;
    client.batch_execute(&db::schema_sql()).await.map_err(|e| format!("membuat skema: {e}"))?;
    Ok(pool)
}

#[tokio::main(flavor = "multi_thread", worker_threads = 2)]
async fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let url = std::env::var("DATABASE_URL").unwrap_or_else(|_| {
        eprintln!("DATABASE_URL belum diatur");
        std::process::exit(2)
    });
    let pool = match connect(&url, 4).await {
        Ok(p) => p,
        Err(e) => {
            eprintln!("{e}");
            std::process::exit(1)
        }
    };
    let db = pool.get().await.expect("koneksi database");
    match args.iter().map(String::as_str).collect::<Vec<_>>().as_slice() {
        ["serve"] | ["serve", _] => {
            let addr = args.get(1).cloned().unwrap_or_else(|| "127.0.0.1:18797".into());
            drop(db);
            let app = Arc::new(web::App { pool, env: web::templates() });
            let listener = tokio::net::TcpListener::bind(&addr).await.unwrap_or_else(|e| {
                eprintln!("tidak bisa mendengar di {addr}: {e}");
                std::process::exit(1)
            });
            eprintln!("ajt-admin {} mendengar di {addr}", env!("CARGO_PKG_VERSION"));
            axum::serve(listener, web::router(app))
                .with_graceful_shutdown(async {
                    let _ = tokio::signal::ctrl_c().await;
                })
                .await
                .expect("server berhenti");
        }
        ["user", "add", name] => {
            let mut line = String::new();
            std::io::stdin().lock().read_line(&mut line).ok();
            match auth::set_password(&**db, name, line.trim_end_matches(['\r', '\n'])).await {
                Ok(()) => println!("Pengguna disimpan: {name}"),
                Err(e) => {
                    eprintln!("{e}");
                    std::process::exit(1)
                }
            }
        }
        ["user", "list"] => {
            for u in queries::users(&**db).await.expect("daftar pengguna") {
                println!("{u}");
            }
        }
        ["pair-code"] => {
            let (code, _) = auth::create_pair_code(&**db, "cli").await.expect("kode pairing");
            println!("{code}");
        }
        _ => usage(),
    }
}
