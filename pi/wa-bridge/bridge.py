#!/usr/bin/env python3
"""UChick WhatsApp bridge (runs on the Raspberry Pi).

Listens to the encrypted payment stream the GoPay phone publishes to ntfy (see app Relay.kt),
decrypts it with the pairing code, and reports payments to one WhatsApp group through WAHA.
WAHA stays private on the Pi; nothing about WhatsApp is exposed to the internet.

Anti-ban rules (WhatsApp is unofficial here, keep traffic human-like):
  * one group only, text only, no links;
  * payments close together are merged: a message goes out once no new payment arrived for
    QUIET_S seconds, or the oldest waiting payment is MAX_WAIT_S old;
  * at least MIN_GAP_S between messages and at most MAX_PER_HOUR messages per hour;
  * payments older than STALE_S (e.g. after an outage) are sent as one "tertunda" summary;
  * WhatsApp limit errors (463/475, rate) pause sending for PAUSE_S.

Config (environment, see bridge.env.example): PAIR_CODE, GROUP_ID, WAHA_KEY or WAHA_ENV_FILE,
NTFY_URL, WAHA_URL, STATE_FILE, DRY_RUN=1 to print instead of sending.
Needs python3-cryptography (apt install python3-cryptography).
"""
import hashlib
import json
import os
import re
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime
from zoneinfo import ZoneInfo

from cryptography.hazmat.primitives.ciphers.aead import AESGCM

# Shop time zone for times and "today" (Balikpapan = WITA, UTC+8).
WIB = ZoneInfo(os.environ.get("SHOP_TZ", "Asia/Makassar"))
QUIET_S = int(os.environ.get("QUIET_S", 30))
MAX_WAIT_S = int(os.environ.get("MAX_WAIT_S", 90))
MIN_GAP_S = int(os.environ.get("MIN_GAP_S", 60))
MAX_PER_HOUR = int(os.environ.get("MAX_PER_HOUR", 30))
STALE_S = int(os.environ.get("STALE_S", 600))
PAUSE_S = int(os.environ.get("PAUSE_S", 1800))


def log(*a):
    print(datetime.now(WIB).strftime("%Y-%m-%d %H:%M:%S"), *a, flush=True)


# --- crypto, must match app/src/main/java/id/uchick/Relay.kt -----------------------------

def normalize_code(s):
    c = s.upper().replace("O", "0").replace("I", "1").replace("L", "1")
    c = "".join(ch for ch in c if ch.isalnum())
    assert len(c) == 16, "pairing code must have 16 characters"
    return "-".join(c[i:i + 4] for i in range(0, 16, 4))


def topic(code):
    return "gopaysuara-" + hashlib.sha256(f"gopaysuara/topic/{code}".encode()).hexdigest()[:32]


def decrypt(code, text):
    """Returns dict or None (wrong code / not ours)."""
    try:
        raw = bytes.fromhex(text.strip())
        key = hashlib.sha256(f"gopaysuara/key/{code}".encode()).digest()
        plain = AESGCM(key).decrypt(raw[:12], raw[12:], None).decode()
        f = plain.split("\x1f")
        if len(f) != 7 or f[0] != "v1":
            return None
        return {"kind": f[1], "id": f[2], "time": int(f[3]), "amount": int(f[4]) if f[4] else None,
                "merchant": f[5] or None, "title": f[6]}
    except Exception:
        return None


# --- formatting --------------------------------------------------------------------------------

def rupiah(n):
    return "Rp " + f"{n:,}".replace(",", ".")


def kind(title):
    m = re.search(r"QRIS(\s+(statis|dinamis))?", title or "", re.I)
    return ("QRIS" + m.group(0)[4:].lower()) if m else "Pembayaran"


def hhmm(ms, seconds=False):
    return datetime.fromtimestamp(ms / 1000, WIB).strftime("%H:%M:%S" if seconds else "%H:%M")


def amount_text(p):
    return rupiah(p["amount"]) if p["amount"] is not None else "nominal tidak terbaca"


def build_message(batch, today_count, today_total, now_ms):
    stale = [p for p in batch if now_ms - p["time"] > STALE_S * 1000]
    footer = f"Hari ini: {today_count} trx · {rupiah(today_total)}"
    if len(batch) == 1 and not stale:
        p = batch[0]
        return f"💰 *{amount_text(p)}* masuk\n{kind(p['title'])} · {hhmm(p['time'], True)}\n{footer}"
    head = "⏳ *{} pembayaran tertunda*" if stale else "💰 *{} pembayaran masuk*"
    lines = [head.format(len(batch)) + f" ({hhmm(batch[0]['time'])}–{hhmm(batch[-1]['time'])})"]
    for p in batch[:40]:
        lines.append(f"• {hhmm(p['time'], True)}  {amount_text(p)}")
    if len(batch) > 40:
        lines.append(f"• ... dan {len(batch) - 40} lainnya")
    lines.append(f"Subtotal: {rupiah(sum(p['amount'] or 0 for p in batch))}")
    lines.append(footer)
    return "\n".join(lines)


# --- state -------------------------------------------------------------------------------------

class State:
    def __init__(self, path):
        self.path = path
        self.d = {"since": None, "seen": [], "day": None, "count": 0, "total": 0, "sent": []}
        try:
            with open(path) as f:
                self.d.update(json.load(f))
        except FileNotFoundError:
            pass

    def save(self):
        tmp = self.path + ".tmp"
        with open(tmp, "w") as f:
            json.dump(self.d, f)
        os.replace(tmp, self.path)

    def add_payment(self, p):
        """False if already seen. Updates today's counters (WIB day of the payment)."""
        if p["id"] in self.d["seen"]:
            return False
        self.d["seen"] = (self.d["seen"] + [p["id"]])[-1000:]
        day = datetime.fromtimestamp(p["time"] / 1000, WIB).strftime("%Y-%m-%d")
        today = datetime.now(WIB).strftime("%Y-%m-%d")
        if self.d["day"] != today:
            self.d.update(day=today, count=0, total=0)
        if day == today:
            self.d["count"] += 1
            self.d["total"] += p["amount"] or 0
        return True


# --- WAHA --------------------------------------------------------------------------------------

class Waha:
    def __init__(self, url, key, group, dry_run):
        self.url, self.key, self.group, self.dry = url.rstrip("/"), key, group, dry_run

    def send(self, text):
        if self.dry:
            log("DRY_RUN would send:\n" + text)
            return
        body = json.dumps({"session": "default", "chatId": self.group, "text": text}).encode()
        req = urllib.request.Request(self.url + "/api/sendText", data=body, method="POST",
                                     headers={"X-Api-Key": self.key, "Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=30) as r:
            r.read()


# --- main loop ---------------------------------------------------------------------------------

class Bridge:
    def __init__(self):
        self.code = normalize_code(os.environ["PAIR_CODE"])
        self.topic = topic(self.code)
        self.ntfy = os.environ.get("NTFY_URL", "http://127.0.0.1:2586").rstrip("/")
        key = os.environ.get("WAHA_KEY") or self._key_from_env_file(os.environ.get("WAHA_ENV_FILE", ""))
        self.waha = Waha(os.environ.get("WAHA_URL", "http://127.0.0.1:3100"), key,
                         os.environ["GROUP_ID"], os.environ.get("DRY_RUN") == "1")
        self.state = State(os.environ.get("STATE_FILE", "bridge-state.json"))
        self.lock = threading.Lock()
        self.pending = []
        self.paused_until = 0

    @staticmethod
    def _key_from_env_file(path):
        with open(path) as f:
            for line in f:
                if line.startswith("WAHA_API_KEY="):
                    return line.split("=", 1)[1].strip()
        raise SystemExit("WAHA_API_KEY not found")

    def on_message(self, m):
        if m["kind"] == "TEST":
            if time.time() * 1000 - m["time"] < STALE_S * 1000:
                with self.lock:
                    self.pending.append(dict(m, test=True))
            return
        with self.lock:
            if self.state.add_payment(m):
                self.pending.append(m)
                self.state.save()

    def flusher(self):
        while True:
            time.sleep(2)
            now = time.time()
            with self.lock:
                if not self.pending or now < self.paused_until:
                    continue
                arrived = [p.get("_arrived", now) for p in self.pending]
                if now - max(arrived) < QUIET_S and now - min(arrived) < MAX_WAIT_S:
                    continue
                sent = [t for t in self.state.d["sent"] if now - t < 3600]
                if sent and now - sent[-1] < MIN_GAP_S or len(sent) >= MAX_PER_HOUR:
                    continue
                batch = sorted(self.pending, key=lambda p: p["time"])
                tests = [p for p in batch if p.get("test")]
                pays = [p for p in batch if not p.get("test")]
                if pays:
                    text = build_message(pays, self.state.d["count"], self.state.d["total"], int(now * 1000))
                else:
                    text = "✅ Tes dari HP kasir berhasil. Laporan pembayaran UChick aktif."
            try:
                self.waha.send(text)
            except urllib.error.HTTPError as e:
                detail = e.read().decode(errors="replace")[:300]
                log("WAHA HTTP", e.code, detail)
                if e.code in (429, 463, 475) or re.search(r"463|475|rate", detail, re.I):
                    self.paused_until = time.time() + PAUSE_S
                    log(f"pausing {PAUSE_S}s because of a WhatsApp limit")
                else:
                    self.paused_until = time.time() + 60
                continue
            except Exception as e:
                log("WAHA send failed:", e)
                self.paused_until = time.time() + 60
                continue
            with self.lock:
                self.pending = [p for p in self.pending if p not in batch]
                self.state.d["sent"] = [t for t in self.state.d["sent"] if now - t < 3600] + [now]
                self.state.save()
            log(f"sent {len(pays)} payment(s), {len(tests)} test(s)")

    def listen(self):
        wait = 2
        while True:
            # Resume after the last handled message; on the very first start only new messages.
            since = self.state.d["since"] or str(int(time.time()))
            url = f"{self.ntfy}/{self.topic}/json?since={urllib.parse.quote(since)}"
            try:
                with urllib.request.urlopen(url, timeout=90) as r:
                    wait = 2
                    log("listening on", self.topic[:20] + "...")
                    for raw in r:
                        ev = json.loads(raw)
                        if ev.get("event") != "message":
                            continue
                        m = decrypt(self.code, ev.get("message", ""))
                        if m:
                            m["_arrived"] = time.time()
                            self.on_message(m)
                        with self.lock:
                            self.state.d["since"] = ev["id"]
                            self.state.save()
            except Exception as e:
                log("ntfy stream:", e)
                time.sleep(wait)
                wait = min(wait * 2, 60)

    def run(self):
        threading.Thread(target=self.flusher, daemon=True).start()
        self.listen()


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "--selftest":
        code = normalize_code("k7qm-4xzp-2rtb-9hwd")
        assert topic(code) == "gopaysuara-804328f5cc9034d36d894cf24c53a6cd", topic(code)
        now = int(time.time() * 1000)
        one = [{"time": now, "amount": 1200, "title": "Pembayaran QRIS statis diterima"}]
        print(build_message(one, 3, 7400, now), "\n---")
        two = one + [{"time": now + 5000, "amount": None, "title": "Pembayaran QRIS dinamis diterima"}]
        print(build_message(two, 4, 7400, now + 6000))
        print("selftest ok")
    else:
        Bridge().run()
