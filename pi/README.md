# Raspberry Pi: ntfy + WAHA + Tailscale

Pi di rumah menjalankan dua layanan untuk GopaySuara:

| Layanan | Fungsi | Alamat |
|---|---|---|
| **ntfy** | Perantara pembayaran dari HP GoPay ke HP speaker (pengganti ntfy.sh publik). Pesan dienkripsi aplikasi, Pi hanya melihat teks acak. | `127.0.0.1:2586`, publik lewat **Tailscale Funnel** `https://<pi>.<tailnet>.ts.net` |
| **WAHA** | Tahap 2: kirim pembayaran ke grup WhatsApp (owner, kasir, manager). | port `3100` (port 3000 dipakai dashboard lain di Pi ini), dikunci `WAHA_API_KEY` |

```
HP GoPay --HTTPS--> Funnel --> ntfy (Pi) --HTTPS--> HP speaker (mis. Galaxy J2 Prime)
HP GoPay --Tailscale--> WAHA (Pi) --> grup WhatsApp               (tahap 2)
```

Dipasang 2026-12-01 di Raspberry Pi 5, Debian 13 (trixie) arm64, Docker 29, Tailscale 1.104.

## 1. Docker dan Tailscale

```bash
curl -fsSL https://get.docker.com -o /tmp/get-docker.sh && sudo sh /tmp/get-docker.sh
sudo usermod -aG docker $USER            # logout lalu login lagi
curl -fsSL https://tailscale.com/install.sh -o /tmp/ts.sh && sudo sh /tmp/ts.sh
sudo tailscale up --hostname=raspberrypi # buka link yang muncul, login
```

## 2. Jalankan layanan

Salin folder ini ke Pi sebagai `~/gopaysuara`, lalu:

```bash
cd ~/gopaysuara
mkdir -p ntfy/data waha/sessions envgen

# Rahasia WAHA (API key, password dashboard). Jangan commit waha.env.
sudo docker run --rm -v "$PWD/envgen":/app/env devlikeapro/waha:noweb-arm init-waha /app/env
sudo cp envgen/.env waha.env && sudo chown $USER waha.env && chmod 600 waha.env && sudo rm -rf envgen
# File hasil init sudah punya baris WHATSAPP_DEFAULT_ENGINE: ganti, jangan ditambah di bawahnya.
sed -i '/^WHATSAPP_DEFAULT_ENGINE=/d' waha.env && echo WHATSAPP_DEFAULT_ENGINE=NOWEB >> waha.env

docker compose up -d
docker exec ntfy ntfy access everyone 'gopaysuara-*' rw   # hanya topik GopaySuara yang boleh
```

Cek:

```bash
curl -s http://127.0.0.1:2586/v1/health                              # {"healthy":true}
curl -s -o /dev/null -w '%{http_code}\n' -d x http://127.0.0.1:2586/topik-lain    # 403
curl -s http://127.0.0.1:3100/ping                                   # {"message":"pong"}
```

## 3. Alamat publik ntfy (Tailscale Funnel)

HP speaker (Android 6) tidak bisa memakai Tailscale, jadi ntfy dibuka lewat Funnel. Sertifikatnya
Let's Encrypt, yang dikenali aplikasi juga di Android lama (ISRG Root X1 dibundel).

```bash
sudo tailscale funnel --bg 2586     # pertama kali: buka link yang muncul untuk mengizinkan Funnel
tailscale funnel status             # menampilkan https://raspberrypi.<tailnet>.ts.net
```

Di aplikasi pada **kedua** HP: ⚙ > Peran HP ini > Server perantara = alamat https itu.

## 4. WhatsApp (tahap 2)

Butuh **nomor WhatsApp khusus** (bukan nomor pribadi) di HP yang bisa scan QR.

1. Buka `http://<ip-tailscale-pi>:3100/dashboard` (user/password ada di `waha.env`).
2. Start sesi `default`. Untuk NOWEB aktifkan store supaya daftar grup bisa dibaca:
   `{"noweb": {"store": {"enabled": true, "fullSync": false}}}`.
3. Scan QR dari WhatsApp > Perangkat tertaut di HP nomor bot.
4. Masukkan nomor bot ke grup; minta semua anggota menyimpan nomornya sebagai kontak (mengurangi risiko blokir).
5. ID grup: `curl -H "X-Api-Key: KEY" "http://<pi>:3100/api/default/groups?exclude=participants"`.
6. Tes: `curl -X POST http://<pi>:3100/api/sendText -H "X-Api-Key: KEY" -H 'Content-Type: application/json' -d '{"session":"default","chatId":"ID@g.us","text":"Tes GopaySuara"}'`.

Penautan tanpa QR: `POST /api/default/auth/request-code {"phoneNumber":"62..."}` lalu masukkan kode
8 huruf di WhatsApp > Perangkat tertaut > Tautkan dengan nomor telepon. Kode hanya berlaku ±2 menit;
kalau kedaluwarsa sesi jadi FAILED ("Connection Failure"): hapus sesi (`DELETE /api/sessions/default`) dan buat ulang.

### Jembatan WhatsApp (`wa-bridge/`)

Aplikasi **tidak** memanggil WAHA langsung (WAHA tidak dibuka ke internet). Jembatan kecil di Pi
mendengarkan topik ntfy yang sama dengan HP speaker, membuka enkripsinya dengan kode pasangan, lalu
mengirim ke grup lewat WAHA di dalam Pi. Aturan anti-blokir ada di `bridge.py` (gabung pembayaran
berdekatan, jeda minimal 60 detik, maks 30 pesan/jam, ringkasan untuk yang tertunda, berhenti 30 menit
kalau WhatsApp membatasi).

```bash
sudo apt install -y python3-cryptography
cp wa-bridge/bridge.env.example wa-bridge/bridge.env && chmod 600 wa-bridge/bridge.env  # isi PAIR_CODE, GROUP_ID
python3 wa-bridge/bridge.py --selftest
sudo cp wa-bridge/uchick-wa-bridge.service /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now uchick-wa-bridge
journalctl -u uchick-wa-bridge -f
```

Uji tanpa mengirim ke WhatsApp: jalankan dengan `DRY_RUN=1`. HP GoPay **harus** memakai server
perantara Pi (bukan ntfy.sh) supaya jembatan menerima pembayaran.

## 5. Database toko (`sync/`): HP kasir + HP owner/manager

Server kecil (Python stdlib + SQLite) yang menyimpan pembayaran GoPay, pesanan kasir, dan menu.
HP kasir mengirim data; HP owner/manager di luar toko menariknya (total, riwayat, rekap, antrian)
dan bisa mengubah menu/harga. Dibuka lewat Funnel yang sama di path `/sync`.

```
HP kasir --HTTPS--> Funnel /sync --> sync_server.py (127.0.0.1:8787, SQLite) <-- HP owner
```

```bash
cd ~/gopaysuara/sync
python3 test_sync_server.py                       # semua tes harus OK
cp sync.env.example sync.env && chmod 600 sync.env
python3 sync_server.py --hash-code XXXX-XXXX-XXXX-XXXX   # kode pasangan HP kasir
# tempel baris SYNC_TOKEN_SHA256=... yang muncul ke sync.env
sudo cp uchick-sync.service /etc/systemd/system/
sudo systemctl daemon-reload && sudo systemctl enable --now uchick-sync
curl -s http://127.0.0.1:8787/health                     # {"ok":true}
sudo tailscale funnel --bg --set-path=/sync http://127.0.0.1:8787
curl -s https://raspberrypi.<tailnet>.ts.net/sync/health  # {"ok":true}
journalctl -u uchick-sync -f
```

Token: aplikasi memakai `token = hex(sha256("gopaysuara/sync/" + kode))` (kode dengan tanda
hubung, huruf besar); server hanya menyimpan `sha256(token)`. Kalau kode pasangan HP kasir diganti
("Kode baru"), ulangi `--hash-code`, ganti `sync.env`, `sudo systemctl restart uchick-sync`, dan
ketik kode baru di HP owner. Server menerima path dengan atau tanpa awalan `/sync`.

Backup: `sqlite3 uchick-sync.db ".backup /tmp/uchick-sync-backup.db"` (atau salin file saat layanan berhenti).

## Perawatan

- Update: `docker compose pull && docker compose up -d`.
- Backup folder `waha/sessions/` supaya nomor bot tidak perlu scan QR ulang.
- Error WhatsApp 463/475: kurangi frekuensi pesan, **jangan** tautkan ulang nomor.
- Pi pernah kekurangan daya (`vcgencmd get_throttled` = 0x50000): pakai adaptor resmi 27 W.
