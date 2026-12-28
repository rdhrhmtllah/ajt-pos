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
- `tempPrinted = 1` hanya bila struk benar-benar tercetak dengan nomor sementara. Ikut sinkron, jadi cetak ulang dari HP mana pun dan web
  menyebut nomor yang dipegang pelanggan. Bila tercetak saat kiriman sedang berjalan, penandanya menyusul (peristiwa `struk`), dan kiriman
  yang ditolak dikirim ulang sekali sebagai peristiwa offline supaya notanya tidak hilang.
- Pelacakan: web `GET /api/admin/cari-nomor?q=` (PJ-/SV-/S-, semua tanggal, termasuk servis yang sudah diambil); HP di Laporan > Nota dan Servis.
- Tiket lama (`AJT-XXXX-XXXX`, dari aplikasi 0.8.x): nomornya = kodenya.

## Tabrakan (dua HP mengubah data yang sama)

- HP menyimpan bayangan baris resmi terakhir (`SyncShadow`). Saat kirim: kolom yang berubah (`set`) + nilai bayangan (`was`) + `base` rev.
- Server: untuk tiap kolom, bila nilai server sudah berubah oleh pihak lain (≠ `was`) dan ≠ nilai baru → **tabrakan**, peristiwa ditolak
  utuh, HP menerima baris resmi dan menampilkan pemberitahuan. Kolom lain digabung (tidak saling menimpa).
- `Product.averageCost` dihitung ulang server (rata-rata tertimbang) saat stok masuk bertabrakan.
- Penjualan online: server mengunci lalu mengecek stok tersedia (gerak stok − cadangan servis). Kurang → ditolak sebelum struk dicetak.
  Penjualan offline (`offline=true`) diterima walau stok jadi minus, dicatat di `stock_flags` untuk diselesaikan pemilik di web.

## Akun dan hak akses

- Satu akun untuk web dan HP (`users`). Peran (`roles`): Pemilik, Kepala Toko, Kasir, Teknisi, Teknisi + Kasir (satu orang merangkap); bisa diubah/ditambah dari web.
- RBAC: daftar izin per peran. ABAC: kebijakan per peran (diskon maks %, batal hanya hari yang sama, batal hanya milik sendiri,
  HP tertentu, jam kerja).
- Izin dihitung server dari isi perubahan (bukan dari label HP). Peristiwa yang melanggar ditolak.
- HP: login nama + sandi → sesi per HP + izin + kebijakan. Login offline untuk orang yang pernah login online di HP itu, maks 7 hari,
  hak akses terakhir. PIN 6 angka per orang per HP untuk berganti petugas cepat.
- Setelan toko bersama (`StoreProfile`) hanya diubah dari web. Setelan printer tetap per HP (tidak dikirim).
- HP baru: login → data turun dari server. Tidak ada layar "Siapkan toko".

## Kas toko, DP, dan retur

- Satu laci untuk seluruh toko, dipakai bersama oleh semua HP. Hanya cara bayar **Tunai** yang masuk hitungan laci; QRIS dan transfer
  dicatat terpisah.
- `CashEntry` (uang di luar penjualan: MASUK, KELUAR, SETOR, DP, DP_KEMBALI, RETUR, RETUR_SERVIS; positif = masuk), `CashCount`
  (hitungan uang fisik), dan `SaleReturn` (retur per baris nota) hanya bisa ditambah, tidak bisa diubah atau dihapus.
- Saldo laci = hitungan terakhir + semua gerak tunai sesudahnya. Hitungan pertama menjadi modal awal. Rumus HP (`Kas.kt`) dan server
  (`kas.rs`) harus tetap sama.
- Hari tertutup sendiri lewat tengah malam WIB. Hari yang laci-nya belum dihitung berstatus "Belum dihitung"; petugas pertama
  keesokan harinya diminta menghitung di HP. Selisih dicatat atas nama petugas dan dihitung ulang di server, karena nota offline
  bisa datang belakangan.
- DP mengurangi tagihan saat barang diambil. Servis batal atau DP yang melebihi harga: kelebihannya dikembalikan saat barang diambil.
- Retur barang dari HP, paling lama `StoreProfile.returnDays` hari (bawaan 7), alasan wajib, tanpa PIN atasan. Uang kembali mengikuti
  potongan nota. Barang rusak tidak kembali ke stok. Nota yang punya retur tidak bisa dibatalkan. Server menolak retur ganda.
- Retur servis: klaim garansi (tiket baru dengan `warrantyOf`) atau pengembalian uang (alasan wajib, paling banyak sebesar harga).
- Izin baru `kas` dan `retur` diberikan sekali ke semua peran yang boleh jualan, lalu diatur dari web admin.
- Penjualan bersih di laporan = penjualan dikurangi retur pada hari retur terjadi.

## Kabar pelanggan, saran belanja, dan ringkasan harian

- **Kabar pelanggan** (`kabar.rs`, `Kabar.kt`, aturan dan kalimatnya harus sama): servis berstatus Siap diambil ditagih
  untuk dikabari saat siap, lalu lagi setelah 7 dan 30 hari. Pesan dikirim orang dari WhatsApp-nya sendiri lewat tautan
  `wa.me`; WhatsApp tidak memberi tahu apakah pesannya terkirim, jadi orangnya ditanya lalu dicatat sebagai baris
  `AuditEvent` "Pelanggan dikabari: …". Baris itu ikut sinkron, sehingga HP dan web tidak menagih dua kali.
  Pengiriman tanpa disentuh orang perlu WhatsApp Business Platform resmi; belum dibuat.
- **Saran belanja** (`suggest_buy` di `queries.rs`): dibeli bila habis, menipis, atau tinggal cukup 7 hari menurut penjualan
  dan pemakaian servis 30 hari terakhir; jumlahnya cukup untuk 14 hari, paling sedikit dua kali stok minimum. Dikelompokkan
  menurut pemasok pada barang masuk terakhir.
- **Ringkasan harian**: `ajt-admin ringkasan-harian` (hanya membaca, tidak menyentuh skema) dikirim `ops/ringkasan-harian.sh`
  ke HP pemilik pukul 21.30 oleh `ajt-pos-ringkasan.timer`. Bila gagal dibuat, yang terkirim adalah pesan gagal.

## Migrasi

- Server: hanya ADD COLUMN / CREATE ... IF NOT EXISTS + backfill `_rev`. Cadangan pg_dump sebelum deploy. Sinkron lama tetap diterima.
- HP: migrasi Room menambah kolom/tabel. Setelah login pertama: antrean lama dikirim, lalu tarik semua data.

## Aplikasi HP (0.9.0)

- Room tetap dipakai sebagai salinan untuk tampil cepat dan offline. Tabel bantu (dibuat `SyncSchema.install`): `SyncEvent`
  (peristiwa), `SyncOutbox` (kunci baris yang berubah, diisi trigger, kolom `ev`), `SyncShadow` (baris resmi terakhir dari server,
  dasar pembanding tabrakan), `SyncApplying` (penanda saat menulis data server agar tidak tercatat sebagai perubahan HP), `SyncNotice`.
- Setiap tindakan repositori dibungkus `database.event(jenis, akun, penyetuju) { … }`: satu peristiwa = satu transaksi bisnis,
  diterima atau ditolak utuh oleh server.
- Urutan sinkron: kirim semua peristiwa (maks 50 per kiriman; peristiwa yang menyentuh baris sama menunggu kiriman berikut) → terapkan
  baris resmi dari jawaban → tarik semua perubahan sejak posisi terakhir. Baris yang masih punya perubahan HP belum terkirim tidak
  ditimpa, kecuali kolom milik server (`number`). Sinkron yang sedang berjalan tidak pernah dibatalkan.
- Nomor: nota/tiket baru mendapat `tempNumber` S-<kode HP>-NNNN. Kasir menunggu nomor resmi maks 3 detik; bila tidak sempat, peristiwa
  ditandai offline dan struk dicetak "NOTA SEMENTARA". Cetak ulang setelah nomor resmi menampilkan PJ-… dan "Pengganti nota sementara S-…".
  Tidak ada cetak ulang otomatis.
- Ditolak server (stok habis dijual HP lain, harga sudah diubah orang lain, di luar izin): data di HP dikembalikan ke versi server,
  petugas diberi tahu (snackbar + daftar "Ditolak server" di Setelan). Penjualan yang ditolak saat kasir menunggu nomor: keranjang tetap ada.
- Akun: login nama + sandi (sama dengan web admin). Pemeriksa sandi disimpan lokal (PBKDF2) untuk login offline maks 7 hari dengan hak
  terakhir. PIN 6 angka per orang per HP untuk ganti petugas dan persetujuan atasan. Formulir hanya meminta PIN atasan bila akun yang
  bertugas tidak berizin; server memeriksa izin penyetuju.
- Setelan toko bersama (nama, alamat, WA, jam buka, penutup, garansi) datang dari web admin dan dikunci di HP. Printer, kertas, dan
  logo tetap per HP.
- Batas jalur lama: `/api/v1/sync` hanya untuk HP yang terdaftar sebelum data terpusat dipasang dan belum pernah mengirim peristiwa v2
  (selain itu 403). Peristiwa `migrasi` hanya menambah data dari sebelum login pertama di HP itu, maks 7 hari sejak login pertama; HP yang
  terdaftar belakangan butuh akun berizin mengatur akun. Baris di luar itu dilewati, dicatat di log, dan tetap disimpan di HP.
- Migrasi data lama: saat pertama login, antrean lama (0.8.x) dikirim lewat /api/v1/sync, lalu seluruh data lama HP dikirim sebagai
  peristiwa `migrasi` yang hanya menambah baris yang belum ada di server (tidak menimpa, tanpa cek stok). Setelah tarik pertama, data
  yang hanya ada di HP tidak dihapus; HP memberi tahu jumlahnya.
- Cadangan/pulihkan lokal dan PIN pemilik disembunyikan saat memakai server pusat (cadangan harian di server). Lingkungan uji tanpa
  server tetap memakai alur lama.
- Uji: `SyncEngineTest` (dua klien Robolectric dengan mesin sinkron sungguhan terhadap server uji; dilewati tanpa `AJT_UJI_SERVER`),
  `tools/uji_data_terpusat.py` (server, 37 pemeriksaan).
- Urutan rilis: server (v2 + migrasi DB) harus dipasang di produksi sebelum APK 0.9.0 diterbitkan; APK 0.9.0 tidak bisa login ke server lama.

## Web admin dari internet (pos.ajt.my.id)

- Permintaan dianggap publik kecuali Host `*.ts.net`/localhost tanpa header Cloudflare (`dua_langkah::is_public`). Jangan ubah Host di tunnel.
- Publik: dua langkah (TOTP) wajib, sesi 12 jam, cookie Secure, sandi salah 5x per akun atau 10x per IP dikunci 15 menit. Kunci publik terpisah
  dari login HP dan Tailscale. Kode authenticator dan kode cadangan hanya sekali pakai.
- Mengaktifkan, mematikan, dan mereset dua langkah hanya lewat Tailscale. Ganti sandi mengeluarkan sesi web lain.
- Urutan pasang: server produksi, aktifkan dua langkah tiap akun lewat Tailscale, baru buka path panel di tunnel
  (`^/(api/|assets/|$)`; sebelumnya hanya `^/api/v1/`). Uji: `tools/uji_login_publik.py` dengan server uji.
