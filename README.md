# GopaySuara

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

`app/src/main/java/id/gopaysuara/`

| File | Isi |
|---|---|
| `Terbilang.kt` | Angka ke kata Indonesia (seribu, sebelas ribu, satu juta dua ratus ribu, ...) |
| `PaymentParser.kt` | Kenali judul notifikasi, ambil nominal dan nama toko; susun kalimat ucapan |
| `PaymentListenerService.kt` | `NotificationListenerService`: filter, dedup, simpan log, ucapkan |
| `Announcer.kt` | TextToSpeech `id-ID` di stream media, antrean sebelum mesin siap, ulangi 2x |
| `PaymentLog.kt` | Riwayat (maks. 500 disimpan, 50 ditampilkan) di file JSON, total hari ini |
| `Prefs.kt` | Pengaturan: sebut nama toko, ulangi 2 kali |
| `Ui.kt` | Layar utama (Compose) dengan palet merah/emas/hitam dari mockup |
| `SetupScreen.kt` | Layar persiapan HP kasir dan pengaturan suara |
| `App.kt`, `MainActivity.kt` | Inisialisasi dan activity |

Unit test: `app/src/test/java/id/gopaysuara/`.

## Catatan teknis

- Tidak ada `BOOT_COMPLETED` receiver: sistem otomatis menyambungkan ulang listener notifikasi
  setelah HP restart, dan `App.onCreate` menyiapkan mesin suara saat itu. Kriteria uji no. 5
  (restart tanpa membuka aplikasi) yang memastikan ini.
- Listener mencoba `startForeground` (ikon "GopaySuara aktif") supaya tidak mudah dimatikan.
  Kalau sistem menolak, listener tetap jalan; cek Logcat bila perlu.
- Dedup memakai kunci notifikasi + waktu notifikasi + teks. Perlu dicek di HP asli bahwa satu
  pembayaran diucapkan tepat sekali (kriteria uji no. 6).
- Ikon aplikasi sementara memakai ikon bawaan Android. Ganti di Android Studio
  (**New > Image Asset**) bila sempat.
