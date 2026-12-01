# Setup Raspberry Pi: WAHA + Tailscale (tahap 2)

Tujuan: HP kasir di toko mengirim pesan pembayaran ke grup WhatsApp (owner, kasir, manager)
lewat WAHA di Raspberry Pi di rumah. HP kasir menjangkau Pi lewat Tailscale.

```
HP kasir (toko) --Tailscale--> Raspberry Pi (rumah): WAHA --> grup WA
```

Langkah ini disusun dari dokumentasi resmi WAHA (dicek 2026-12-01). Bagian bertanda
**[cek docs]** belum terverifikasi; lihat https://waha.devlike.pro saat mengerjakannya.

## Yang perlu disiapkan

- Raspberry Pi 4/5, RAM >= 2 GB, **Raspberry Pi OS 64-bit**. Cek: `uname -m` harus `aarch64`.
- SSD USB atau kartu SD berkualitas; kalau bisa UPS kecil.
- **Nomor WhatsApp khusus** untuk bot (bukan nomor pribadi), di HP yang bisa scan QR.
- Akun Tailscale (gratis), login dengan Google/Microsoft/GitHub.

## 1. Docker

```bash
curl -fsSL https://get.docker.com | sh
sudo usermod -aG docker $USER
# logout lalu login lagi, kemudian cek:
docker run --rm hello-world
```

## 2. Tailscale di Pi

```bash
curl -fsSL https://tailscale.com/install.sh | sh
sudo tailscale up          # buka link yang muncul, login
tailscale ip -4            # catat IP ini, contoh 100.x.y.z
```

Pasang juga aplikasi **Tailscale** di laptop (untuk membuka dashboard) dan nanti di HP kasir,
login dengan akun yang sama.

## 3. Jalankan WAHA

Salin folder `pi/` ini ke Pi (atau `git clone` repo lalu `cd gopay_notif/pi`).

```bash
# Buat .env berisi API key dan password dashboard acak
docker run --rm -v "$(pwd)":/app/env devlikeapro/waha:noweb-arm init-waha /app/env

# Pakai engine NOWEB
echo "WHATSAPP_DEFAULT_ENGINE=NOWEB" >> .env

cat .env                   # CATAT WAHA_API_KEY (bentuk asli, bukan hash) dan password dashboard
docker compose up -d
docker compose logs -f     # Ctrl+C untuk keluar
```

Jangan commit `.env` ke git (sudah ada di `.gitignore`).

Cek dari laptop yang sudah login Tailscale: buka `http://<ip-tailscale-pi>:3000/dashboard`.

## 4. Tautkan nomor bot

1. Di dashboard, buat/start sesi `default`.
   - Aktifkan **Store** untuk NOWEB, supaya daftar grup bisa dibaca. **[cek docs]** Di konfigurasi
     sesi kira-kira `{"noweb": {"store": {"enabled": true, "fullSync": false}}}`.
2. Tunggu status `SCAN_QR`, klik ikon kamera.
3. Di HP nomor bot: WhatsApp > **Perangkat tertaut** > Tautkan perangkat > scan QR.
4. Status menjadi `WORKING`.

## 5. Grup WhatsApp

1. Masukkan nomor bot ke grup owner, kasir, manager.
2. Minta owner, kasir, manager **menyimpan nomor bot sebagai kontak** (mengurangi risiko blokir).
3. Cari ID grup (ganti `KEY` dan IP):

```bash
curl -s -H "X-Api-Key: KEY" "http://100.x.y.z:3000/api/default/groups?exclude=participants"
```

Cari nama grup, catat `id` yang berakhiran `@g.us`.

## 6. Tes kirim

```bash
curl -s -X POST "http://100.x.y.z:3000/api/sendText" \
  -H "X-Api-Key: KEY" -H "Content-Type: application/json" \
  -d '{"session":"default","chatId":"ID_GRUP@g.us","text":"Tes GopaySuara: Pembayaran QRIS Rp 1.000"}'
```

Pesan harus muncul di grup.

## 7. Kunci khusus untuk HP kasir

Jangan pasang admin key di APK. Buat kunci yang hanya boleh mengirim di sesi `default` lewat
Keys API (`POST /api/keys`). **[cek docs]** Format body ada di
https://waha.devlike.pro/docs/how-to/security/. Kunci ini yang nanti diisi di aplikasi.

## 8. HP kasir

1. Pasang **Tailscale** di HP kasir, login akun yang sama.
2. Pengaturan Android > VPN > Tailscale > aktifkan **VPN selalu aktif**; matikan optimasi baterai Tailscale.
3. Cek dari browser HP kasir: `http://100.x.y.z:3000/ping` harus menjawab.

## Perawatan

- Update WAHA: `docker compose pull && docker compose up -d`.
- Backup folder `sessions/` supaya tidak perlu scan QR ulang.
- Kalau muncul error 463/475 atau tanda dibatasi: kurangi frekuensi pesan, **jangan** tautkan ulang nomor.
- Opsional: batasi port 3000 hanya dari Tailscale:
  ```bash
  sudo ufw allow in on tailscale0 to any port 3000
  sudo ufw deny 3000
  ```
  **[cek docs]** Docker bisa melewati aturan ufw untuk port yang dipublikasikan; kalau perlu,
  ganti `ports` di compose menjadi `"<ip-tailscale-pi>:3000:3000"`.
