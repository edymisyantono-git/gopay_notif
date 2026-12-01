#!/usr/bin/env python3
"""UChick shop database: shares payments, POS orders and the menu between the shop's phones.

The cashier phone pushes its GoPay payments and POS orders; owner/manager phones pull them.
Menu edits from any phone use optimistic locking (version number). Python stdlib only.

Listens on 127.0.0.1 (Tailscale Funnel exposes it under the path prefix /sync; the prefix is
accepted with or without being stripped). Every request except GET /health needs
``Authorization: Bearer <token>`` where sha256(token) == SYNC_TOKEN_SHA256.

The app derives the token from the shop's pairing code:
    token = hex(sha256("gopaysuara/sync/" + normalized_code))
``python3 sync_server.py --hash-code XXXX-XXXX-XXXX-XXXX`` prints the matching
SYNC_TOKEN_SHA256 line for sync.env.

Environment: SYNC_TOKEN_SHA256 (required), SYNC_PORT (8787), SYNC_DB (./uchick-sync.db),
SYNC_HOST (127.0.0.1).
"""
import hashlib
import hmac
import json
import logging
import os
import sqlite3
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

MAX_BODY = 2 * 1024 * 1024
DEFAULT_LIMIT = 500
MAX_LIMIT = 1000
PREFIX = "/sync"

log = logging.getLogger("uchick-sync")

# --- pairing code -> token (mirrors Relay.normalize and Sync token derivation in the app) ---

ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"


def normalize_code(text):
    chars = text.upper().replace("O", "0").replace("I", "1").replace("L", "1")
    chars = "".join(c for c in chars if c.isalnum())
    if len(chars) != 16 or any(c not in ALPHABET for c in chars):
        return None
    return "-".join(chars[i:i + 4] for i in range(0, 16, 4))


def token_for_code(code):
    return hashlib.sha256(("gopaysuara/sync/" + code).encode()).hexdigest()


def token_sha256(token):
    return hashlib.sha256(token.encode()).hexdigest()


# --- storage -------------------------------------------------------------------------------

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS payments (
    id TEXT PRIMARY KEY, time INTEGER NOT NULL, amount INTEGER, merchant TEXT,
    title TEXT NOT NULL DEFAULT '', text TEXT NOT NULL DEFAULT '', pkg TEXT NOT NULL DEFAULT '',
    device TEXT NOT NULL DEFAULT '', seq INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS payments_seq ON payments(seq);
CREATE TABLE IF NOT EXISTS orders (
    id TEXT PRIMARY KEY, json TEXT NOT NULL, updated_at INTEGER NOT NULL,
    device TEXT NOT NULL DEFAULT '', seq INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS orders_seq ON orders(seq);
CREATE TABLE IF NOT EXISTS menu (
    id INTEGER PRIMARY KEY CHECK (id = 1), json TEXT NOT NULL, version INTEGER NOT NULL,
    updated_at INTEGER NOT NULL, device TEXT NOT NULL DEFAULT '', seq INTEGER NOT NULL);
"""


class BadRequest(Exception):
    pass


def _int(v, name, nullable=False):
    if v is None and nullable:
        return None
    if isinstance(v, bool) or not isinstance(v, int):
        raise BadRequest("%s must be an integer" % name)
    return v


def _str(v, name, nullable=False, default=None):
    if v is None:
        if nullable:
            return None
        if default is not None:
            return default
        raise BadRequest("%s is required" % name)
    if not isinstance(v, str):
        raise BadRequest("%s must be a string" % name)
    return v


def _json_text(v, name):
    """Order/menu documents may arrive as an object or as a JSON string; stored as text."""
    if isinstance(v, str):
        try:
            v = json.loads(v)
        except ValueError:
            raise BadRequest("%s is not valid JSON" % name)
    if not isinstance(v, dict):
        raise BadRequest("%s must be an object" % name)
    return json.dumps(v, ensure_ascii=False, separators=(",", ":"), sort_keys=True)


class Store:
    """One SQLite connection guarded by a lock: small shop, few phones, simple and consistent."""

    def __init__(self, path):
        self.lock = threading.Lock()
        self.db = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA synchronous=NORMAL")
        self.db.executescript(SCHEMA)
        self.db.execute("INSERT OR IGNORE INTO meta(k, v) VALUES ('seq', 0)")

    def close(self):
        with self.lock:
            self.db.close()

    def _seq(self):
        return self.db.execute("SELECT v FROM meta WHERE k='seq'").fetchone()[0]

    def _next_seq(self):
        self.db.execute("UPDATE meta SET v = v + 1 WHERE k='seq'")
        return self._seq()

    # -- push --

    def push(self, device, payments, orders):
        device = _str(device, "device", default="")
        if not isinstance(payments, list) or not isinstance(orders, list):
            raise BadRequest("payments and orders must be lists")
        rows_p = []
        for p in payments:
            if not isinstance(p, dict):
                raise BadRequest("payment must be an object")
            rows_p.append((
                _str(p.get("id"), "payment.id"), _int(p.get("time"), "payment.time"),
                _int(p.get("amount"), "payment.amount", nullable=True),
                _str(p.get("merchant"), "payment.merchant", nullable=True),
                _str(p.get("title"), "payment.title", default=""),
                _str(p.get("text"), "payment.text", default=""),
                _str(p.get("pkg"), "payment.pkg", default=""),
            ))
        rows_o = []
        for o in orders:
            if not isinstance(o, dict):
                raise BadRequest("order must be an object")
            rows_o.append((
                _str(o.get("id"), "order.id"), _json_text(o.get("json"), "order.json"),
                _int(o.get("updated_at"), "order.updated_at"),
            ))
        changed_p = changed_o = 0
        with self.lock:
            self.db.execute("BEGIN IMMEDIATE")
            try:
                for (pid, t, amount, merchant, title, text, pkg) in rows_p:
                    cur = self.db.execute(
                        "SELECT time, amount, merchant, title, text, pkg FROM payments WHERE id=?", (pid,)
                    ).fetchone()
                    if cur is not None and tuple(cur) == (t, amount, merchant, title, text, pkg):
                        continue  # already stored: idempotent
                    seq = self._next_seq()
                    self.db.execute(
                        "INSERT INTO payments(id, time, amount, merchant, title, text, pkg, device, seq) "
                        "VALUES (?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET time=excluded.time, "
                        "amount=excluded.amount, merchant=excluded.merchant, title=excluded.title, "
                        "text=excluded.text, pkg=excluded.pkg, device=excluded.device, seq=excluded.seq",
                        (pid, t, amount, merchant, title, text, pkg, device, seq),
                    )
                    changed_p += 1
                for (oid, doc, updated) in rows_o:
                    cur = self.db.execute("SELECT updated_at FROM orders WHERE id=?", (oid,)).fetchone()
                    if cur is not None and updated <= cur[0]:
                        continue  # last write wins: ignore same-age or older versions
                    seq = self._next_seq()
                    self.db.execute(
                        "INSERT INTO orders(id, json, updated_at, device, seq) VALUES (?,?,?,?,?) "
                        "ON CONFLICT(id) DO UPDATE SET json=excluded.json, updated_at=excluded.updated_at, "
                        "device=excluded.device, seq=excluded.seq",
                        (oid, doc, updated, device, seq),
                    )
                    changed_o += 1
                self.db.execute("COMMIT")
            except Exception:
                self.db.execute("ROLLBACK")
                raise
            return {"ok": True, "seq": self._seq(), "changed": {"payments": changed_p, "orders": changed_o}}

    # -- pull --

    def _menu_row(self):
        r = self.db.execute("SELECT json, version, updated_at, device, seq FROM menu WHERE id=1").fetchone()
        if r is None:
            return None
        return {"json": json.loads(r["json"]), "version": r["version"], "updated_at": r["updated_at"],
                "device": r["device"], "seq": r["seq"]}

    def pull(self, since, limit):
        with self.lock:
            ps = self.db.execute(
                "SELECT id, time, amount, merchant, title, text, pkg, device, seq FROM payments "
                "WHERE seq > ? ORDER BY seq LIMIT ?", (since, limit + 1)).fetchall()
            os_ = self.db.execute(
                "SELECT id, json, updated_at, device, seq FROM orders WHERE seq > ? ORDER BY seq LIMIT ?",
                (since, limit + 1)).fetchall()
            merged = sorted([("p", r) for r in ps] + [("o", r) for r in os_], key=lambda x: x[1]["seq"])
            more = len(merged) > limit
            page = merged[:limit]
            seq = page[-1][1]["seq"] if more else max(self._seq(), since)
            menu = self._menu_row()
            if menu is not None and not (since < menu["seq"] <= seq):
                menu = None
        payments = [{"id": r["id"], "time": r["time"], "amount": r["amount"], "merchant": r["merchant"],
                     "title": r["title"], "text": r["text"], "pkg": r["pkg"], "device": r["device"],
                     "seq": r["seq"]} for k, r in page if k == "p"]
        orders = [{"id": r["id"], "json": json.loads(r["json"]), "updated_at": r["updated_at"],
                   "device": r["device"], "seq": r["seq"]} for k, r in page if k == "o"]
        return {"seq": seq, "more": more, "payments": payments, "orders": orders, "menu": menu}

    # -- menu --

    def get_menu(self, since_version=None):
        """With since_version equal to the current version, the (unchanged) menu is left out."""
        with self.lock:
            m = self._menu_row()
            version = m["version"] if m else 0
            if since_version is not None and since_version == version:
                return {"menu": None, "version": version, "unchanged": True}
            return {"menu": m, "version": version}

    def put_menu(self, base_version, doc, device):
        base_version = _int(base_version, "base_version")
        doc = _json_text(doc, "json")
        device = _str(device, "device", default="")
        with self.lock:
            self.db.execute("BEGIN IMMEDIATE")
            try:
                cur = self._menu_row()
                current = cur["version"] if cur else 0
                if base_version != current:
                    self.db.execute("ROLLBACK")
                    return 409, {"ok": False, "error": "conflict", "version": current, "menu": cur}
                seq = self._next_seq()
                version = current + 1
                now = int(time.time() * 1000)
                self.db.execute(
                    "INSERT INTO menu(id, json, version, updated_at, device, seq) VALUES (1,?,?,?,?,?) "
                    "ON CONFLICT(id) DO UPDATE SET json=excluded.json, version=excluded.version, "
                    "updated_at=excluded.updated_at, device=excluded.device, seq=excluded.seq",
                    (doc, version, now, device, seq),
                )
                self.db.execute("COMMIT")
            except Exception:
                self.db.execute("ROLLBACK")
                raise
            return 200, {"ok": True, "version": version, "seq": seq, "menu": self._menu_row()}


# --- HTTP ----------------------------------------------------------------------------------


def strip_prefix(path):
    if path == PREFIX:
        return "/"
    if path.startswith(PREFIX + "/"):
        return path[len(PREFIX):]
    return path


class Handler(BaseHTTPRequestHandler):
    server_version = "UChickSync/1"
    protocol_version = "HTTP/1.1"

    # set by make_server
    store = None
    token_hash = ""

    def log_message(self, fmt, *args):
        log.info("%s %s", self.address_string(), fmt % args)

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def _authorized(self):
        h = self.headers.get("Authorization", "")
        if not h.startswith("Bearer "):
            return False
        got = hashlib.sha256(h[7:].strip().encode()).hexdigest()
        return hmac.compare_digest(got, self.token_hash)

    def _body(self):
        n = self.headers.get("Content-Length")
        if n is None:
            raise BadRequest("Content-Length required")
        try:
            n = int(n)
        except ValueError:
            raise BadRequest("bad Content-Length")
        if n < 0 or n > MAX_BODY:
            raise _TooLarge()
        raw = self.rfile.read(n)
        try:
            obj = json.loads(raw.decode("utf-8")) if raw else {}
        except (ValueError, UnicodeDecodeError):
            raise BadRequest("body is not valid JSON")
        if not isinstance(obj, dict):
            raise BadRequest("body must be a JSON object")
        return obj

    def _handle(self, method):
        url = urlsplit(self.path)
        path = strip_prefix(url.path).rstrip("/") or "/"
        try:
            if method == "GET" and path == "/health":
                return self._send(200, {"ok": True})
            if not self._authorized():
                # Drain the body so the connection stays usable.
                if method in ("POST", "PUT"):
                    n = int(self.headers.get("Content-Length") or 0)
                    if 0 < n <= MAX_BODY:
                        self.rfile.read(n)
                    else:
                        self.close_connection = True
                return self._send(401, {"ok": False, "error": "unauthorized"})
            if method == "POST" and path == "/push":
                b = self._body()
                return self._send(200, self.store.push(b.get("device"), b.get("payments", []), b.get("orders", [])))
            if method == "GET" and path == "/pull":
                q = parse_qs(url.query)
                try:
                    since = int(q.get("since", ["0"])[0])
                    limit = int(q.get("limit", [str(DEFAULT_LIMIT)])[0])
                except ValueError:
                    raise BadRequest("since/limit must be integers")
                limit = max(1, min(limit, MAX_LIMIT))
                return self._send(200, self.store.pull(max(0, since), limit))
            if method == "GET" and path == "/menu":
                q = parse_qs(url.query)
                sv = q.get("since_version", [None])[0]
                try:
                    sv = None if sv is None else int(sv)
                except ValueError:
                    raise BadRequest("since_version must be an integer")
                return self._send(200, self.store.get_menu(sv))
            if method == "PUT" and path == "/menu":
                b = self._body()
                code, obj = self.store.put_menu(b.get("base_version"), b.get("json"), b.get("device"))
                return self._send(code, obj)
            if path in ("/push", "/pull", "/menu", "/health"):
                return self._send(405, {"ok": False, "error": "method not allowed"})
            return self._send(404, {"ok": False, "error": "not found"})
        except _TooLarge:
            self.close_connection = True
            return self._send(413, {"ok": False, "error": "request too large"})
        except BadRequest as e:
            return self._send(400, {"ok": False, "error": str(e)})
        except Exception:
            log.exception("request failed")
            return self._send(500, {"ok": False, "error": "server error"})

    def do_GET(self):
        self._handle("GET")

    def do_POST(self):
        self._handle("POST")

    def do_PUT(self):
        self._handle("PUT")

    def do_DELETE(self):
        self._handle("DELETE")


class _TooLarge(Exception):
    pass


def make_server(db_path, token_hash, host="127.0.0.1", port=8787):
    token_hash = (token_hash or "").strip().lower()
    if len(token_hash) != 64 or any(c not in "0123456789abcdef" for c in token_hash):
        raise ValueError("SYNC_TOKEN_SHA256 must be 64 hex characters")
    store = Store(db_path)
    handler = type("BoundHandler", (Handler,), {"store": store, "token_hash": token_hash})
    srv = ThreadingHTTPServer((host, port), handler)
    srv.daemon_threads = True
    srv.store = store
    return srv


def main(argv):
    if len(argv) >= 2 and argv[0] == "--hash-code":
        code = normalize_code(argv[1])
        if code is None:
            print("Kode pasangan tidak valid (16 huruf/angka).", file=sys.stderr)
            return 2
        print("SYNC_TOKEN_SHA256=" + token_sha256(token_for_code(code)))
        return 0
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    try:
        srv = make_server(
            os.environ.get("SYNC_DB", "uchick-sync.db"),
            os.environ.get("SYNC_TOKEN_SHA256", ""),
            os.environ.get("SYNC_HOST", "127.0.0.1"),
            int(os.environ.get("SYNC_PORT", "8787")),
        )
    except ValueError as e:
        log.error("%s", e)
        return 2
    log.info("listening on %s:%s", *srv.server_address[:2])
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        srv.server_close()
        srv.store.close()
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
