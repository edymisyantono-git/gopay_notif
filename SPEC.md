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
- Ucapan: `TextToSpeech` locale `id-ID`. Contoh: "Pembayaran diterima, tujuh ribu rupiah. Terima kasih."
  Selalu akhiri dengan "Terima kasih." (juga pada versi tanpa nominal).
  Perlu fungsi angka -> kata Indonesia (puluhan, ratusan, ribu, juta; "seribu" bukan "satu ribu";
  "seratus" bukan "satu ratus"). Beri unit test.
- Dedup: notifikasi bisa terkirim ulang (update/grup). Kunci dedup = `sbn.key` + `postTime`
  (atau hash nominal+waktu dalam jendela beberapa detik).
- Log: simpan 50 transaksi terakhir (jam, nominal, nama toko). Room atau file JSON sederhana.
  Layar utama = daftar log + status izin + tombol tes suara.
- Foreground service dengan notifikasi permanen supaya tidak dimatikan sistem.
  `RECEIVE_BOOT_COMPLETED` agar menyala lagi setelah HP restart.
- Volume: putar di stream **media** (`AudioAttributes.USAGE_MEDIA`), bukan stream notifikasi,
  supaya mode senyap/getar tidak membisukan suara. Volume media harus tetap naik.
- Cek ketersediaan suara TTS Indonesia. Kalau tidak ada, arahkan install data suara Google TTS.

## Tahap 2: kirim ke grup WhatsApp (owner, kasir, manager)
Tidak masuk v1. Kerjakan setelah suara + log stabil dan lulus kriteria uji.
- Alur: aplikasi mengirim pesan lewat HTTPS ke gateway WA, gateway meneruskan ke grup.
  Contoh pesan: `Pembayaran QRIS Rp 7.000 di Urban Chickroll, 13:05`.
- WhatsApp tidak punya jalur resmi yang mudah untuk kirim otomatis ke grup. Pilihan:
  gateway tidak resmi (Fonnte, Wablas, dsb.), library self-host (Baileys/whatsapp-web.js),
  atau WA Business API resmi (dukungan grup terbatas, belum diverifikasi kondisi terbarunya).
- Gateway tidak resmi melanggar ketentuan WhatsApp: **pakai nomor khusus (bukan nomor utama)**
  yang dimasukkan ke grup. Nomor itu bisa diblokir sewaktu-waktu.
- Cadangan kalau WA bermasalah: bot Telegram (resmi, gratis, mendukung grup).
- Pengiriman harus asinkron dengan antrean (retry saat offline). Suara di HP kasir tidak boleh
  menunggu internet atau hasil pengiriman.
- Kredensial (token gateway) jangan di-hardcode di APK. Simpan di pengaturan aplikasi, atau
  lewat server perantara milik sendiri. Pakai token yang bisa dicabut.
- Pengaturan di aplikasi: aktif/nonaktif, URL/token gateway, ID grup, format pesan, tombol tes kirim.
- Privasi: nominal dan nama toko dikirim ke pihak ketiga. Putuskan dulu apakah bisa diterima.

## Suara saat layar terkunci
Harus tetap berbunyi saat layar mati/terkunci. Listener dan TTS jalan di service, tidak butuh layar.
- Inisialisasi TextToSpeech sejak service mulai, bukan saat notifikasi datang. Kalau TTS belum siap,
  masukkan ke antrean dan ucapkan begitu `onInit` sukses.
- Foreground service + pengecualian optimasi baterai untuk aplikasi ini **dan** untuk GoPay Merchant
  (kalau GoPay Merchant ditidurkan, notifikasinya sendiri terlambat dan di luar kendali kita).
- Mode Jangan Ganggu bisa memblokir; sebutkan di layar persiapan.

## Kriteria uji (wajib lulus sebelum dipakai kasir)
1. Layar menyala, aplikasi terbuka: bayar Rp1.000, suara keluar dan masuk log.
2. Layar terkunci 1 menit: bayar, suara keluar.
3. Layar terkunci > 30 menit (Doze aktif): bayar, suara keluar.
4. HP mode senyap/getar: bayar, suara tetap keluar (stream media).
5. HP di-restart, tanpa membuka aplikasi: bayar, suara keluar.
6. Notifikasi yang sama tidak diucapkan dua kali.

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
  catat mentahnya di log dan ucapkan "Pembayaran diterima. Terima kasih." tanpa nominal.
- Notifikasi untuk QRIS dinamis / jenis pembayaran lain bisa beda judul. Cek dengan contoh nyata.
