"""Tests ohne echte Konten: ein nachgebauter Server spielt TikTok, Meta (Facebook/Instagram) und Google/YouTube."""

import copy
import datetime as dt
import json
import os
import shutil
import subprocess
import sys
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

from agent import analytics, claude_writer, scheduler, web
from agent.platforms import meta, tiktok, youtube
from agent.store import DEFAULT_SETTINGS, Store


class Fake(BaseHTTPRequestHandler):
    """Ein Server für alle Plattformen; Präfixe: /tt, /graph, /gvideo, /rupload, /google, /yt, /ytup."""
    calls: list = []
    uploads: dict = {}
    tt_status: list = []
    ig_status: list = []
    fail: dict = {}

    def log_message(self, *a):
        pass

    def _send(self, code, data, headers=None):
        body = json.dumps(data).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def _body(self) -> bytes:
        if self.headers.get("Transfer-Encoding") == "chunked":
            out = b""
            while True:
                n = int(self.rfile.readline().strip(), 16)
                if n == 0:
                    self.rfile.readline()
                    return out
                out += self.rfile.read(n)
                self.rfile.readline()
        return self.rfile.read(int(self.headers.get("Content-Length") or 0))

    def _route(self, method):
        raw = self._body() if method in ("POST", "PUT") else b""
        u = urllib.parse.urlsplit(self.path)
        q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        Fake.calls.append((method, u.path, q, dict(self.headers), raw))
        port = self.server.server_address[1]
        base = f"http://127.0.0.1:{port}"
        p = u.path
        if p in Fake.fail:
            code, body = Fake.fail[p]
            return self._send(code, body)

        # ---------------- TikTok ----------------
        if p == "/tt/v2/oauth/token/":
            f = {k: v[0] for k, v in urllib.parse.parse_qs(raw.decode()).items()}
            return self._send(200, {"access_token": f"tt-{f['grant_type']}", "refresh_token": "r", "expires_in": 86400,
                                    "refresh_expires_in": 9e6, "open_id": "o"})
        if p == "/tt/v2/user/info/":
            return self._send(200, {"data": {"user": {"display_name": "ttkanal", "follower_count": 1200,
                                                      "likes_count": 5000, "video_count": 3}}, "error": {"code": "ok"}})
        if p == "/tt/v2/post/publish/creator_info/query/":
            return self._send(200, {"data": {"privacy_level_options": ["SELF_ONLY"], "max_video_post_duration_sec": 600},
                                    "error": {"code": "ok"}})
        if p.startswith("/tt/v2/post/publish/") and p.endswith("/init/"):
            return self._send(200, {"data": {"publish_id": "pub1", "upload_url": f"{base}/ttup/pub1"}, "error": {"code": "ok"}})
        if p == "/ttup/pub1":
            Fake.uploads.setdefault("tiktok", []).append((self.headers.get("Content-Range"), len(raw)))
            return self._send(201, {})
        if p == "/tt/v2/post/publish/status/fetch/":
            st = Fake.tt_status.pop(0) if Fake.tt_status else "SEND_TO_USER_INBOX"
            return self._send(200, {"data": {"status": st}, "error": {"code": "ok"}})
        if p == "/tt/v2/video/list/":
            now = int(time.time())
            vids = [{"id": f"v{i}", "title": f"Video {i}", "create_time": now - i * 86400 - 3600 * i,
                     "share_url": f"https://tt/v{i}", "view_count": 1000 * (i + 1), "like_count": 50 * (i + 1),
                     "comment_count": 5, "share_count": 2} for i in range(3)]
            return self._send(200, {"data": {"videos": vids, "has_more": False}, "error": {"code": "ok"}})

        # ---------------- Meta ----------------
        if p == "/graph/oauth/access_token":
            if q.get("grant_type") == "fb_exchange_token":
                return self._send(200, {"access_token": "user-long", "expires_in": 5184000})
            return self._send(200, {"access_token": "user-short"})
        if p == "/graph/me/accounts":
            return self._send(200, {"data": [{"id": "page1", "name": "Meine Seite", "access_token": "page-tok",
                                              "instagram_business_account": {"id": "ig1", "username": "meinig"}}]})
        if p == "/graph/page1/photos":
            Fake.uploads.setdefault("fb_photos", []).append((self.headers.get("Content-Type"), raw))
            if b'name="published"\r\n\r\nfalse' in raw:
                return self._send(200, {"id": "photo_tmp"})
            return self._send(200, {"id": "photo1", "post_id": "page1_99"})
        if p == "/graph/photo_tmp":
            if method == "DELETE":
                Fake.uploads["deleted"] = True
                return self._send(200, {"success": True})
            return self._send(200, {"images": [{"width": 320, "source": "https://cdn/klein.jpg"},
                                               {"width": 1080, "source": "https://cdn/gross.jpg"}]})
        if p == "/graph/page1/video_reels":
            f = {k: v[0] for k, v in urllib.parse.parse_qs(raw.decode()).items()}
            if f["upload_phase"] == "start":
                return self._send(200, {"video_id": "fbvid1"})
            Fake.uploads["fb_finish"] = f
            return self._send(200, {"success": True, "post_id": "page1_1"})
        if p.startswith("/rupload/video-upload/"):
            Fake.uploads["facebook"] = (self.headers.get("Authorization"), self.headers.get("file_size"), len(raw))
            return self._send(200, {"success": True})
        if p == "/gvideo/page1/videos":
            Fake.uploads["fb_video"] = (self.headers.get("Content-Type"), raw)
            return self._send(200, {"id": "fbv2"})
        if p == "/graph/ig1/media":
            if method == "POST":
                f = {k: v[0] for k, v in urllib.parse.parse_qs(raw.decode()).items()}
                Fake.uploads["ig_create"] = (q, f)
                return self._send(200, {"id": "cont1", "uri": f"{base}/rupload/ig-api-upload/v27.0/cont1"})
            return self._send(200, {"data": [{"id": "m1", "caption": "Reel eins", "timestamp": "2026-12-01T18:05:00+0000",
                                              "permalink": "https://ig/m1", "like_count": 40, "comments_count": 4}]})
        if p == "/rupload/ig-api-upload/v27.0/cont1":
            Fake.uploads["instagram"] = (self.headers.get("Authorization"), self.headers.get("offset"), len(raw))
            return self._send(200, {"success": True})
        if p == "/graph/cont1":
            st = Fake.ig_status.pop(0) if Fake.ig_status else "FINISHED"
            return self._send(200, {"status_code": st, "status": st})
        if p == "/graph/ig1/media_publish":
            return self._send(200, {"id": "igmedia1"})
        if p == "/graph/igmedia1":
            return self._send(200, {"permalink": "https://instagram.com/reel/x"})
        if p == "/graph/ig1":
            return self._send(200, {"username": "meinig", "followers_count": 800, "media_count": 1})
        if p == "/graph/m1/insights":
            return self._send(200, {"data": [{"name": "views", "values": [{"value": 900}]},
                                             {"name": "shares", "values": [{"value": 7}]}]})
        if p == "/graph/page1":
            return self._send(200, {"name": "Meine Seite", "followers_count": 300})
        if p == "/graph/page1/posts":
            return self._send(200, {"data": [{"id": "p1", "message": "Hallo", "created_time": "2026-12-02T09:00:00+0000",
                                              "reactions": {"summary": {"total_count": 12}},
                                              "comments": {"summary": {"total_count": 3}}, "shares": {"count": 1}}]})

        # ---------------- Google / YouTube ----------------
        if p == "/google/token":
            f = {k: v[0] for k, v in urllib.parse.parse_qs(raw.decode()).items()}
            out = {"access_token": f"yt-{f['grant_type']}", "expires_in": 3600}
            if f["grant_type"] == "authorization_code":
                out["refresh_token"] = "yt-refresh"
            return self._send(200, out)
        if p == "/yt/channels":
            return self._send(200, {"items": [{"snippet": {"title": "Mein Kanal"},
                                               "statistics": {"subscriberCount": "450", "viewCount": "9000", "videoCount": "2"},
                                               "contentDetails": {"relatedPlaylists": {"uploads": "UU1"}}}]})
        if p == "/yt/playlistItems":
            return self._send(200, {"items": [{"contentDetails": {"videoId": "y1"}}]})
        if p == "/yt/videos":
            return self._send(200, {"items": [{"id": "y1", "snippet": {"title": "Short eins", "publishedAt": "2026-12-03T17:00:00Z"},
                                               "statistics": {"viewCount": "3000", "likeCount": "100", "commentCount": "9"}}]})
        if p == "/ytup":
            Fake.uploads["yt_init"] = (q, json.loads(raw), self.headers.get("X-Upload-Content-Length"))
            return self._send(200, {}, {"Location": f"{base}/ytsession/abc"})
        if p == "/ytsession/abc":
            Fake.uploads["youtube"] = len(raw)
            return self._send(200, {"id": "ytvid1", "status": {"privacyStatus": "private"}})
        self._send(404, {"error": {"code": "not_found", "message": p}})

    def do_GET(self):
        self._route("GET")

    def do_POST(self):
        self._route("POST")

    def do_PUT(self):
        self._route("PUT")

    def do_DELETE(self):
        self._route("DELETE")


class StubWriter:
    WriterError = claude_writer.WriterError

    def __init__(self, fail=False):
        self.fail = fail

    def write_texts(self, settings, frames, filename, note, duration, targets, kind="video"):
        self.kind = kind
        if self.fail:
            raise claude_writer.WriterError("Claude-Zugang ungültig")
        texts = {t: {"caption": f"{t}-Text zu {filename}", "hashtags": ["test"]} for t in targets}
        if "youtube" in texts:
            texts["youtube"]["title"] = "Titel"
        return {"texts": texts, "reason": "kurz"}

    def analyze(self, settings, summary):
        self.summary = summary
        return {"summary": "Gut.", "highlights": ["a"], "improvements": ["b"], "best_times": "abends", "next_ideas": ["c"]}


class Base(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.srv = ThreadingHTTPServer(("127.0.0.1", 0), Fake)
        threading.Thread(target=cls.srv.serve_forever, daemon=True).start()
        b = f"http://127.0.0.1:{cls.srv.server_address[1]}"
        tiktok.API, tiktok.AUTH_URL = f"{b}/tt", f"{b}/ttauth"
        meta.GRAPH, meta.GRAPH_VIDEO, meta.RUPLOAD, meta.DIALOG = f"{b}/graph", f"{b}/gvideo", f"{b}/rupload", f"{b}/fbdialog"
        youtube.TOKEN_URL, youtube.API, youtube.UPLOAD, youtube.AUTH_URL = f"{b}/google/token", f"{b}/yt", f"{b}/ytup", f"{b}/gauth"
        cls.base = b

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()

    def setUp(self):
        Fake.calls, Fake.uploads, Fake.tt_status, Fake.ig_status, Fake.fail = [], {}, [], [], {}
        self.tmp = tempfile.TemporaryDirectory()
        self.store = Store(self.tmp.name)
        self.store.update_settings({"text_source": "api", "tiktok_client_key": "ck", "tiktok_client_secret": "cs",
                                    "meta_app_id": "app", "meta_app_secret": "sec",
                                    "google_client_id": "gid", "google_client_secret": "gsec"})

    def tearDown(self):
        self.tmp.cleanup()

    def connect_all(self):
        far = time.time() + 3600
        self.store.save_token("tiktok", {"access_token": "tt", "refresh_token": "r", "expires_at": far, "refresh_expires_at": far * 2})
        self.store.save_token("meta", {"access_token": "u", "pages": [{"id": "page1", "name": "Meine Seite", "access_token": "page-tok",
                                                                        "instagram_business_account": {"id": "ig1", "username": "meinig"}}]})
        self.store.save_token("youtube", {"access_token": "yt", "refresh_token": "rr", "expires_at": far})

    def video(self, size=3000, name="clip.mp4", targets=None):
        dest = self.store.media_dir / ("v_" + name)
        dest.write_bytes(b"\x01" * size)
        return self.store.add_item(dest, name, "Notiz", targets)

    def agent(self, now=None, writer=None):
        a = scheduler.Agent(self.store, writer=writer or StubWriter(), clock=lambda: now or dt.datetime.now())
        a.platforms["tiktok"].wait_done.__func__  # existiert
        return a


# ======================= Einheiten =======================
class TestBasics(unittest.TestCase):
    def test_chunks(self):
        MB = tiktok.MB
        self.assertEqual(tiktok.plan_chunks(3 * MB), (3 * MB, 1))
        for size in (11 * MB, 700 * MB, 4000 * MB):
            c, n = tiktok.plan_chunks(size)
            self.assertTrue(5 * MB <= c <= 64 * MB and size - c * (n - 1) <= 128 * MB and n <= 1000)

    def test_pkce(self):
        from agent.platforms.base import pkce
        v, c = pkce(hex_challenge=True)
        self.assertRegex(c, r"^[0-9a-f]{64}$")
        v, c = pkce()
        self.assertRegex(c, r"^[A-Za-z0-9_-]{43}$")

    def test_full_text(self):
        self.assertEqual(claude_writer.full_text("tiktok", {"caption": "Hi", "hashtags": ["a"]}), "Hi\n\n#a")
        self.assertIn("#Shorts", claude_writer.full_text("youtube", {"caption": "x", "hashtags": []}, True))
        self.assertEqual(len(claude_writer.full_text("instagram", {"caption": "x" * 3000, "hashtags": []})), 2200)
        self.assertEqual(youtube.clean_title("a <b> " + "x" * 200)[-1], "…")

    def test_due_slot(self):
        s = {"schedule": {"times": ["18:00"], "days": list(range(7))}}
        now = dt.datetime(2026, 12, 7, 18, 5)
        self.assertEqual(scheduler.due_slot(s, None, now), dt.datetime(2026, 12, 7, 18))
        self.assertIsNone(scheduler.due_slot(s, "2026-12-07T18:00:00", now))
        self.assertIsNone(scheduler.due_slot(s, None, dt.datetime(2026, 12, 7, 21)))

    def test_migration_from_tiktok_agent(self):
        with tempfile.TemporaryDirectory() as d:
            Path(d, "state.json").write_text(json.dumps({
                "settings": {"mode": "direct", "privacy_level": "PUBLIC_TO_EVERYONE"},
                "items": [{"id": "abcabcabcabc", "file": "x.mp4", "original_name": "x.mp4", "status": "freigegeben",
                           "caption": "Hallo", "hashtags": ["a"], "created": 1}]}))
            Path(d, "tiktok_token.json").write_text('{"access_token": "alt"}')
            s = Store(d)
            self.assertEqual((s.settings["tiktok_mode"], s.settings["tiktok_privacy"]), ("direct", "PUBLIC_TO_EVERYONE"))
            it = s.items[0]
            self.assertEqual((it["targets"], it["texts"]["tiktok"]["caption"]), (["tiktok"], "Hallo"))
            self.assertEqual(s.load_token("tiktok")["access_token"], "alt")


class FakeClient:
    def __init__(self, data, stop="end_turn"):
        self.kw = None
        resp = types.SimpleNamespace(stop_reason=stop, content=[types.SimpleNamespace(type="text", text=json.dumps(data))])
        outer = self

        class M:
            def create(self, **kw):
                outer.kw = kw
                return resp
        self.messages = M()
        self.beta = types.SimpleNamespace(messages=M())


class TestWriter(unittest.TestCase):
    def settings(self, **kw):
        s = copy.deepcopy(DEFAULT_SETTINGS)
        s["persona"]["fixed_hashtags"] = "#fyp"
        s.update(kw)
        return s

    def test_texts_per_platform(self):
        c = FakeClient({"tiktok": {"caption": " Krass ", "hashtags": ["#Auto"]},
                        "youtube": {"title": "T" * 120, "caption": "Beschreibung", "hashtags": ["a", "b"]},
                        "reason": "r"})
        r = claude_writer.write_texts(self.settings(), [b"\xff\xd8"], "a.mp4", "BMW", 9.0, ["tiktok", "youtube"], client=c)
        self.assertEqual(r["texts"]["tiktok"], {"caption": "Krass", "hashtags": ["fyp", "Auto"]})
        self.assertEqual(len(r["texts"]["youtube"]["title"]), 100)
        schema = c.kw["output_config"]["format"]["schema"]
        self.assertEqual(set(schema["required"]), {"tiktok", "youtube", "reason"})
        self.assertIn("title", schema["properties"]["youtube"]["properties"])
        self.assertNotIn("title", schema["properties"]["tiktok"]["properties"])
        self.assertEqual(c.kw["fallbacks"], "default")
        self.assertNotIn("thinking", c.kw)

    def test_analysis_and_refusal(self):
        data = {"summary": "s", "highlights": [], "improvements": [], "best_times": "b", "next_ideas": []}
        c = FakeClient(data)
        self.assertEqual(claude_writer.analyze(self.settings(model="claude-haiku-5-5"), {"x": 1}, client=c), data)
        self.assertNotIn("fallbacks", c.kw)
        with self.assertRaises(claude_writer.WriterError):
            claude_writer.write_texts(self.settings(), [], "a", "", None, ["tiktok"], client=FakeClient({}, "refusal"))


# ======================= Plattformen =======================
class TestPlatforms(Base):
    def setUp(self):
        super().setUp()
        self.connect_all()
        self.a = self.agent()
        self.path = Path(self.tmp.name) / "film.mp4"
        self.path.write_bytes(b"\x02" * 5000)
        self.text = {"caption": "Text", "hashtags": ["a"], "title": "Titel", "full": "Text\n\n#a"}

    def test_tiktok_publish_inbox(self):
        Fake.tt_status = ["PROCESSING_UPLOAD"]
        self.a.platforms["tiktok"].wait_done.__self__  # gebunden
        tt = self.a.platforms["tiktok"]
        orig = tt.wait_done
        tt.wait_done = lambda pid: orig(pid, sleep=lambda s: None)
        r = tt.publish(self.path, self.text)
        self.assertEqual(r["id"], "pub1")
        self.assertIn("Entwurf", r["note"])
        self.assertEqual(Fake.uploads["tiktok"], [("bytes 0-4999/5000", 5000)])
        self.assertTrue(any(c[1].endswith("/inbox/video/init/") for c in Fake.calls))

    def test_tiktok_direct_privacy_mismatch(self):
        self.store.update_settings({"tiktok_mode": "direct", "tiktok_privacy": "PUBLIC_TO_EVERYONE"})
        with self.assertRaises(Exception) as cm:
            self.a.platforms["tiktok"].publish(self.path, self.text)
        self.assertIn("Sichtbarkeit", str(cm.exception))

    def test_facebook_reel(self):
        r = self.a.platforms["facebook"].publish(self.path, self.text)
        self.assertEqual(r["url"], "https://www.facebook.com/reel/fbvid1")
        self.assertEqual(Fake.uploads["facebook"], ("OAuth page-tok", "5000", 5000))
        self.assertEqual(Fake.uploads["fb_finish"]["description"], "Text\n\n#a")
        self.assertEqual(Fake.uploads["fb_finish"]["video_state"], "PUBLISHED")

    def test_facebook_video_multipart(self):
        self.store.update_settings({"facebook_format": "video"})
        r = self.a.platforms["facebook"].publish(self.path, self.text)
        self.assertEqual(r["id"], "fbv2")
        ctype, raw = Fake.uploads["fb_video"]
        self.assertIn("multipart/form-data", ctype)
        self.assertIn(b'name="source"; filename="film.mp4"', raw)
        self.assertIn(b"\x02" * 5000, raw)
        self.assertIn(b"page-tok", raw)

    def test_instagram_reel(self):
        Fake.ig_status = ["IN_PROGRESS"]
        r = self.a.platforms["instagram"].publish(self.path, self.text, sleep=lambda s: None)
        self.assertEqual(r, {"id": "igmedia1", "url": "https://instagram.com/reel/x", "note": ""})
        q, f = Fake.uploads["ig_create"]
        self.assertEqual((q["upload_type"], f["media_type"], f["caption"]), ("resumable", "REELS", "Text\n\n#a"))
        self.assertEqual(Fake.uploads["instagram"], ("OAuth page-tok", "0", 5000))

    def test_instagram_processing_error(self):
        Fake.ig_status = ["ERROR"]
        with self.assertRaises(Exception) as cm:
            self.a.platforms["instagram"].publish(self.path, self.text, sleep=lambda s: None)
        self.assertIn("verarbeiten", str(cm.exception))

    def test_youtube_upload(self):
        r = self.a.platforms["youtube"].publish(self.path, self.text)
        self.assertEqual(r["url"], "https://youtube.com/shorts/ytvid1")
        self.assertIn("privat", r["note"])
        q, body, size = Fake.uploads["yt_init"]
        self.assertEqual((q["uploadType"], size), ("resumable", "5000"))
        self.assertEqual((body["snippet"]["title"], body["status"]["privacyStatus"]), ("Titel", "public"))
        self.assertEqual(Fake.uploads["youtube"], 5000)

    def test_youtube_refresh_keeps_refresh_token(self):
        self.store.save_token("youtube", {"access_token": "old", "refresh_token": "keep", "expires_at": time.time() + 10})
        self.assertEqual(self.a.platforms["youtube"].access_token(), "yt-refresh_token")
        self.assertEqual(self.store.load_token("youtube")["refresh_token"], "keep")

    def test_meta_error_hint(self):
        Fake.fail["/graph/page1/video_reels"] = (400, {"error": {"code": 190, "message": "expired"}})
        with self.assertRaises(Exception) as cm:
            self.a.platforms["facebook"].publish(self.path, self.text)
        self.assertIn("neu verbinden", str(cm.exception))

    def test_stats_all_platforms(self):
        errors = analytics.refresh(self.store, self.a.platforms)
        self.assertEqual(errors, {})
        st = self.store.load_stats()
        self.assertEqual({k: v["followers"] for k, v in st["accounts"].items()},
                         {"tiktok": 1200, "instagram": 800, "youtube": 450, "facebook": 300})
        self.assertEqual(st["posts"]["instagram"][0]["views"], 900)
        self.assertEqual(st["posts"]["facebook"][0]["likes"], 12)
        self.assertEqual(st["posts"]["youtube"][0]["views"], 3000)
        dash = analytics.dashboard(st, 3650)
        self.assertEqual(dash["totals"]["followers"], 2750)
        self.assertEqual(dash["top_posts"][0]["perf"], max(p["perf"] for p in dash["top_posts"]))
        self.assertGreater(dash["best_times"]["posts"], 0)
        csv = analytics.csv_export(st, 3650)
        self.assertTrue(csv.startswith("﻿Plattform;Datum"))
        self.assertIn("Instagram;", csv)
        html = analytics.report_html(dash, {"summary": "S", "highlights": ["h"], "improvements": ["i"],
                                            "best_times": "b", "next_ideas": ["n"]})
        self.assertIn("Einschätzung von Claude", html)
        self.assertIn("Meine Seite", html)

    def test_history_one_entry_per_day(self):
        analytics.refresh(self.store, self.a.platforms)
        analytics.refresh(self.store, self.a.platforms)
        self.assertEqual(len(self.store.load_stats()["history"]["tiktok"]), 1)


# ======================= Agent =======================
class TestAgent(Base):
    def setUp(self):
        super().setUp()
        self.connect_all()

    def make(self, now, writer=None):
        a = scheduler.Agent(self.store, writer=writer or StubWriter(), clock=lambda: now)
        tt = a.platforms["tiktok"]
        orig = tt.wait_done
        tt.wait_done = lambda pid: orig(pid, sleep=lambda s: None)
        a.platforms["instagram"].publish.__func__  # noqa
        ig = a.platforms["instagram"]
        ig_pub = ig.publish
        ig.publish = lambda path, text, on_progress=None: ig_pub(path, text, on_progress, sleep=lambda s: None)
        return a

    def test_multi_platform_flow(self):
        it = self.video(targets=["tiktok", "instagram", "youtube", "facebook"])
        a = self.make(dt.datetime.now().replace(hour=12, minute=0))
        a.tick()
        got = self.store.get(it["id"])
        self.assertEqual(got["status"], "text_fertig")
        self.assertEqual(set(got["texts"]), {"tiktok", "instagram", "youtube", "facebook"})
        self.store.update_item(it["id"], status="freigegeben")
        a.clock = lambda: dt.datetime.now().replace(hour=18, minute=1)
        a.tick()
        got = self.store.get(it["id"])
        self.assertEqual(got["status"], "gepostet", got["results"])
        self.assertEqual(got["results"]["instagram"]["url"], "https://instagram.com/reel/x")
        self.assertEqual(a.posts_today(), 1)

    def test_partial_failure_and_retry(self):
        it = self.video(targets=["facebook", "youtube"])
        self.store.update_item(it["id"], status="freigegeben", texts={"facebook": {"caption": "x", "hashtags": []},
                                                                      "youtube": {"caption": "y", "hashtags": [], "title": "t"}})
        Fake.fail["/ytup"] = (403, {"error": {"errors": [{"reason": "quotaExceeded"}], "message": "q"}})
        a = self.make(dt.datetime.now())
        got = a.post(it["id"])
        self.assertEqual(got["status"], "teilweise")
        self.assertIn("kontingent", got["results"]["youtube"]["error"])
        Fake.fail = {}
        n_fb = sum(1 for c in Fake.calls if c[1] == "/graph/page1/video_reels")
        got = a.post(it["id"])
        self.assertEqual(got["status"], "gepostet")
        self.assertEqual(sum(1 for c in Fake.calls if c[1] == "/graph/page1/video_reels"), n_fb)  # Facebook nicht doppelt

    def test_scheduled_item(self):
        now = dt.datetime(2026, 12, 7, 10, 0)
        it = self.video(targets=["facebook"])
        self.store.update_item(it["id"], status="freigegeben", scheduled_at=(now + dt.timedelta(hours=1)).timestamp(),
                               texts={"facebook": {"caption": "x", "hashtags": []}})
        a = self.make(now)
        a.tick()
        self.assertEqual(self.store.get(it["id"])["status"], "freigegeben")
        a.clock = lambda: now + dt.timedelta(hours=1, minutes=1)
        a.tick()
        self.assertEqual(self.store.get(it["id"])["status"], "gepostet")

    def test_missed_scheduled_item(self):
        now = dt.datetime(2026, 12, 7, 10, 0)
        it = self.video(targets=["facebook"])
        self.store.update_item(it["id"], status="freigegeben", scheduled_at=(now - dt.timedelta(hours=20)).timestamp())
        self.make(now).tick()
        got = self.store.get(it["id"])
        self.assertEqual((got["status"], got["scheduled_at"]), ("text_fertig", None))
        self.assertIn("verpasst", got["error"])

    def test_daily_limit(self):
        self.store.update_settings({"auto_approve": True, "max_posts_per_day": 1,
                                    "schedule": {"times": ["10:00", "18:00"], "days": list(range(7))}})
        a1, a2 = self.video(name="a.mp4", targets=["facebook"]), self.video(name="b.mp4", targets=["facebook"])
        ag = self.make(dt.datetime.now().replace(hour=10, minute=1))
        ag.tick()
        ag.clock = lambda: dt.datetime.now().replace(hour=18, minute=1)
        ag.tick()
        self.assertEqual([self.store.get(i["id"])["status"] for i in (a1, a2)], ["gepostet", "freigegeben"])

    def test_writer_error(self):
        it = self.video()
        self.make(dt.datetime(2026, 12, 7, 12), StubWriter(fail=True)).tick()
        self.assertEqual(self.store.get(it["id"])["status"], "fehler")

    def test_weekly_report(self):
        w = StubWriter()
        a = self.make(dt.datetime(2026, 12, 7, 9, 0), w)  # Montag
        name = a.weekly_report(dt.datetime(2026, 12, 7, 9, 0))
        self.assertEqual(name, "wochenbericht-2026-12-07.html")
        self.assertIn("Gut.", (self.store.report_dir / name).read_text("utf-8"))
        self.assertIn("plattformen", w.summary)
        self.assertIsNone(a.weekly_report(dt.datetime(2026, 12, 7, 10, 0)))  # nur einmal pro Woche
        self.assertIsNone(a.weekly_report(dt.datetime(2026, 12, 8, 9, 0)))   # nicht dienstags


# ======================= Weboberfläche =======================
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *a, **k):
        return None


class TestWeb(Base):
    def setUp(self):
        super().setUp()
        self.web, self.app = web.make_server(self.store, 0, scheduler.Agent(self.store, writer=StubWriter()))
        self.app.port = self.web.server_address[1]
        threading.Thread(target=self.web.serve_forever, daemon=True).start()
        self.url = f"http://localhost:{self.app.port}"

    def tearDown(self):
        self.web.shutdown()
        self.web.server_close()
        super().tearDown()

    def req(self, path, data=None, headers=None, raw=False):
        h = {"X-Zentrale": "1"} if data is not None else {}
        h.update(headers or {})
        body = data if raw else (json.dumps(data).encode() if data is not None else None)
        r = urllib.request.Request(self.url + path, data=body, headers=h)
        try:
            with urllib.request.build_opener(NoRedirect).open(r, timeout=10) as resp:
                return resp.status, resp.read(), resp.headers
        except urllib.error.HTTPError as e:
            return e.code, e.read(), e.headers

    def test_secrets_masked_and_kept(self):
        self.store.update_settings({"meta_app_secret": "geheim-9876"})
        st = json.loads(self.req("/api/state")[1])
        self.assertEqual(st["settings"]["meta_app_secret"], "••••9876")
        self.req("/api/settings", {"meta_app_secret": "••••9876", "default_targets": ["youtube", "x", "tiktok"]})
        self.assertEqual(self.store.settings["meta_app_secret"], "geheim-9876")
        self.assertEqual(self.store.settings["default_targets"], ["tiktok", "youtube"])

    def test_security(self):
        self.assertEqual(self.req("/api/settings", {"tiktok_mode": "direct"}, {"X-Zentrale": "0"})[0], 403)
        self.assertEqual(self.req("/api/state", headers={"Host": "evil.example"})[0], 403)
        self.assertEqual(self.req("/api/settings", {"youtube_privacy": "hack"})[0], 400)

    def test_upload_edit_schedule(self):
        code, body, _ = self.req("/api/upload?name=..%2Fx.mp4&targets=instagram,youtube,bogus", b"\0" * 2000, raw=True)
        item = json.loads(body)["item"]
        self.assertEqual((item["original_name"], item["targets"]), ("x.mp4", ["instagram", "youtube"]))
        iid = item["id"]
        # Freigeben ohne Text ist erlaubt (Bilder dürfen ohne Text gepostet werden)
        self.assertEqual(self.req(f"/api/items/{iid}", {"status": "freigegeben"})[0], 200)
        # Bild-Upload
        code, body, _ = self.req("/api/upload?name=foto.png", b"\x89PNG" + b"0" * 100, raw=True)
        self.assertEqual(json.loads(body)["item"]["kind"], "image")
        self.assertEqual(self.req("/api/upload?name=x.exe", b"1", raw=True)[0], 400)
        when = (dt.datetime.now() + dt.timedelta(days=1)).replace(microsecond=0)
        code, body, _ = self.req(f"/api/items/{iid}", {
            "texts": {"instagram": {"caption": "Hallo", "hashtags": "#a b"},
                      "youtube": {"caption": "Desc", "hashtags": "", "title": "T"}},
            "scheduled_at": when.isoformat(timespec="minutes"), "status": "freigegeben"})
        got = json.loads(body)["item"]
        self.assertEqual(code, 200, body)
        self.assertEqual(got["texts"]["instagram"]["hashtags"], ["a", "b"])
        self.assertEqual(got["scheduled_at"], when.replace(second=0).timestamp())
        self.assertEqual(self.req(f"/api/items/{iid}", {"scheduled_at": "2001-01-01T10:00"})[0], 400)
        code, part, hdr = self.req(f"/media/{iid}", headers={"Range": "bytes=0-9"})
        self.assertEqual((code, len(part)), (206, 10))
        self.assertEqual(self.req(f"/api/items/{iid}/post", {})[0], 400)  # nicht verbunden
        self.assertEqual(self.req(f"/api/items/{iid}/delete", {})[0], 200)

    def test_oauth_meta_and_youtube(self):
        code, _, hdr = self.req("/connect/instagram")
        self.assertEqual(code, 302)
        q = {k: v[0] for k, v in urllib.parse.parse_qs(urllib.parse.urlsplit(hdr["Location"]).query).items()}
        self.assertIn("instagram_content_publish", q["scope"])
        code, _, hdr = self.req(f"/callback/?code=abc&state={q['state']}")
        self.assertEqual((code, hdr["Location"]), (302, "/#verbindungen"))
        self.assertTrue(self.app.platforms["instagram"].connected())
        self.assertEqual(self.store.settings["meta_page_id"], "page1")
        self.assertEqual(self.store.meta["accounts"]["instagram"]["name"], "@meinig")
        # YouTube mit PKCE (base64url)
        code, _, hdr = self.req("/connect/youtube")
        q = {k: v[0] for k, v in urllib.parse.parse_qs(urllib.parse.urlsplit(hdr["Location"]).query).items()}
        self.assertEqual((q["access_type"], q["code_challenge_method"]), ("offline", "S256"))
        self.assertEqual(self.req(f"/callback/?code=c&state={q['state']}")[0], 302)
        self.assertEqual(self.store.load_token("youtube")["refresh_token"], "yt-refresh")
        self.assertEqual(self.store.meta["accounts"]["youtube"]["name"], "Mein Kanal")
        self.assertEqual(self.req(f"/callback/?code=c&state={q['state']}")[0], 400)  # state nur einmal

    def test_stats_report_csv(self):
        self.connect_all()
        self.assertEqual(json.loads(self.req("/api/stats/refresh", {})[1])["errors"], {})
        dash = json.loads(self.req("/api/stats?days=3650")[1])
        self.assertEqual(len(dash["platforms"]), 4)
        code, body, _ = self.req("/api/analyze", {"days": 30})
        self.assertEqual(code, 200, body)
        code, body, hdr = self.req("/export.csv?days=3650")
        self.assertEqual(code, 200)
        self.assertIn("attachment", hdr["Content-Disposition"])
        code, body, _ = self.req("/bericht?days=30")
        self.assertIn("Einschätzung von Claude".encode(), body)

    def test_index(self):
        code, body, _ = self.req("/")
        self.assertEqual(code, 200)
        self.assertIn(b"Social", body)


# ======================= Bilder, Claude-Abo, Selbst schreiben =======================
HAS_FFMPEG = bool(shutil.which("ffmpeg"))


def make_png(path: Path, w=640, h=800):
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"color=c=orange:s={w}x{h}", "-frames:v", "1",
                    str(path)], check=True)


class TestImages(Base):
    def setUp(self):
        super().setUp()
        self.connect_all()
        self.a = scheduler.Agent(self.store, writer=StubWriter())
        self.img = Path(self.tmp.name) / "foto.jpg"
        self.img.write_bytes(b"\xff\xd8\xff" + b"\x00" * 2000)
        self.text = {"caption": "Schönes Foto", "hashtags": ["a"], "full": "Schönes Foto\n\n#a"}

    def test_facebook_photo(self):
        r = self.a.platforms["facebook"].publish_image(self.img, self.text)
        self.assertEqual(r["url"], "https://www.facebook.com/page1_99")
        ctype, raw = Fake.uploads["fb_photos"][0]
        self.assertIn(b'name="message"\r\n\r\nSch\xc3\xb6nes Foto', raw)
        self.assertIn(b"Content-Type: image/jpeg", raw)

    def test_instagram_photo_via_unpublished_page_photo(self):
        r = self.a.platforms["instagram"].publish_image(self.img, self.text, sleep=lambda s: None)
        self.assertEqual(r["id"], "igmedia1")
        _, f = Fake.uploads["ig_create"]
        self.assertEqual((f["image_url"], f["caption"]), ("https://cdn/gross.jpg", "Schönes Foto\n\n#a"))
        self.assertNotIn("media_type", f)
        self.assertTrue(Fake.uploads.get("deleted"))  # Hilfsbild wieder gelöscht

    @unittest.skipUnless(HAS_FFMPEG, "ffmpeg fehlt")
    def test_tiktok_image_as_video(self):
        png = Path(self.tmp.name) / "bild.png"
        make_png(png)
        tt = self.a.platforms["tiktok"]
        orig = tt.wait_done
        tt.wait_done = lambda pid: orig(pid, sleep=lambda s: None)
        r = tt.publish_image(png, self.text)
        self.assertIn("kurzes Video", r["note"])
        video = png.with_suffix(".bild.mp4")
        out = subprocess.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries", "stream=width,height",
                              "-of", "csv=p=0", str(video)], capture_output=True, text=True).stdout.strip()
        self.assertEqual(out, "1080,1920")
        self.assertEqual(Fake.uploads["tiktok"][0][1], video.stat().st_size)

    def test_image_item_flow(self):
        dest = self.store.media_dir / "x.jpg"
        dest.write_bytes(self.img.read_bytes())
        it = self.store.add_item(dest, "x.jpg", kind="image")
        self.assertEqual(it["targets"], ["instagram", "facebook"])  # Standard für Bilder
        w = StubWriter()
        self.a.writer = w
        self.a.write_texts(it["id"])
        self.assertEqual(w.kind, "image")
        got = self.a.post(it["id"])
        self.assertEqual(got["status"], "gepostet", got["results"])


FAKE_CLAUDE = r"""#!/usr/bin/env python3
import json, os, sys
prompt = sys.stdin.read()
args = sys.argv[1:]
files = sorted(f for f in os.listdir(".") if f.startswith("bild"))
mode = os.environ.get("FAKE_CLAUDE_MODE", "ok")
if mode == "limit":
    print(json.dumps({"type": "result", "is_error": True, "result": "Claude usage limit reached"})); sys.exit(1)
data = {"facebook": {"caption": "Abo-Text", "hashtags": ["abo"]}, "reason": "r",
        "_debug": {"args": args, "files": files, "api_key_seen": "ANTHROPIC_API_KEY" in os.environ,
                   "mentions_files": all(f in prompt for f in files), "schema": "JSON-Schema" in prompt}}
print(json.dumps({"type": "result", "is_error": False, "result": "Hier:\n```json\n" + json.dumps(data) + "\n```"}))
"""


@unittest.skipIf(sys.platform == "win32", "Ersatz-claude nur für Unix")
class TestClaudeCode(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        exe = Path(self.tmp.name) / "claude"
        exe.write_text(FAKE_CLAUDE.replace("python3", sys.executable.replace("\\", "/"), 1))
        exe.chmod(0o755)
        self.old_path = os.environ["PATH"]
        os.environ["PATH"] = self.tmp.name + os.pathsep + self.old_path
        os.environ["ANTHROPIC_API_KEY"] = "sollte-nicht-weitergegeben-werden"
        self.s = copy.deepcopy(DEFAULT_SETTINGS)

    def tearDown(self):
        os.environ["PATH"] = self.old_path
        os.environ.pop("ANTHROPIC_API_KEY", None)
        os.environ.pop("FAKE_CLAUDE_MODE", None)
        self.tmp.cleanup()

    def test_uses_subscription_cli(self):
        self.assertEqual(self.s["text_source"], "claude_code")
        captured = {}
        orig = claude_writer._extract_json

        def spy(text):
            captured.update(orig(text))
            return captured
        claude_writer._extract_json = spy
        try:
            r = claude_writer.write_texts(self.s, [(b"\x89PNG", "image/png")], "f.png", "", None, ["facebook"], kind="image")
        finally:
            claude_writer._extract_json = orig
        self.assertEqual(r["texts"]["facebook"]["caption"], "Abo-Text")
        dbg = captured["_debug"]
        self.assertEqual(dbg["files"], ["bild1.png"])
        self.assertTrue(dbg["mentions_files"] and dbg["schema"])
        self.assertFalse(dbg["api_key_seen"])  # Abo statt API: Schlüssel wird nicht weitergegeben
        self.assertIn("-p", dbg["args"])
        self.assertIn("Read", dbg["args"])
        self.assertIn("--json-schema", dbg["args"])

    def test_limit_message(self):
        os.environ["FAKE_CLAUDE_MODE"] = "limit"
        with self.assertRaises(claude_writer.WriterError) as cm:
            claude_writer.analyze(self.s, {"x": 1})
        self.assertIn("Kontingent", str(cm.exception))

    def test_not_installed(self):
        os.environ["PATH"] = "/nonexistent"
        with self.assertRaises(claude_writer.WriterError) as cm:
            claude_writer.video_ideas(self.s)
        self.assertIn("nicht gefunden", str(cm.exception))


class TestManual(Base):
    def test_manual_mode_no_claude(self):
        self.store.update_settings({"text_source": "manual"})
        dest = self.store.media_dir / "m.jpg"
        dest.write_bytes(b"x")
        it = self.store.add_item(dest, "m.jpg", kind="image")
        self.assertEqual(it["status"], "text_fertig")
        w = StubWriter(fail=True)
        scheduler.Agent(self.store, writer=w).tick()  # darf Claude nicht aufrufen
        self.assertEqual(self.store.get(it["id"])["status"], "text_fertig")
        with self.assertRaises(claude_writer.WriterError):
            claude_writer.video_ideas(self.store.settings)


if __name__ == "__main__":
    unittest.main()


class TestAndroid(unittest.TestCase):
    """Android-Modus ohne Handy: Video-Encoder und App-Einstieg werden simuliert."""

    def test_image_to_video_uses_phone_encoder(self):
        import types
        from unittest import mock
        from agent import media
        calls = []

        class Enc:
            @staticmethod
            def make(src, dst, seconds):
                calls.append((src, seconds))
                Path(dst).write_bytes(b"mp4")
        fake_java = types.ModuleType("java")
        fake_java.jclass = lambda name: Enc
        with tempfile.TemporaryDirectory() as d, mock.patch.dict(sys.modules, {"java": fake_java}), \
                mock.patch.object(media, "ANDROID", True), mock.patch.object(media, "has_ffmpeg", lambda: False):
            img = Path(d) / "a.jpg"
            img.write_bytes(b"jpg")
            out = media.image_to_video(img)
            self.assertEqual(out.read_bytes(), b"mp4")
            self.assertEqual(calls[0][1], 6)
            self.assertFalse(out.with_suffix(".tmp.mp4").exists())
            self.assertTrue(media.can_image_video())

    def test_android_entry_starts_server_once(self):
        import socket
        from agent import android_main
        s = socket.socket(); s.bind(("127.0.0.1", 0)); port = s.getsockname()[1]; s.close()
        with tempfile.TemporaryDirectory() as d:
            android_main._app = None
            android_main.start(d, port)
            android_main.start(d, port)  # zweiter Aufruf darf nichts tun
            try:
                req = urllib.request.Request(f"http://localhost:{port}/api/state")
                state = json.loads(urllib.request.urlopen(req, timeout=5).read())
                self.assertIn("android", state)
                android_main.tick()
            finally:
                android_main._app.agent.stop()
                android_main._app = None
