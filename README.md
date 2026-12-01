# GopaySuara

> Di HP aplikasi tampil dengan nama **UChick** (ID aplikasi `id.uchick`).

Aplikasi Android untuk HP kasir: membaca notifikasi **GoPay Merchant**, mengucapkan nominalnya
("Pembayaran diterima, tujuh ribu rupiah. Terima kasih."), dan menyimpan log transaksi.

- Spesifikasi dan keputusan: [SPEC.md](SPEC.md)
- Mockup tampilan: [mockup.html](mockup.html) (buka di browser)

> **Status:** kode v1 sudah ditulis tapi **belum pernah di-compile**. Laptop tempat menulisnya tidak
> punya Android SDK. Logika angka ke kata, parser notifikasi, dan kalimat ucapan sudah diuji
> (48 kasus lulus, dengan prototipe yang sama persis). Kemungkinan ada error compile kecil saat
> pertama dibuka; perbaiki di Android Studio.

## Build pertama (laptop rumah)

1. Install **Android Studio** (versi terbaru; JDK 17 dan Android SDK sudah termasuk).
2. `git clone https://github.com/edymisyantono-git/gopay_notif.git`
3. Android Studio: **File > Open**, pilih folder hasil clone. Tunggu Gradle sync.
   - File `gradlew` / `gradle-wrapper.jar` sengaja belum ada. Android Studio tetap bisa sync dari
     `gradle/wrapper/gradle-wrapper.properties`. Untuk build dari terminal, jalankan sekali
     `gradle wrapper` (atau biarkan Studio membuatnya).
   - Kalau Studio menawarkan upgrade AGP/Kotlin/Compose, boleh diterima.
4. Jalankan unit test: klik kanan `app/src/test` > **Run Tests**, atau `./gradlew test`.
   Semua harus lulus sebelum lanjut.
5. Build APK: **Build > Build App Bundle(s) / APK(s) > Build APK(s)**.
   Hasil: `app/build/outputs/apk/debug/app-debug.apk`.

## Pasang di HP kasir

1. Kirim `app-debug.apk` ke HP (kabel, Drive, atau WhatsApp ke diri sendiri), lalu install.
   Izinkan "Instal dari sumber tidak dikenal" kalau diminta.
2. Buka GopaySuara. Layar **Siapkan HP kasir** muncul dan menuntun semua izin:
   akses notifikasi, setelan terbatas (Android 13+), optimasi baterai (aplikasi ini dan GoPay
   Merchant), izin notifikasi, suara bahasa Indonesia.
3. Tekan **Tes suara** di layar utama.
4. Lakukan pembayaran QRIS kecil (Rp1.000) dan jalankan 6 kriteria uji di [SPEC.md](SPEC.md).

## Setelah pembayaran pertama: kunci nama paket GoPay Merchant

Saat ini aplikasi menerima notifikasi dari aplikasi mana pun yang judulnya cocok
"Pembayaran ... diterima" (WhatsApp dan Telegram dikecualikan). Setelah pembayaran pertama:

1. Android Studio > **Logcat**, filter tag `GopaySuara`. Baris `payment notification pkg=...`
   menampilkan nama paket GoPay Merchant.
2. Isi di `PaymentListenerService.kt`:
   ```kotlin
   val GOPAY_PACKAGES: Set<String> = setOf("<nama.paket.dari.logcat>")
   ```
3. Build dan pasang ulang.

## Struktur kode

`app/src/main/java/id/uchick/`

| File | Isi |
|---|---|
| `Terbilang.kt` | Angka ke kata Indonesia (seribu, sebelas ribu, satu juta dua ratus ribu, ...) |
| `PaymentParser.kt` | Kenali judul notifikasi, ambil nominal dan nama toko; susun kalimat ucapan |
| `PaymentListenerService.kt` | `NotificationListenerService`: filter, dedup, simpan log, ucapkan |
| `Announcer.kt` | TextToSpeech `id-ID` di stream media, antrean sebelum mesin siap, ulangi 2x |
| `PaymentLog.kt` | Riwayat (disimpan ±400 hari, maks. 20.000; 50 ditampilkan) di file JSON, total hari ini |
| `Recap.kt`, `RecapScreen.kt` | Rekap per rentang tanggal (preset + kalender), rincian per hari, tombol Bagikan |
| `Prefs.kt` | Pengaturan: sebut nama toko, ulangi 2 kali |
| `Ui.kt` | Layar utama (Compose) dengan palet merah/emas/hitam dari mockup |
| `SetupScreen.kt` | Layar persiapan HP kasir dan pengaturan suara |
| `App.kt`, `MainActivity.kt` | Inisialisasi dan activity |
| `Menu.kt`, `MenuScreen.kt` | POS: daftar menu (kategori + item, harga, aktif/nonaktif) di `menu.json`, layar Atur menu |
| `Orders.kt` | POS: model pesanan + aturan murni (cocokkan QRIS, nomor antrian harian, ringkasan Tunai/QRIS) |
| `OrderStore.kt`, `Pos.kt` | POS: simpan pesanan di `orders.json`, keranjang, aksi bayar/lunas/batal/status |
| `PosScreen.kt`, `QueueScreen.kt`, `PosUi.kt` | POS: layar Kasir (pesan, bayar, struk) dan Antrian (Antri, Diproses, Siap, Selesai) |
| `Receipt.kt`, `EscPos.kt` | Tata letak struk 58/80 mm (ASCII, kolom kiri/kanan) dan byte ESC/POS |
| `BtPrinter.kt`, `PrinterSettings.kt` | Printer thermal Bluetooth (SPP), pengaturan POS, bagian "Printer struk" di pengaturan |
| `Sync.kt`, `SyncCore.kt`, `MiniJson.kt`, `SyncUi.kt` | Database toko di Pi (`pi/sync/`): HP kasir kirim pembayaran/pesanan, menu dikunci versi, HP owner/manager tarik data; protokol & logika murni diuji di `SyncProtocolTest`/`SyncLogicTest` |

| `Kiosk.kt`, `KioskScreen.kt` | Mode pelanggan (kios): aturan murni (tahap, layar diam / "Masih di sini?", hitung mundur QR, PIN kasir 4 angka, batas salah PIN) dan layar pelanggan (sambutan, menu, bayar QRIS / tunai di kasir); keluar = tekan lama 2 detik nama toko + PIN kasir |
| `Qris.kt` | QRIS statis -> dinamis dengan nominal (TLV EMVCo, tag 54 sebelum 58, CRC16-CCITT-FALSE), validasi untuk pengaturan |
| `QrCode.kt`, `QrView.kt` | Encoder QR Code Model 2 tanpa library (byte mode, level M, versi 1-20, Reed-Solomon, 8 mask) dan gambar Compose Canvas |

Unit test: `app/src/test/java/id/uchick/`. `QrCodeTest` juga menulis PNG ke `app/build/qr-test/` (plus teks harapan `.txt`) untuk diuji baca dengan pembaca QR lain (mis. OpenCV).

Status pesanan baru `MENUNGGU_TUNAI` ("Menunggu bayar tunai"): pesanan dari layar pelanggan yang dibayar tunai di kasir. Versi aplikasi lama membacanya sebagai "Selesai", jadi perbarui juga aplikasi di HP owner.

## Catatan teknis

- Tidak ada `BOOT_COMPLETED` receiver: sistem otomatis menyambungkan ulang listener notifikasi
  setelah HP restart, dan `App.onCreate` menyiapkan mesin suara saat itu. Kriteria uji no. 5
  (restart tanpa membuka aplikasi) yang memastikan ini.
- Listener mencoba `startForeground` (ikon "GopaySuara aktif") supaya tidak mudah dimatikan.
  Kalau sistem menolak, listener tetap jalan; cek Logcat bila perlu.
- Dedup memakai kunci notifikasi + waktu notifikasi + teks. Perlu dicek di HP asli bahwa satu
  pembayaran diucapkan tepat sekali (kriteria uji no. 6).
- Ikon aplikasi: adaptive icon (vektor) untuk Android 8+, PNG untuk Android 6-7 dibuat oleh
  `python -I tools/make_icon.py`.
