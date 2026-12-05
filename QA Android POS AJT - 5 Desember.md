# Serah terima QA Android POS AJT · 5 Desember 2026

**Status rilis tertahan.** Sumber aplikasi versi 0.3.0 (kode 3, Room v2) tersedia di workspace asli. Tiga uji SQL host lulus. Kompilasi Kotlin/KSP, validasi skema oleh Room di Android, instrumentasi, dan interaksi UI versi ini masih menunggu kapasitas mesin. APK lama di `app/build/outputs/apk/debug/app-debug.apk` bertanggal 5 Desember pukul 07.45 dan berasal dari pekerjaan sebelumnya.

## Perubahan yang perlu diperiksa

| Lokasi | Perilaku |
|---|---|
| `app/src/main/java/id/ajtelektronik/pos/StoreDatabase.kt`, `Repair.kt` | Migrasi aditif 1 → 2 menambahkan tiket, part, dan penghitung percobaan PIN. Perhitungan stok menampilkan fisik dan tersedia. |
| `StoreRepository.kt`, `MainActivity.kt`, `CashierScreen.kt`, `StoreApp.kt` di paket yang sama | Reservasi membatasi penjualan dan koreksi fisik. Transaksi penjualan, penerimaan dan koreksi memiliki ID operasi untuk percobaan ulang. Stok masuk dan harga modal tetap berdasarkan stok fisik. Lima kesalahan PIN berturut-turut memicu jeda yang tersimpan. |
| `RepairRepository.kt`, `RepairScreen.kt` | Penerimaan dengan nomor label, pencarian, lima tahap, teknisi yang bisa diubah, estimasi dan persetujuan, harga final, pengambilan dan kembalian. Setiap perubahan diminta dengan PIN pemilik. |
| `OperationalBackup.kt`, `BackupControl.kt` | Dari Log, pemilik dapat menyimpan cadangan terenkripsi dengan sandi terpisah. Dari layar pengaturan awal, pulihkan ke basis data kosong lalu masuk dengan PIN asal. Arsip memuat inventori, mutasi, penerimaan, nota/baris, audit, tiket dan part. Batas berkas sekitar 32 MiB. |
| `gradle.properties`, `app/build.gradle.kts` | Satu worker, heap Gradle 512 MiB, Kotlin dalam proses, runner instrumentasi dan aset skema v1. |

**Asumsi operasional.** Satu perangkat offline, satu pemilik dengan PIN, pembayaran tunai, waktu laporan Asia/Jakarta. Teknisi dicatat sebagai nama penanggung jawab. Penjualan harian menghitung penjualan toko. Tagihan, uang diterima dan kembalian servis tersedia pada tiket. Tidak ditemukan konfigurasi sinkronisasi atau kebutuhan beberapa perangkat dalam proyek.

**Aturan pembatalan.** Operator wajib mengisi jumlah terpakai setiap part, termasuk angka nol. Sisa yang kembali layak jual ditampilkan sebelum konfirmasi dan segera tersedia lagi. Bagian terpakai tetap ditahan hingga pengambilan. Penutupan menyimpan pengambilan, pembayaran, mutasi, pelepasan reservasi, dan audit dalam satu transaksi. Biaya servis batal dan uang masuk harus nol. Untuk servis biasa, jumlah akhir part masih bisa dikoreksi sebelum pengambilan.

## Bukti yang sudah tersedia

Dari akar repo, `python -B tests/test_room_sql.py -v` menghasilkan **3/3 lulus**. Fixture sintetis memakai skema v1 yang diekspor proyek, SQL migrasi pada sumber Kotlin, dan dua kueri inventori produksi. Uji membandingkan isi ketujuh tabel v1 sebelum/sesudah migrasi, memeriksa kunci asing dan duplikasi, serta menghitung saldo dua tiket dan pembatalan parsial. Hasil ini mencakup SQL SQLite host.

RAM bebas terukur sekitar 0,90–1,76 GiB selama pekerjaan. Sampel akhir 1,63 GiB dengan CPU 48%, C bebas 18,64 GiB dan D bebas 198,98 GiB. Pekerjaan menggunakan fixture memori, tanpa perangkat toko atau proses Gradle/emulator.

## Verifikasi berikutnya

Ketika headroom memadai, gunakan JBR Android Studio dan SDK lokal dengan cache yang ada. Dari PowerShell di akar proyek:

```powershell
$env:JAVA_HOME = "$env:ProgramFiles\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
.\gradlew.bat --offline --no-daemon --max-workers=1 :app:testDebugUnitTest :app:assembleDebug
```

Periksa skema keluaran KSP `app/schemas/id.ajtelektronik.pos.StoreDatabase/2.json` dan hasil unit test di `app/build/test-results/testDebugUnitTest/`. Saat perangkat QA kosong tersedia dan ruang mencukupi, jalankan terpisah `.\gradlew.bat --offline --no-daemon --max-workers=1 :app:connectedDebugAndroidTest`. Runner AndroidX Test mungkin perlu disediakan di cache. Pertahankan 10 GiB bebas pada C.

Lima pengujian dalam `app/src/androidTest/java/id/ajtelektronik/pos/OperationsTest.kt` mencakup migrasi aktual, balapan kasir, gagal-PIN, rollback kegagalan tutup, percobaan ulang, persetujuan dan pemulihan cadangan autentik/rusak. Bukti eksekusi Android untuk kelimanya masih diperlukan.

Untuk QA UI, terima kabel 10 m dan buat nota 2,5 m. Reservasikan 3 m pada tiket, pastikan kasir hanya menawarkan 4,5 m. Catat estimasi lalu batalkan dengan 1 m terpakai dan 2 m kembali. Sebelum diambil, stok fisik harus 7,5 m dan tersedia 6,5 m. Setelah pengambilan gratis, keduanya 6,5 m. Buka ulang aplikasi, periksa log, pulihkan cadangan ke instalasi QA kosong, dan cocokkan stok, nota, PIN, serta status tiket. Ulangi jalur persetujuan sampai pengambilan berbayar. Verifikasi label, keyboard, dan keterjangkauan tombol pada layar kecil.

Sumber lokal awal, preview dan APK lama tetap berada di workspace. Tidak ada rilis bertanda tangan, instalasi perangkat, push atau publikasi dari pekerjaan ini.

