# Data terpusat AJT POS (rancangan kerja)

Keputusan Tuan 2026-12-27 15:29 dan 15:34 WIB (lewat Joko, tugas T16).

## Prinsip

- Server Postgres sumber kebenaran. HP menyimpan salinan untuk tampil cepat dan offline.
- HP mencatat setiap tindakan sebagai **peristiwa** (event) di antrean lokal: satu peristiwa = satu transaksi bisnis
  (jual, batal nota, stok masuk, tiket baru, ubah tahap, ubah barang, ...). Peristiwa punya ID unik (UUID), jadi kirim ulang aman.
- Server menerapkan peristiwa satu per satu dalam transaksi berkunci (advisory lock), mengecek hak akses (RBAC + ABAC),
  versi data (tabrakan), dan stok; menerbitkan nomor; lalu menjawab per peristiwa: diterima atau ditolak + alasan + isi baris resmi.
- Semua HP menarik perubahan sejak `_rev` terakhir. `_rev` dari satu sequence global; ditulis oleh trigger Postgres, jadi
  semua jalur penulisan (sinkron lama 0.8.x, sinkron baru, web admin) tercatat. Hapus dicatat di `tombstones`.
  Semua penulis memegang `pg_advisory_xact_lock(AJT_LOCK)` sehingga urutan `_rev` = urutan commit (penarik tidak melompati data).

## Nomor

- Nota `PJ-YYMM-NNNN` (urutan per bulan dari `createdAt` WIB), servis `SV-NNNNN` (terus naik). Diterbitkan trigger
  BEFORE INSERT dari tabel `counters` (UPDATE ... RETURNING, terkunci baris) + indeks UNIQUE. Tidak mungkin kembar.
- HP offline: nomor sementara `S-<kode HP>-<urut>` (kode HP 2 huruf dari server saat terdaftar; urut lokal tidak pernah reset).
  Disimpan permanen di `tempNumber`. Struk offline: "NOTA SEMENTARA". Cetak ulang setelah final: nomor PJ + "Pengganti nota sementara S-..".
- Tiket lama (`AJT-XXXX-XXXX`, dari aplikasi 0.8.x): nomornya = kodenya.

## Tabrakan (dua HP mengubah data yang sama)

- HP menyimpan bayangan baris resmi terakhir (`SyncShadow`). Saat kirim: kolom yang berubah (`set`) + nilai bayangan (`was`) + `base` rev.
- Server: untuk tiap kolom, bila nilai server sudah berubah oleh pihak lain (≠ `was`) dan ≠ nilai baru → **tabrakan**, peristiwa ditolak
  utuh, HP menerima baris resmi dan menampilkan pemberitahuan. Kolom lain digabung (tidak saling menimpa).
- `Product.averageCost` dihitung ulang server (rata-rata tertimbang) saat stok masuk bertabrakan.
- Penjualan online: server mengunci lalu mengecek stok tersedia (gerak stok − cadangan servis). Kurang → ditolak sebelum struk dicetak.
  Penjualan offline (`offline=true`) diterima walau stok jadi minus, dicatat di `stock_flags` untuk diselesaikan pemilik di web.

## Akun dan hak akses

- Satu akun untuk web dan HP (`users`). Peran (`roles`): Pemilik, Kepala Toko, Kasir, Teknisi; bisa diubah/ditambah dari web.
- RBAC: daftar izin per peran. ABAC: kebijakan per peran (diskon maks %, batal hanya hari yang sama, batal hanya milik sendiri,
  HP tertentu, jam kerja).
- Izin dihitung server dari isi perubahan (bukan dari label HP). Peristiwa yang melanggar ditolak.
- HP: login nama + sandi → sesi per HP + izin + kebijakan. Login offline untuk orang yang pernah login online di HP itu, maks 7 hari,
  hak akses terakhir. PIN 6 angka per orang per HP untuk berganti petugas cepat.
- Setelan toko bersama (`StoreProfile`) hanya diubah dari web. Setelan printer tetap per HP (tidak dikirim).
- HP baru: login → data turun dari server. Tidak ada layar "Siapkan toko".

## Migrasi

- Server: hanya ADD COLUMN / CREATE ... IF NOT EXISTS + backfill `_rev`. Cadangan pg_dump sebelum deploy. Sinkron lama tetap diterima.
- HP: migrasi Room menambah kolom/tabel. Setelah login pertama: antrean lama dikirim, lalu tarik semua data.
