//! ajt-admin: server pusat AJT POS (Rust + Postgres). Menerima sinkron dari HP kasir dan menyajikan web admin (hanya baca):
//! aplikasi Svelte dari AJT_WEB_DIR dan API JSON /api/admin/*.

mod akses;
mod api;
mod api_akses;
mod auth;
mod db;
mod dua_langkah;
mod fmt;
mod hp;
mod harian;
mod kabar;
mod kas;
mod pusat;
mod queries;
mod web;

use deadpool_postgres::{Manager, ManagerConfig, Pool, RecyclingMethod};
use std::io::BufRead;
use std::sync::Arc;

fn usage() -> ! {
    eprintln!(
        "Pemakaian (DATABASE_URL wajib di lingkungan):
  ajt-admin serve [ALAMAT]        default 127.0.0.1:18797; dibuka ke tailnet lewat tailscale serve
                                  AJT_WEB_DIR = folder hasil build web admin (bawaan: ../web dari bin/)
                                  AJT_APK_DIR = folder APK pembaruan HP (bawaan: ../apk dari bin/)
                                  AJT_ENROLL_KEY_FILE = kunci pendaftaran otomatis HP (bawaan: ~/.config/ajt-pos-admin/enroll.key)
  ajt-admin user add NAMA         sandi dibaca dari stdin (minimal 10 karakter)
  ajt-admin user list
  ajt-admin ringkasan-harian      cetak ringkasan toko hari ini (dikirim ke HP pemilik oleh timer)
  ajt-admin pair-code             buat kode pairing HP (berlaku 10 menit)"
    );
    std::process::exit(2)
}

pub async fn connect(url: &str, max: usize, prepare: bool) -> Result<Pool, String> {
    let cfg: tokio_postgres::Config = url.parse().map_err(|e| format!("DATABASE_URL tidak valid: {e}"))?;
    let mgr = Manager::from_config(cfg, tokio_postgres::NoTls, ManagerConfig { recycling_method: RecyclingMethod::Fast });
    let pool = Pool::builder(mgr).max_size(max).build().map_err(|e| e.to_string())?;
    let client = pool.get().await.map_err(|e| format!("tidak bisa terhubung ke database: {e}"))?;
    if !prepare {
        return Ok(pool);
    }
    client.batch_execute(&db::schema_sql()).await.map_err(|e| format!("membuat skema: {e:?}"))?;
    client.batch_execute(akses::SCHEMA).await.map_err(|e| format!("skema akun: {e:?}"))?;
    client.batch_execute(dua_langkah::SCHEMA).await.map_err(|e| format!("skema dua langkah: {e:?}"))?;
    client.batch_execute(&pusat::schema_sql()).await.map_err(|e| format!("skema data terpusat: {e:?}"))?;
    client.batch_execute(&pusat::backfill_rev_sql()).await.map_err(|e| format!("isi versi baris: {e:?}"))?;
    client.batch_execute(pusat::BACKFILL).await.map_err(|e| format!("isi nomor dan setelan toko: {e:?}"))?;
    akses::refresh_directory(&**client).await.map_err(|e| format!("daftar petugas: {e:?}"))?;
    Ok(pool)
}

#[tokio::main(flavor = "multi_thread", worker_threads = 2)]
async fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let url = std::env::var("DATABASE_URL").unwrap_or_else(|_| {
        eprintln!("DATABASE_URL belum diatur");
        std::process::exit(2)
    });
    // Ringkasan hanya membaca, jadi tidak menyentuh skema yang sedang dipakai server.
    let pool = match connect(&url, 4, args.first().map(String::as_str) != Some("ringkasan-harian")).await {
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
            let web_dir = std::env::var_os("AJT_WEB_DIR").map(std::path::PathBuf::from).unwrap_or_else(|| {
                // Bawaan: folder web/ di samping folder bin/ (mis. ~/services/ajt-pos-admin/web).
                std::env::current_exe().ok().and_then(|e| e.parent()?.parent().map(|d| d.join("web"))).unwrap_or_else(|| "web".into())
            });
            // APK terbaru untuk pembaruan aplikasi HP: folder apk/ di samping web/ (diisi oleh terbitkan-apk.sh).
            let apk_dir = std::env::var_os("AJT_APK_DIR")
                .map(std::path::PathBuf::from)
                .unwrap_or_else(|| web_dir.parent().map(|d| d.join("apk")).unwrap_or_else(|| "apk".into()));
            eprintln!("aplikasi web dari {}, APK dari {}", web_dir.display(), apk_dir.display());
            // Kunci pendaftaran otomatis HP: satu baris di AJT_ENROLL_KEY_FILE (bawaan ~/.config/ajt-pos-admin/enroll.key).
            let key_file = std::env::var_os("AJT_ENROLL_KEY_FILE").map(std::path::PathBuf::from).unwrap_or_else(|| {
                std::path::PathBuf::from(std::env::var("HOME").unwrap_or_default()).join(".config/ajt-pos-admin/enroll.key")
            });
            let enroll_key = std::fs::read_to_string(&key_file).map(|s| s.trim().to_string()).unwrap_or_default();
            eprintln!("pendaftaran otomatis HP: {}", if enroll_key.is_empty() { "mati" } else { "aktif" });
            let app = Arc::new(web::App { pool, web_dir, apk_dir, enroll_key });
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
        ["ringkasan-harian"] => match harian::text(&**db, auth::now_ms()).await {
            Ok(t) => println!("{t}"),
            Err(e) => {
                eprintln!("ringkasan gagal: {e}");
                std::process::exit(1)
            }
        },
        ["pair-code"] => {
            let (code, _) = auth::create_pair_code(&**db, "cli").await.expect("kode pairing");
            println!("{code}");
        }
        _ => usage(),
    }
}
