# Handover POS AJT — Pembaruan Ruang Lingkup Versi Pertama

Catatan diskusi 4 Desember 2026. AJT Elektronik Lubuklinggau akan memakai satu aplikasi untuk inventori, kasir toko listrik, dan pelacakan reparasi elektronik. Kasir dan servis punya alur masing-masing dan memakai inventori yang sama. Catatan ini menjadi bahan PRD.

## 1. Inventori bersama

- Catat barang masuk dari pemasok, sisa stok, dan barang yang mulai menipis.
- Catat kabel dalam meter. Jika kabel datang dalam gulungan, masukkan total panjangnya dalam meter.
- Inventori mencatat barang keluar dari penjualan toko dan pemakaian suku cadang pada tiket servis.

## 2. Kasir toko listrik

- Kasir memilih barang dan jumlahnya. Kabel dijual per meter, termasuk pecahan seperti 2,5 meter.
- Sistem otomatis mengurangi stok saat transaksi penjualan selesai.
- Pemilik dapat melihat ringkasan penjualan harian.

## 3. Pelacakan reparasi elektronik

1. **Diterima.** Catat barang, nama, nomor telepon, alamat, dan keluhan pelanggan. Buat nomor servis unik untuk label fisik. Tiket dapat dicari dengan nomor servis atau nama pelanggan.
2. **Dikerjakan.** Teknisi yang tersedia mengambil tiket. Penanggung jawab bisa ditentukan belakangan atau diubah. Teknisi mencatat suku cadang dan jumlahnya saat dipasang.
3. **Menunggu persetujuan.** Bila perlu, catat estimasi dan hubungi pelanggan. Jika pelanggan setuju, catat nominal yang disetujui dan lanjutkan pengerjaan. Jika belum bisa dihubungi, tiket tetap menunggu. Jika pelanggan menolak, tandai batal servis. Pengecekan gratis untuk servis yang batal.
4. **Siap diambil.** Teknisi mengisi harga final agar petugas jaga dapat melihat harga dan status langsung dari tiket.
5. **Sudah diambil.** Petugas mencatat pembayaran jika ada, menyerahkan barang, dan menutup tiket. Pengambilan barang yang batal diservis juga dicatat.

**Usulan pemotongan stok servis:** Saat tiket ditutup, konfirmasi jumlah akhir suku cadang yang terpakai dan kurangi stok sesuai jumlah tersebut. Selama tiket masih terbuka, usulannya adalah menahan jumlah suku cadang yang sudah dicatat agar tidak tersedia untuk transaksi kasir. Mekanisme penahanan stok masih perlu dikonfirmasi.

## Belum diputuskan

- Perlakuan stok jika servis batal setelah suku cadang dipasang.
- Aplikasi kasir saat ini, kendalanya, dan kebutuhan migrasi produk serta stok.
- Metode pembayaran, bukti transaksi, dan perangkat cetak.
- Pengguna, pembagian akses, dan perangkat yang dipakai.
- Garansi, riwayat barang atau pelanggan, detail pencatatan suku cadang, dan laporan tambahan.
