# Panduan Singkat AJT POS (versi 0.7.0)

Aplikasi ini bekerja tanpa internet. Semua data ada di HP toko. Karena itu cadangan sangat penting.

## 1. Pertama kali dipakai
1. Buka aplikasi. Layar "Siapkan toko" muncul.
2. Isi nama pemilik. Buat PIN 6 sampai 12 angka (jangan 123456 atau angka kembar). Ulangi PIN, lalu ketuk "Simpan dan buka kasir".
3. Muncul **kode pemulihan** (contoh: `K7P2-9XMA-4TQ8`). Kode ini **hanya tampil sekali**. Tulis di kertas, centang "Saya sudah mencatat", lalu ketuk Selesai.
4. Tambah barang di menu **Stok** (tombol "+ Barang"), lalu terima barang masuk dari detail barang.

Kasir dan teknisi cukup memilih nama di layar awal. Tidak perlu PIN untuk jual, terima servis, dan barang masuk biasa.

## 2. Simpan PIN dan kode pemulihan, terpisah
- Ingat PIN di kepala. Jangan ditulis di HP atau di dekat kasir.
- Simpan kertas **kode pemulihan** di tempat lain yang aman (lemari pemilik, bukan laci kasir).
- Jangan simpan PIN dan kode di tempat yang sama.
- PIN dipakai untuk: potongan harga, koreksi stok, ubah harga barang, batalkan servis, batalkan nota, melihat modal dan laba.
- Lupa PIN: ketuk "Buka mode pemilik", lalu "Lupa PIN?", isi kode pemulihan dan PIN baru. Kode lama hangus dan kode baru tampil sekali, jadi catat lagi.

## 3. Cadangan rutin
- Buka **Setelan**, ketuk "Cadangkan sekarang". Pilih tempat simpan, isi sandi cadangan (minimal 10 karakter) dan PIN pemilik.
- Lakukan **setiap minggu**, dan setelah hari yang ramai. Aplikasi memberi tanda kuning bila sudah lebih dari 7 hari.
- Salin berkas `.ajt` ke tempat lain (flash disk atau HP lain). Jangan hanya di HP toko.
- Simpan **sandi cadangan** di kertas terpisah. Tanpa sandi, berkas tidak bisa dibuka.

## 4. Memulihkan data di HP baru
1. Pasang aplikasi AJT POS di HP baru. Jangan isi apa pun dulu.
2. Di layar "Siapkan toko", ketuk **Pulihkan cadangan**. Pilih berkas `.ajt`.
3. Isi sandi cadangan. Pada kolom berikutnya isi **PIN pemilik**. Bila PIN lupa, isi **kode pemulihan**.
4. Tunggu sampai selesai, lalu pilih nama petugas. Stok, nota, tiket servis, dan setelan printer kembali. Pasangkan printer di HP baru dan pilih lagi bila diperlukan.
5. Pulihkan hanya di HP yang masih kosong. Data baru yang dibuat setelah cadangan terakhir tidak ikut kembali.

## 5. Membatalkan nota (void)
- Hanya untuk nota **hari yang sama**. Nota hari lain belum bisa dibatalkan.
- Buka **Laporan**, tab **Nota**, ketuk nota yang salah, lalu **Batalkan nota**.
- Isi alasan dan PIN pemilik. Stok barang kembali dan total hari ini otomatis berkurang.
- Nota tetap tersimpan dengan tanda "Dibatalkan" dan tercatat di log.

## 6. Memasukkan banyak barang sekaligus (impor CSV)
Cocok untuk memindahkan daftar barang dan stok awal dari Excel, hanya sekali di awal pemakaian.
1. Buka **Stok**, ketuk **Impor barang dari CSV**, lalu **Unduh templat CSV**. Buka templat di Excel dan isi satu barang per baris:
   nama, kategori, satuan (**pcs** atau **m**), harga jual, modal per satuan, stok awal, stok minimum, barcode (boleh kosong).
   Kabel ditulis per meter, boleh pecahan, contoh `100,5`. Angka boleh memakai titik ribuan, contoh `8.000`.
2. Simpan sebagai **CSV UTF-8** (pemisah koma atau titik koma sama-sama bisa). Maksimal 5.000 baris atau 2 MB.
3. Kembali ke aplikasi, ketuk **Pilih berkas CSV**, lalu pilih berkasnya.
4. Baca **pratinjau**: jumlah barang baru, barang yang sudah ada, dan baris yang salah beserta nomor baris dan alasannya. Baris yang salah dilewati. Perbaiki di Excel dan pilih berkas lagi bila perlu.
5. Untuk barang yang sudah ada, pilih **Lewati** atau **Perbarui harga dan minimum**. Stok awal hanya berlaku untuk barang baru. Stok barang lama diubah lewat Barang masuk atau Opname.
6. Isi **PIN pemilik**, lalu ketuk **Impor**. Semua barang masuk sekaligus. Bila ada kegagalan di tengah, tidak ada yang tersimpan. Hasilnya tercatat di log.

## 7. Menyiapkan printer struk Bluetooth

1. Nyalakan printer thermal ESC/POS Bluetooth Classic dan pasang gulungan kertas. Buka **Pengaturan Bluetooth HP**, lalu pasangkan printer. Bila diminta PIN pairing, biasanya **0000** atau **1234**. Periksa buku petunjuk printer jika keduanya ditolak.
2. Di AJT POS, buka **Setelan > Printer struk**. Bila diminta, izinkan **Perangkat di sekitar** agar AJT POS bisa menggunakan printer yang sudah dipasangkan.
3. Pilih nama printer dan lebar kertas. **58 mm** memakai 32 kolom dan **80 mm** memakai 48 kolom. Aktifkan pemotong otomatis hanya bila printer memilikinya.
4. Ketuk **Cetak tes**. Periksa apakah semua kolom angka tercetak dan kertas dapat disobek atau terpotong dengan benar.
5. Isi nama toko, alamat, telepon, dan catatan kaki sesuai kebutuhan. Untuk mencetak saat bayar, aktifkan **Cetak struk otomatis setelah bayar**, lalu ketuk **Simpan setelan**.

Setelah bayar, lihat **Kembalian** di layar sukses. Ketuk **Cetak struk** jika belum dikirim, lalu **Selesai**. Jika cetak gagal, pembayaran tetap tersimpan. Ketuk **Coba lagi** setelah masalah diperbaiki.

Untuk mencetak ulang, buka **Laporan > Nota**, pilih nota, lalu **Cetak ulang struk**. Hasilnya bertanda **SALINAN**. Nota yang dibatalkan juga bertanda **BATAL**. Di rincian tiket servis, gunakan **Struk penerimaan** atau **Struk pengambilan**.

## Bila ada masalah
- Printer tidak muncul: buka pengaturan Bluetooth HP dan pastikan statusnya sudah terpasang. Periksa bahwa printernya mendukung Bluetooth Classic dan ESC/POS.
- Printer tidak terhubung: dekatkan printer ke HP, cek baterai atau listriknya, dan putuskan sambungan dari HP lain. Buka kembali setelan printer dan jalankan **Cetak tes**.
- Kertas habis atau struk kosong: pasang gulungan dengan sisi thermal menghadap kepala cetak, tutup penutup printer, dan periksa hasilnya sebelum memilih **Coba lagi** atau mencetak salinan. Sebagian printer tidak mengirim status kertas ke HP, jadi periksa lampu indikator dan gulungan jika data sudah dikirim tetapi struk belum keluar.
- Jika pengiriman terputus, lihat apakah struk sudah keluar sebagian atau seluruhnya sebelum memilih cetak salinan.
- Tulisan "Tunggu ... detik": PIN salah beberapa kali. Tunggu hitungan selesai.
- Jangan hapus data aplikasi dan jangan copot aplikasi sebelum membuat cadangan.
- Ganti HP: buat cadangan dulu, baru pindahkan.
