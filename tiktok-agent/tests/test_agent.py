"""Tests ohne echtes TikTok/Claude: nachgebauter TikTok-Server + Claude-Stub."""

import datetime as dt
import json
import tempfile
import threading
import time
import types
import unittest
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from agent import claude_writer, scheduler, tiktok, web
from agent.store import Store


class FakeTikTok(BaseHTTPRequestHandler):
    calls: list = []
    uploads: dict = {}
    status_seq: list = []
    init_error: str | None = None

    def log_message(self, *a):
        pass

    def _json(self, data, code=200):
        body = json.dumps(data).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _ok(self, data):
        self._json({"data": data, "error": {"code": "ok", "message": "", "log_id": "x"}})

    def do_GET(self):
        FakeTikTok.calls.append(("GET", self.path, dict(self.headers), None))
        if self.path.startswith("/v2/user/info/"):
            return self._ok({"user": {"open_id": "o1", "display_name": "testkanal"}})
        self._json({}, 404)

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n)
        FakeTikTok.calls.append(("POST", self.path, dict(self.headers), raw))
        if self.path == "/v2/oauth/token/":
            f = urllib.parse.parse_qs(raw.decode())
            if f.get("code", [""])[0] == "bad":
                return self._json({"error": "invalid_grant", "error_description": "Code ungültig"}, 400)
            return self._json({"access_token": f"act-{f['grant_type'][0]}", "refresh_token": "rft",
                               "expires_in": 86400, "refresh_expires_in": 31536000,
                               "open_id": "o1", "scope": "user.info.basic,video.upload"})
        if self.headers.get("Authorization", "").split()[-1:] in ([], ["bad"]):
            return self._json({"error": {"code": "access_token_invalid", "message": "x"}}, 401)
        if self.path == "/v2/post/publish/creator_info/query/":
            return self._ok({"creator_username": "testkanal", "max_video_post_duration_sec": 600,
                             "privacy_level_options": ["SELF_ONLY", "PUBLIC_TO_EVERYONE"]})
        if self.path in ("/v2/post/publish/video/init/", "/v2/post/publish/inbox/video/init/"):
            if FakeTikTok.init_error:
                return self._json({"error": {"code": FakeTikTok.init_error, "message": "nope"}}, 403)
            port = self.server.server_address[1]
            return self._ok({"publish_id": "pub_1", "upload_url": f"http://127.0.0.1:{port}/upload/pub_1"})
        if self.path == "/v2/post/publish/status/fetch/":
            st = FakeTikTok.status_seq.pop(0) if FakeTikTok.status_seq else "PUBLISH_COMPLETE"
            return self._ok({"status": st, "fail_reason": "file_format_check_failed" if st == "FAILED" else ""})
        self._json({}, 404)

    def do_PUT(self):
        n = int(self.headers.get("Content-Length") or 0)
        data = self.rfile.read(n)
        FakeTikTok.uploads.setdefault(self.path, []).append((self.headers.get("Content-Range"), data))
        self.send_response(201)
        self.send_header("Content-Length", "0")
        self.end_headers()


class StubWriter:
    """Ersetzt claude_writer im Agenten."""
    WriterError = claude_writer.WriterError

    def __init__(self, fail=False):
        self.fail = fail
        self.calls = 0

    def write_caption(self, settings, frames, filename, note, duration):
        self.calls += 1
        if self.fail:
            raise claude_writer.WriterError("Claude-Zugang ungültig")
        return {"caption": f"Hook zu {filename}", "hashtags": ["test", "fyp"], "reason": "kurz"}


def start(server_cls, handler, port=0):
    srv = server_cls(("127.0.0.1", port), handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


class Base(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.fake = start(ThreadingHTTPServer, FakeTikTok)
        tiktok.API_BASE = f"http://127.0.0.1:{cls.fake.server_address[1]}"

    @classmethod
    def tearDownClass(cls):
        cls.fake.shutdown()

    def setUp(self):
        FakeTikTok.calls, FakeTikTok.uploads, FakeTikTok.status_seq = [], {}, []
        FakeTikTok.init_error = None
        self.tmp = tempfile.TemporaryDirectory()
        self.store = Store(self.tmp.name)
        self.store.update_settings({"tiktok_client_key": "ck", "tiktok_client_secret": "cs"})

    def tearDown(self):
        self.tmp.cleanup()

    def connect(self):
        self.store.save_token({"access_token": "act", "refresh_token": "rft",
                               "expires_at": time.time() + 3600, "refresh_expires_at": time.time() + 99999})

    def video(self, size=1000, name="clip.mp4"):
        p = Path(self.tmp.name) / ("src_" + name)
        p.write_bytes(bytes(range(256)) * (size // 256) + b"x" * (size % 256))
        dest = self.store.media_dir / ("v_" + name)
        dest.write_bytes(p.read_bytes())
        return self.store.add_item(dest, name, "Notiz")


class TestChunks(unittest.TestCase):
    MB = tiktok.MB

    def test_small_single(self):
        self.assertEqual(tiktok.plan_chunks(3 * self.MB), (3 * self.MB, 1))

    def test_rules(self):
        for size in (11 * self.MB, 64 * self.MB + 5, 700 * self.MB, 4000 * self.MB):
            chunk, count = tiktok.plan_chunks(size)
            last = size - chunk * (count - 1)
            self.assertTrue(5 * self.MB <= chunk <= 64 * self.MB, size)
            self.assertLessEqual(last, 128 * self.MB)
            self.assertGreaterEqual(last, chunk)
            self.assertLessEqual(count, 1000)

    def test_limits(self):
        with self.assertRaises(tiktok.TikTokError):
            tiktok.plan_chunks(0)
        with self.assertRaises(tiktok.TikTokError):
            tiktok.plan_chunks(5 * 1024 * self.MB)

    def test_pkce_hex(self):
        v, c = tiktok.make_pkce()
        self.assertTrue(43 <= len(v) <= 128)
        self.assertRegex(c, r"^[0-9a-f]{64}$")

    def test_auth_url(self):
        u = tiktok.build_auth_url("ck", "http://localhost:8766/callback/", "inbox", "st", "ch")
        q = urllib.parse.parse_qs(urllib.parse.urlsplit(u).query)
        self.assertEqual(q["scope"], ["user.info.basic,video.upload"])
        self.assertEqual(q["code_challenge_method"], ["S256"])


class TestTikTokClient(Base):
    def test_exchange_and_refresh(self):
        c = tiktok.TikTokClient(self.store)
        c.exchange_code("good", "http://localhost:8766/callback/", "verif")
        self.assertEqual(c.access_token(), "act-authorization_code")
        body = urllib.parse.parse_qs(FakeTikTok.calls[-1][3].decode())
        self.assertEqual(body["code_verifier"], ["verif"])
        tok = self.store.load_token()
        tok["expires_at"] = time.time() + 10  # läuft gleich ab -> Refresh
        self.store.save_token(tok)
        self.assertEqual(c.access_token(), "act-refresh_token")

    def test_exchange_error(self):
        with self.assertRaises(tiktok.TikTokError) as cm:
            tiktok.TikTokClient(self.store).exchange_code("bad", "r", "v")
        self.assertEqual(cm.exception.code, "invalid_grant")

    def test_inbox_upload_chunks(self):
        self.connect()
        size = 23 * tiktok.MB + 123
        p = Path(self.tmp.name) / "big.mp4"
        p.write_bytes(b"\0" * size)
        prog = []
        pid = tiktok.TikTokClient(self.store).upload(p, "Titel", on_progress=prog.append)
        self.assertEqual(pid, "pub_1")
        init = next(c for c in FakeTikTok.calls if c[1].endswith("/init/"))
        self.assertIn("/inbox/", init[1])
        payload = json.loads(init[3])
        self.assertNotIn("post_info", payload)
        self.assertEqual(payload["source_info"]["total_chunk_count"], 2)
        parts = FakeTikTok.uploads["/upload/pub_1"]
        self.assertEqual([r for r, _ in parts],
                         [f"bytes 0-{10 * tiktok.MB - 1}/{size}", f"bytes {10 * tiktok.MB}-{size - 1}/{size}"])
        self.assertEqual(sum(len(d) for _, d in parts), size)
        self.assertEqual(prog, [0.5, 1.0])

    def test_direct_payload(self):
        self.connect()
        self.store.update_settings({"mode": "direct", "privacy_level": "SELF_ONLY", "disable_duet": True})
        p = Path(self.tmp.name) / "a.mov"
        p.write_bytes(b"1" * 5000)
        tiktok.TikTokClient(self.store).upload(p, "Hallo #test")
        init = next(c for c in FakeTikTok.calls if c[1].endswith("/init/"))
        self.assertEqual(init[1], "/v2/post/publish/video/init/")
        info = json.loads(init[3])["post_info"]
        self.assertEqual((info["title"], info["privacy_level"], info["disable_duet"]), ("Hallo #test", "SELF_ONLY", True))
        self.assertEqual(FakeTikTok.uploads["/upload/pub_1"][0][0], "bytes 0-4999/5000")

    def test_error_hint(self):
        self.connect()
        FakeTikTok.init_error = "unaudited_client_can_only_post_to_private_accounts"
        p = Path(self.tmp.name) / "a.mp4"
        p.write_bytes(b"1" * 100)
        with self.assertRaises(tiktok.TikTokError) as cm:
            tiktok.TikTokClient(self.store).upload(p, "x")
        self.assertIn("Entwurf", str(cm.exception))

    def test_wait_done(self):
        self.connect()
        c = tiktok.TikTokClient(self.store)
        FakeTikTok.status_seq = ["PROCESSING_UPLOAD", "SEND_TO_USER_INBOX"]
        self.assertEqual(c.wait_done("pub_1", sleep=lambda s: None)["status"], "SEND_TO_USER_INBOX")
        FakeTikTok.status_seq = ["FAILED"]
        with self.assertRaises(tiktok.TikTokError):
            c.wait_done("pub_1", sleep=lambda s: None)

    def test_not_connected(self):
        with self.assertRaises(tiktok.TikTokError):
            tiktok.TikTokClient(self.store).creator_info()


class TestScheduler(Base):
    def test_due_slot(self):
        s = {"schedule": {"times": ["18:00", "09:00"], "days": list(range(7))}}
        now = dt.datetime(2026, 12, 7, 18, 5)
        self.assertEqual(scheduler.due_slot(s, None, now), dt.datetime(2026, 12, 7, 18, 0))
        self.assertIsNone(scheduler.due_slot(s, "2026-12-07T18:00:00", now))
        self.assertIsNone(scheduler.due_slot(s, None, dt.datetime(2026, 12, 7, 21, 0)))  # > 2 h verpasst
        self.assertEqual(scheduler.due_slot({"schedule": {"times": ["23:30"], "days": list(range(7))}},
                                            None, dt.datetime(2026, 12, 8, 0, 30)), dt.datetime(2026, 12, 7, 23, 30))
        self.assertIsNone(scheduler.due_slot({"schedule": {"times": ["18:00"], "days": [0]}}, None,
                                             dt.datetime(2026, 12, 8, 18, 5)))  # Dienstag nicht aktiv
        self.assertEqual(scheduler.next_slot(s, dt.datetime(2026, 12, 7, 18, 5)), dt.datetime(2026, 12, 8, 9, 0))

    def make_agent(self, now, writer=None):
        a = scheduler.Agent(self.store, writer=writer or StubWriter(), clock=lambda: now)
        a.tiktok.wait_done = lambda pid: {"status": "SEND_TO_USER_INBOX"}
        return a

    def test_caption_then_post_on_slot(self):
        self.connect()
        it = self.video()
        a = self.make_agent(dt.datetime(2026, 12, 7, 12, 0))
        a.tick()
        self.assertEqual(self.store.get(it["id"])["status"], "text_fertig")  # wartet auf Freigabe
        self.assertEqual(self.store.get(it["id"])["caption"], "Hook zu clip.mp4")
        self.store.update_item(it["id"], status="freigegeben")
        a.clock = lambda: dt.datetime(2026, 12, 7, 18, 1)
        a.tick()
        got = self.store.get(it["id"])
        self.assertEqual(got["status"], "gepostet", got["error"])
        self.assertEqual(got["publish_id"], "pub_1")
        a.tick()  # gleicher Termin nicht doppelt
        self.assertEqual(sum(1 for c in FakeTikTok.calls if c[1].endswith("/init/")), 1)

    def test_auto_approve_and_daily_limit(self):
        self.connect()
        self.store.update_settings({"auto_approve": True, "max_posts_per_day": 1,
                                    "schedule": {"times": ["10:00", "18:00"], "days": list(range(7))}})
        a, b = self.video(name="a.mp4"), self.video(name="b.mp4")
        ag = self.make_agent(dt.datetime.now().replace(hour=10, minute=1))
        ag.tick()
        self.assertEqual(self.store.get(a["id"])["status"], "gepostet")
        self.assertEqual(self.store.get(b["id"])["status"], "freigegeben")
        ag.clock = lambda: dt.datetime.now().replace(hour=18, minute=1)
        ag.tick()
        self.assertEqual(self.store.get(b["id"])["status"], "freigegeben")
        self.assertIn("Tageslimit", self.store.log[-1]["text"])

    def test_writer_error_marks_item(self):
        it = self.video()
        w = StubWriter(fail=True)
        self.make_agent(dt.datetime(2026, 12, 7, 12, 0), w).tick()
        self.assertEqual(self.store.get(it["id"])["status"], "fehler")

    def test_post_error_marks_item(self):
        self.connect()
        FakeTikTok.init_error = "spam_risk_too_many_posts"
        it = self.video()
        self.store.update_item(it["id"], status="freigegeben", caption="x")
        res = self.make_agent(dt.datetime(2026, 12, 7, 12, 0)).post(it["id"])
        self.assertEqual(res["status"], "fehler")
        self.assertIn("Tageslimit", res["error"])

    def test_privacy_check_direct(self):
        self.connect()
        self.store.update_settings({"mode": "direct", "privacy_level": "MUTUAL_FOLLOW_FRIENDS"})
        it = self.video()
        res = self.make_agent(dt.datetime(2026, 12, 7, 12, 0)).post(it["id"])
        self.assertEqual(res["status"], "fehler")
        self.assertFalse(any(c[1].endswith("/init/") for c in FakeTikTok.calls))


class FakeResp:
    def __init__(self, text, stop="end_turn"):
        self.stop_reason = stop
        self.content = [types.SimpleNamespace(type="text", text=text)]


class FakeClient:
    def __init__(self, text, stop="end_turn"):
        self.kw = None
        self.resp = FakeResp(text, stop)
        outer = self

        class M:
            def create(self, **kw):
                outer.kw = kw
                return outer.resp
        self.messages = M()
        self.beta = types.SimpleNamespace(messages=M())


class TestWriter(unittest.TestCase):
    def settings(self, **kw):
        from agent.store import DEFAULT_SETTINGS
        import copy
        s = copy.deepcopy(DEFAULT_SETTINGS)
        s["persona"]["fixed_hashtags"] = "#fyp meinkanal"
        s.update(kw)
        return s

    def test_caption_request_and_tags(self):
        c = FakeClient(json.dumps({"caption": " Krass! ", "hashtags": ["#FYP", "auto tuning", "bmw"], "reason": "r"}))
        r = claude_writer.write_caption(self.settings(), [b"\xff\xd8jpg"], "a.mp4", "BMW", 12.0, client=c)
        self.assertEqual(r["caption"], "Krass!")
        self.assertEqual(r["hashtags"], ["fyp", "meinkanal", "autotuning", "bmw"])
        self.assertEqual(c.kw["model"], "claude-opus-5-5")
        self.assertEqual(c.kw["fallbacks"], "default")
        self.assertEqual(c.kw["output_config"]["format"]["type"], "json_schema")
        self.assertNotIn("thinking", c.kw)
        content = c.kw["messages"][0]["content"]
        self.assertEqual(content[0]["type"], "image")
        self.assertIn("BMW", content[-1]["text"])

    def test_haiku_no_fallback(self):
        c = FakeClient(json.dumps({"ideas": []}))
        claude_writer.video_ideas(self.settings(model="claude-haiku-5-5"), client=c)
        self.assertNotIn("fallbacks", c.kw)

    def test_refusal(self):
        with self.assertRaises(claude_writer.WriterError):
            claude_writer.write_caption(self.settings(), [], "a.mp4", "", None, client=FakeClient("", "refusal"))

    def test_missing_credentials(self):
        class NoAuth:
            class messages:
                @staticmethod
                def create(**kw):
                    raise TypeError("Could not resolve authentication method.")
            beta = types.SimpleNamespace(messages=messages)
        with self.assertRaises(claude_writer.WriterError) as cm:
            claude_writer.write_caption(self.settings(), [], "a.mp4", "", None, client=NoAuth())
        self.assertIn("Schlüssel", str(cm.exception))

    def test_full_text_limit(self):
        t = claude_writer.full_text("x" * 2300, ["a"])
        self.assertEqual(len(t), 2200)
        self.assertEqual(claude_writer.full_text("Hi", ["a", "b"]), "Hi\n\n#a #b")


class TestWeb(Base):
    def setUp(self):
        super().setUp()
        self.srv, self.app = web.make_server(self.store, 0)
        self.app.port = self.srv.server_address[1]
        self.app.agent.writer = StubWriter()
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.base = f"http://localhost:{self.app.port}"

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()
        super().tearDown()

    def req(self, path, data=None, headers=None, method=None, raw=False):
        h = {"X-TTAgent": "1"} if data is not None or method else {}
        h.update(headers or {})
        body = data if raw else (json.dumps(data).encode() if data is not None else None)
        r = urllib.request.Request(self.base + path, data=body, headers=h, method=method)
        opener = urllib.request.build_opener(NoRedirect)
        try:
            with opener.open(r, timeout=10) as resp:
                return resp.status, resp.read(), resp.headers
        except urllib.error.HTTPError as e:
            return e.code, e.read(), e.headers

    def test_state_and_secrets_masked(self):
        self.store.update_settings({"anthropic_api_key": "sk-ant-geheim1234"})
        code, body, _ = self.req("/api/state")
        st = json.loads(body)
        self.assertEqual(code, 200)
        self.assertEqual(st["settings"]["anthropic_api_key"], "••••1234")
        self.assertNotIn("geheim", body.decode())
        # maskierter Wert zurückgeschickt -> Schlüssel bleibt
        self.req("/api/settings", {"anthropic_api_key": "••••1234", "max_posts_per_day": "3"})
        self.assertEqual(self.store.settings["anthropic_api_key"], "sk-ant-geheim1234")
        self.assertEqual(self.store.settings["max_posts_per_day"], 3)

    def test_csrf_and_host(self):
        code, _, _ = self.req("/api/settings", {"mode": "direct"}, headers={"X-TTAgent": "0"})
        self.assertEqual(code, 403)
        code, _, _ = self.req("/api/state", headers={"Host": "evil.example:80"})
        self.assertEqual(code, 403)
        self.assertEqual(self.store.settings["mode"], "inbox")

    def test_validation(self):
        self.assertEqual(self.req("/api/settings", {"mode": "hack"})[0], 400)
        self.req("/api/settings", {"schedule": {"times": ["7:00", "07:30", "25:00", "18:00"], "days": [0, 9, "3"]}})
        self.assertEqual(self.store.settings["schedule"], {"times": ["07:30", "18:00"], "days": [0, 3]})

    def test_upload_edit_media_delete(self):
        data = b"\x00\x01" * 3000
        code, body, _ = self.req("/api/upload?name=..%2F..%2Fevil.mp4&note=Hallo", data, raw=True)
        self.assertEqual(code, 200, body)
        item = json.loads(body)["item"]
        self.assertEqual(item["original_name"], "evil.mp4")
        self.assertTrue(self.store.media_path(item).is_relative_to(self.store.media_dir))
        self.assertEqual(self.req("/api/upload?name=x.exe", b"1", raw=True)[0], 400)
        # Range-Anfrage fürs Vorschauvideo
        code, part, hdr = self.req(f"/media/{item['id']}", headers={"Range": "bytes=10-19"})
        self.assertEqual((code, part, hdr["Content-Range"]), (206, data[10:20], "bytes 10-19/6000"))
        # Text bearbeiten + freigeben
        code, body, _ = self.req(f"/api/items/{item['id']}", {"caption": "Neu", "hashtags": "#a, b", "status": "freigegeben"})
        got = json.loads(body)["item"]
        self.assertEqual((got["caption"], got["hashtags"], got["status"]), ("Neu", ["a", "b"], "freigegeben"))
        self.assertEqual(self.req(f"/api/items/{item['id']}", {"status": "gepostet"})[0], 400)
        self.assertEqual(self.req(f"/api/items/{item['id']}/delete", {})[0], 200)
        self.assertEqual(self.store.items, [])
        self.assertEqual(list(self.store.media_dir.iterdir()), [])

    def test_post_now(self):
        self.connect()
        self.app.agent.tiktok.wait_done = lambda pid: {}
        code, body, _ = self.req("/api/upload?name=a.mp4", b"1" * 500, raw=True)
        iid = json.loads(body)["item"]["id"]
        self.store.update_item(iid, caption="Hi", status="text_fertig")
        self.assertEqual(self.req(f"/api/items/{iid}/post", {})[0], 200)
        for _ in range(50):
            if self.store.get(iid)["status"] == "gepostet":
                break
            time.sleep(0.05)
        self.assertEqual(self.store.get(iid)["status"], "gepostet", self.store.get(iid)["error"])

    def test_oauth_flow(self):
        code, _, hdr = self.req("/connect")
        self.assertEqual(code, 302)
        q = urllib.parse.parse_qs(urllib.parse.urlsplit(hdr["Location"]).query)
        self.assertEqual(q["client_key"], ["ck"])
        self.assertEqual(q["redirect_uri"], [f"http://localhost:{self.app.port}/callback/"])
        # falscher state wird abgewiesen
        self.assertEqual(self.req("/callback/?code=x&state=falsch")[0], 400)
        code, _, hdr = self.req(f"/callback/?code=good&state={q['state'][0]}")
        self.assertEqual((code, hdr["Location"]), (302, "/"))
        self.assertTrue(self.app.tiktok.connected())
        self.assertEqual(self.store.meta["user"]["display_name"], "testkanal")
        st = json.loads(self.req("/api/state")[1])
        self.assertTrue(st["connected"])
        # state nur einmal gültig
        self.assertEqual(self.req(f"/callback/?code=good&state={q['state'][0]}")[0], 400)

    def test_index(self):
        code, body, _ = self.req("/")
        self.assertEqual(code, 200)
        self.assertIn(b"TikTok", body)


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


if __name__ == "__main__":
    unittest.main()
