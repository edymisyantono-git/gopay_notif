"""Tests for sync_server.py: run with `python -I pi/sync/test_sync_server.py`
or `python -I -m unittest discover -s pi/sync`. Stdlib only."""
import http.client
import json
import os
import shutil
import sys
import tempfile
import threading
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import sync_server  # noqa: E402

CODE = "ABCD-EFGH-JKMN-PQRS"
TOKEN = sync_server.token_for_code(CODE)


class SyncServerTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.srv = sync_server.make_server(
            os.path.join(self.dir, "t.db"), sync_server.token_sha256(TOKEN), "127.0.0.1", 0)
        self.port = self.srv.server_address[1]
        self.thread = threading.Thread(target=self.srv.serve_forever, daemon=True)
        self.thread.start()

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()
        self.srv.store.close()
        shutil.rmtree(self.dir, ignore_errors=True)

    def req(self, method, path, body=None, token=TOKEN, raw=None, headers=None):
        c = http.client.HTTPConnection("127.0.0.1", self.port, timeout=10)
        h = dict(headers or {})
        if token is not None:
            h["Authorization"] = "Bearer " + token
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        if data is not None:
            h["Content-Type"] = "application/json"
        c.request(method, path, body=data, headers=h)
        r = c.getresponse()
        text = r.read().decode()
        c.close()
        return r.status, (json.loads(text) if text else None)

    @staticmethod
    def pay(i, amount=1000):
        return {"id": "p%d" % i, "time": 1_700_000_000_000 + i, "amount": amount, "merchant": "Urban Chickroll",
                "title": "Pembayaran QRIS statis diterima", "text": "Rp%d" % amount, "pkg": "com.gojek.gopaymerchant"}

    @staticmethod
    def order(oid, updated, status="ANTRI"):
        return {"id": oid, "updated_at": updated, "json": {"id": oid, "status": status, "updated": updated}}

    # --- token / auth / prefix ---

    def test_token_derivation_matches_app(self):
        # Same vector is asserted in the Kotlin SyncProtocolTest.
        self.assertEqual(sync_server.normalize_code("abcd efgh jkmn pqrs"), CODE)
        self.assertEqual(sync_server.normalize_code("abcd-efgh-jkmn-pqr"), None)
        self.assertEqual(TOKEN, "11e4c2afee2b6107181a31fe24fbd31f818a14618058e2dd6be5bdf6aacefe7c")
        self.assertEqual(sync_server.token_sha256(TOKEN),
                         "735094c8128565bc8b3ea1f4757b88e38983a1885e77dcb25e0c899201dc1349")

    def test_health_needs_no_auth_with_and_without_prefix(self):
        for path in ("/health", "/sync/health", "/sync/health/"):
            status, body = self.req("GET", path, token=None)
            self.assertEqual((status, body), (200, {"ok": True}), path)

    def test_auth_required(self):
        self.assertEqual(self.req("GET", "/pull", token=None)[0], 401)
        self.assertEqual(self.req("GET", "/sync/pull", token="wrong")[0], 401)
        self.assertEqual(self.req("POST", "/push", {"payments": []}, token="nope")[0], 401)
        self.assertEqual(self.req("GET", "/menu", headers={"Authorization": "Basic x"}, token=None)[0], 401)
        self.assertEqual(self.req("GET", "/pull")[0], 200)
        self.assertEqual(self.req("GET", "/sync/pull")[0], 200)

    def test_unknown_path_and_method(self):
        self.assertEqual(self.req("GET", "/sync/nothing")[0], 404)
        self.assertEqual(self.req("DELETE", "/sync/menu")[0], 405)
        self.assertEqual(self.req("GET", "/syncx/pull")[0], 404)

    def test_bad_requests(self):
        self.assertEqual(self.req("POST", "/push", raw=b"{not json")[0], 400)
        self.assertEqual(self.req("POST", "/push", {"payments": [{"id": "x"}]})[0], 400)  # time missing
        self.assertEqual(self.req("POST", "/push", {"payments": [{"id": "x", "time": "1"}]})[0], 400)
        self.assertEqual(self.req("GET", "/pull?since=abc")[0], 400)
        self.assertEqual(self.req("PUT", "/menu", {"base_version": 0, "json": [1]})[0], 400)

    def test_request_size_limit(self):
        big = b'{"payments":[],"pad":"' + b"x" * (sync_server.MAX_BODY + 10) + b'"}'
        try:
            status = self.req("POST", "/push", raw=big)[0]
        except (ConnectionError, OSError):
            status = 413  # server may close before the client finished sending
        self.assertEqual(status, 413)

    # --- payments ---

    def test_payments_idempotent(self):
        s, b = self.req("POST", "/sync/push", {"device": "kasir", "payments": [self.pay(1), self.pay(2)], "orders": []})
        self.assertEqual(s, 200)
        self.assertEqual(b["changed"], {"payments": 2, "orders": 0})
        seq = b["seq"]
        s, b = self.req("POST", "/push", {"device": "kasir", "payments": [self.pay(1), self.pay(2)]})
        self.assertEqual(b["changed"]["payments"], 0)
        self.assertEqual(b["seq"], seq)
        s, b = self.req("GET", "/pull?since=0")
        self.assertEqual([p["id"] for p in b["payments"]], ["p1", "p2"])
        self.assertEqual(b["payments"][0]["amount"], 1000)
        self.assertEqual(b["payments"][0]["device"], "kasir")
        # A changed copy (e.g. amount fixed) is an upsert and shows up again.
        s, b = self.req("POST", "/push", {"payments": [self.pay(1, amount=2000)]})
        self.assertEqual(b["changed"]["payments"], 1)
        s, b = self.req("GET", "/pull?since=%d" % seq)
        self.assertEqual([(p["id"], p["amount"]) for p in b["payments"]], [("p1", 2000)])

    def test_null_amount_and_merchant(self):
        p = self.pay(3)
        p["amount"] = None
        p["merchant"] = None
        self.assertEqual(self.req("POST", "/push", {"payments": [p]})[0], 200)
        _, b = self.req("GET", "/pull")
        self.assertIsNone(b["payments"][0]["amount"])
        self.assertIsNone(b["payments"][0]["merchant"])

    # --- orders ---

    def test_orders_last_write_wins(self):
        self.req("POST", "/push", {"orders": [self.order("o1", 100, "MENUNGGU_QRIS")]})
        _, b = self.req("POST", "/push", {"orders": [self.order("o1", 200, "ANTRI")]})
        self.assertEqual(b["changed"]["orders"], 1)
        _, b = self.req("POST", "/push", {"orders": [self.order("o1", 150, "BATAL")]})  # older: ignored
        self.assertEqual(b["changed"]["orders"], 0)
        _, b = self.req("POST", "/push", {"orders": [self.order("o1", 200, "SELESAI")]})  # same age: ignored
        self.assertEqual(b["changed"]["orders"], 0)
        _, b = self.req("GET", "/pull?since=0")
        self.assertEqual(len(b["orders"]), 1)
        self.assertEqual(b["orders"][0]["json"]["status"], "ANTRI")
        self.assertEqual(b["orders"][0]["updated_at"], 200)

    def test_order_json_as_string_is_accepted(self):
        o = self.order("o2", 5)
        o["json"] = json.dumps(o["json"])
        self.assertEqual(self.req("POST", "/push", {"orders": [o]})[0], 200)
        _, b = self.req("GET", "/pull")
        self.assertEqual(b["orders"][0]["json"]["id"], "o2")

    # --- menu ---

    def test_menu_optimistic_locking(self):
        s, b = self.req("GET", "/sync/menu")
        self.assertEqual((s, b), (200, {"menu": None, "version": 0}))
        m1 = {"categories": ["A"], "items": []}
        s, b = self.req("PUT", "/sync/menu", {"base_version": 0, "json": m1, "device": "kasir"})
        self.assertEqual(s, 200)
        self.assertEqual(b["version"], 1)
        # Stale base version -> 409 with the current menu.
        s, b = self.req("PUT", "/menu", {"base_version": 0, "json": {"categories": ["B"], "items": []}, "device": "owner"})
        self.assertEqual(s, 409)
        self.assertEqual(b["version"], 1)
        self.assertEqual(b["menu"]["json"], m1)
        s, b = self.req("PUT", "/menu", {"base_version": 1, "json": {"categories": ["C"], "items": []}, "device": "owner"})
        self.assertEqual((s, b["version"]), (200, 2))
        s, b = self.req("GET", "/menu")
        self.assertEqual(b["version"], 2)
        self.assertEqual(b["menu"]["json"]["categories"], ["C"])
        self.assertEqual(b["menu"]["device"], "owner")
        # Cheap poll: unchanged version -> no menu body; other version -> full menu.
        s, b = self.req("GET", "/menu?since_version=2")
        self.assertEqual(b, {"menu": None, "version": 2, "unchanged": True})
        s, b = self.req("GET", "/menu?since_version=1")
        self.assertEqual(b["menu"]["version"], 2)

    def test_pull_includes_menu_only_when_changed(self):
        self.req("PUT", "/menu", {"base_version": 0, "json": {"categories": [], "items": []}})
        _, b = self.req("GET", "/pull?since=0")
        self.assertEqual(b["menu"]["version"], 1)
        seq = b["seq"]
        self.req("POST", "/push", {"payments": [self.pay(1)]})
        _, b = self.req("GET", "/pull?since=%d" % seq)
        self.assertIsNone(b["menu"])
        self.assertEqual(len(b["payments"]), 1)

    # --- paging ---

    def test_pull_paging_and_since(self):
        self.req("POST", "/push", {"payments": [self.pay(i) for i in range(5)], "orders": [self.order("o%d" % i, 1) for i in range(3)]})
        self.req("PUT", "/menu", {"base_version": 0, "json": {"categories": [], "items": []}})
        seen_p, seen_o, menus, since, pages = [], [], 0, 0, 0
        while True:
            _, b = self.req("GET", "/pull?since=%d&limit=3" % since)
            pages += 1
            seen_p += [p["id"] for p in b["payments"]]
            seen_o += [o["id"] for o in b["orders"]]
            menus += 1 if b["menu"] else 0
            self.assertGreater(b["seq"], since) if (b["payments"] or b["orders"] or b["menu"]) else None
            since = b["seq"]
            if not b["more"]:
                break
            self.assertEqual(len(b["payments"]) + len(b["orders"]), 3)
        self.assertEqual(pages, 3)
        self.assertEqual(sorted(seen_p), ["p%d" % i for i in range(5)])
        self.assertEqual(sorted(seen_o), ["o0", "o1", "o2"])
        self.assertEqual(menus, 1)
        _, b = self.req("GET", "/pull?since=%d" % since)
        self.assertEqual((b["payments"], b["orders"], b["menu"], b["more"], b["seq"]), ([], [], None, False, since))

    def test_hash_code_cli(self):
        import io
        from contextlib import redirect_stdout
        out = io.StringIO()
        with redirect_stdout(out):
            rc = sync_server.main(["--hash-code", "abcd-efgh-jkmn-pqrs"])
        self.assertEqual(rc, 0)
        self.assertEqual(out.getvalue().strip(), "SYNC_TOKEN_SHA256=" + sync_server.token_sha256(TOKEN))

    def test_rejects_bad_token_hash(self):
        with self.assertRaises(ValueError):
            sync_server.make_server(os.path.join(self.dir, "x.db"), "short", "127.0.0.1", 0)


if __name__ == "__main__":
    unittest.main()
