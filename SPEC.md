# GopaySuara - spesifikasi (catatan serah-terima)

Aplikasi Android terpisah untuk HP kasir toko: menangkap notifikasi **GoPay Merchant**,
mengucapkan nominalnya dengan suara, dan menampilkan log beberapa transaksi terakhir.
Status: belum dibuat. Hanya spesifikasi. Dilanjutkan di laptop pribadi.

## Keputusan yang sudah diambil
- Pendekatan: baca notifikasi HP (bukan Midtrans/GoBiz API). Tidak ada server, tidak ada akun baru.
- Semua pemrosesan di HP, tidak ada data keluar. Hanya notifikasi dari paket GoPay Merchant yang diproses.
- Fitur v1: baca notifikasi -> ucapkan nominal (TTS bahasa Indonesia) -> daftar log transaksi terakhir.
- Aplikasi terpisah dari project PPE.

## Contoh notifikasi asli (lihat contoh-notifikasi.png)
- Judul: `Pembayaran QRIS statis diterima`
- Isi: `Rp 7.000 di Urban Chickroll.`
- Nama paket aplikasi belum diketahui. Cara mencarinya: pada notifikasi pertama, log `sbn.packageName`
  di `onNotificationPosted`, lalu hardcode nilainya. Bisa juga cocokkan judul sebagai cadangan.

## Rancangan teknis
- Kotlin, minSdk 26, targetSdk 34.
- `NotificationListenerService` untuk menerima notifikasi (user memberi izin sekali di
  Pengaturan > Akses notifikasi).
- Filter: paket == GoPay Merchant DAN judul mengandung "Pembayaran" dan "diterima".
- Parse isi dengan regex, contoh: `Rp\s?([\d.]+)\s+di\s+(.+?)\.?$`
  Nominal: buang titik ribuan, lalu parse ke Long.
- Ucapan: `TextToSpeech` locale `id-ID`. Contoh: "Pembayaran diterima, tujuh ribu rupiah".
  Perlu fungsi angka -> kata Indonesia (puluhan, ratusan, ribu, juta; "seribu" bukan "satu ribu";
  "seratus" bukan "satu ratus"). Beri unit test.
- Dedup: notifikasi bisa terkirim ulang (update/grup). Kunci dedup = `sbn.key` + `postTime`
  (atau hash nominal+waktu dalam jendela beberapa detik).
- Log: simpan 50 transaksi terakhir (jam, nominal, nama toko). Room atau file JSON sederhana.
  Layar utama = daftar log + status izin + tombol tes suara.
- Foreground service dengan notifikasi permanen supaya tidak dimatikan sistem.
  `RECEIVE_BOOT_COMPLETED` agar menyala lagi setelah HP restart.
- Volume: pakai `AudioAttributes.USAGE_ASSISTANCE_SONIFICATION` / stream media supaya terdengar jelas.
- Cek ketersediaan suara TTS Indonesia. Kalau tidak ada, arahkan install data suara Google TTS.

## Catatan pemasangan di HP kasir
- Disebar sebagai APK (sideload), bukan Play Store.
- Android 13+: izin akses notifikasi untuk aplikasi sideload perlu "Izinkan setelan terbatas"
  (Info aplikasi > menu titik tiga).
- Matikan optimasi baterai untuk aplikasi ini. Xiaomi/Oppo/Vivo/Samsung kadang perlu autostart.
- Tes dulu: kirim pembayaran kecil dan pastikan suara keluar saat layar mati/terkunci.

## Toolchain (yang belum ada di PC kantor)
- JDK 17, Android Studio (sudah termasuk SDK), atau command-line tools + platform 34.
- Di laptop pribadi, paling mudah: install Android Studio, buat project Empty Activity (Kotlin).

## Risiko
- Teks notifikasi bisa berubah saat GoPay Merchant diperbarui. Jangan crash kalau regex gagal:
  catat mentahnya di log dan ucapkan "Pembayaran diterima" tanpa nominal.
- Notifikasi untuk QRIS dinamis / jenis pembayaran lain bisa beda judul. Cek dengan contoh nyata.
