"""Lokale Weboberfläche + Agent. Start: python -m agent  →  http://localhost:8766"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import mimetypes
import re
import secrets
import threading
import time
import urllib.parse
import uuid
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from . import __version__, claude_writer, media
from .scheduler import Agent, next_slot
from .store import STATUSES, Store
from .tiktok import PRIVACY_LABELS, TikTokClient, TikTokError, build_auth_url, make_pkce

STATIC = Path(__file__).parent / "static"
VIDEO_EXT = {".mp4", ".mov", ".webm"}
MAX_UPLOAD = 4 * 1024 ** 3
EDITABLE = {"caption", "hashtags", "note", "status"}


class App:
    def __init__(self, store: Store, port: int, agent: Agent | None = None):
        self.store = store
        self.port = port
        self.tiktok = agent.tiktok if agent else TikTokClient(store)
        self.agent = agent or Agent(store, self.tiktok)
        self.pending_auth: dict[str, tuple[str, float]] = {}  # state -> (verifier, zeit)
        self.lock = threading.Lock()

    @property
    def redirect_uri(self) -> str:
        return f"http://localhost:{self.port}/callback/"

    def state(self) -> dict:
        s = self.store
        nxt = next_slot(s.settings, dt.datetime.now())
        return {
            "version": __version__,
            "settings": s.public_settings(),
            "items": sorted(s.items, key=lambda i: i["created"], reverse=True),
            "log": s.log[-80:][::-1],
            "connected": self.tiktok.connected(),
            "user": s.meta.get("user"),
            "creator": s.meta.get("creator"),
            "next_slot": nxt.isoformat(timespec="minutes") if nxt else None,
            "posts_today": self.agent.posts_today(),
            "ffmpeg": media.has_ffmpeg(),
            "progress": self.agent.progress,
            "models": claude_writer.MODELS,
            "privacy_labels": PRIVACY_LABELS,
            "redirect_uri": self.redirect_uri,
            "claude_ready": bool(s.settings["anthropic_api_key"]),
        }

    def refresh_profile(self) -> None:
        try:
            self.store.meta["user"] = self.tiktok.user_info().get("user", {})
            self.store.meta["creator"] = self.tiktok.creator_info()
            self.store.save()
        except TikTokError as e:
            self.store.add_log(f"TikTok-Profil konnte nicht geladen werden: {e}", "error")


class Handler(BaseHTTPRequestHandler):
    app: App  # wird in make_server gesetzt
    server_version = "TikTokAgent"

    def log_message(self, fmt, *args):  # ruhige Konsole
        pass

    # ---------- Antworten ----------
    def _send(self, code: int, body: bytes, ctype: str, extra: dict | None = None):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("X-Frame-Options", "DENY")
        for k, v in (extra or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _json(self, data, code: int = 200):
        self._send(code, json.dumps(data, ensure_ascii=False).encode(), "application/json; charset=utf-8")

    def _err(self, msg: str, code: int = 400):
        self._json({"error": msg}, code)

    def _html(self, text: str, code: int = 200):
        self._send(code, text.encode(), "text/html; charset=utf-8")

    def _redirect(self, url: str):
        self.send_response(302)
        self.send_header("Location", url)
        self.send_header("Content-Length", "0")
        self.end_headers()

    # ---------- Sicherheit ----------
    def _host_ok(self) -> bool:
        host = (self.headers.get("Host") or "").lower()
        return host in {f"localhost:{self.app.port}", f"127.0.0.1:{self.app.port}"}

    def _csrf_ok(self) -> bool:
        # Nur die eigene Oberfläche setzt diesen Header; fremde Webseiten können das nicht ohne CORS.
        return self.headers.get("X-TTAgent") == "1"

    def _body_json(self) -> dict:
        n = int(self.headers.get("Content-Length") or 0)
        if n > 1_000_000:
            raise ValueError("Anfrage zu groß")
        data = json.loads(self.rfile.read(n) or b"{}")
        if not isinstance(data, dict):
            raise ValueError("JSON-Objekt erwartet")
        return data

    # ---------- Routing ----------
    def do_GET(self):
        if not self._host_ok():
            return self._err("Falscher Host", 403)
        url = urllib.parse.urlsplit(self.path)
        path, q = url.path, urllib.parse.parse_qs(url.query)
        if path in ("/", "/index.html"):
            return self._send(200, (STATIC / "index.html").read_bytes(), "text/html; charset=utf-8")
        if path == "/api/state":
            return self._json(self.app.state())
        if path == "/connect":
            return self._connect()
        if path == "/callback/":
            return self._callback(q)
        m = re.fullmatch(r"/media/([0-9a-f]{12})", path)
        if m:
            return self._media(m.group(1))
        self._err("Nicht gefunden", 404)

    do_HEAD = do_GET

    def do_POST(self):
        if not self._host_ok() or not self._csrf_ok():
            return self._err("Nicht erlaubt", 403)
        path = urllib.parse.urlsplit(self.path).path
        try:
            if path == "/api/upload":
                return self._upload()
            if path == "/api/settings":
                return self._settings(self._body_json())
            if path == "/api/ideas":
                return self._ideas(self._body_json())
            if path == "/api/disconnect":
                self.app.store.clear_token()
                self.app.store.meta.pop("user", None)
                self.app.store.meta.pop("creator", None)
                self.app.store.add_log("TikTok getrennt.")
                return self._json({"ok": True})
            if path == "/api/refresh-profile":
                self.app.refresh_profile()
                return self._json({"ok": True})
            m = re.fullmatch(r"/api/items/([0-9a-f]{12})(?:/(regenerate|post|delete))?", path)
            if m:
                return self._item(m.group(1), m.group(2))
        except (ValueError, json.JSONDecodeError) as e:
            return self._err(f"Ungültige Anfrage: {e}")
        self._err("Nicht gefunden", 404)

    # ---------- Aktionen ----------
    def _settings(self, patch: dict):
        allowed = set(self.app.store.settings)
        patch = {k: v for k, v in patch.items() if k in allowed}
        if "mode" in patch and patch["mode"] not in ("inbox", "direct"):
            return self._err("Ungültiger Modus")
        if "privacy_level" in patch and patch["privacy_level"] not in PRIVACY_LABELS:
            return self._err("Ungültige Sichtbarkeit")
        if "model" in patch and patch["model"] not in claude_writer.MODELS:
            return self._err("Unbekanntes Modell")
        if "max_posts_per_day" in patch:
            try:
                patch["max_posts_per_day"] = max(0, min(15, int(patch["max_posts_per_day"])))
            except (TypeError, ValueError):
                return self._err("Posts pro Tag muss eine Zahl sein")
        if "schedule" in patch:
            sch = patch["schedule"] or {}
            times = [t for t in sch.get("times", []) if re.fullmatch(r"([01]\d|2[0-3]):[0-5]\d", str(t))]
            days = sorted({int(d) for d in sch.get("days", []) if str(d).isdigit() and 0 <= int(d) <= 6})
            patch["schedule"] = {"times": sorted(set(times)), "days": days}
        old_mode = self.app.store.settings["mode"]
        self.app.store.update_settings(patch)
        if patch.get("mode") and patch["mode"] != old_mode and self.app.tiktok.connected():
            self.app.store.add_log("Modus geändert – bitte TikTok neu verbinden (andere Berechtigung).", "error")
        self._json({"ok": True, "settings": self.app.store.public_settings()})

    def _upload(self):
        q = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
        name = Path((q.get("name") or ["video.mp4"])[0]).name[:200]
        note = (q.get("note") or [""])[0][:1000]
        ext = Path(name).suffix.lower()
        if ext not in VIDEO_EXT:
            return self._err("Nur MP4, MOV oder WEBM.")
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0 or n > MAX_UPLOAD:
            return self._err("Datei leer oder größer als 4 GB.")
        target = self.app.store.media_dir / f"{uuid.uuid4().hex}{ext}"
        remaining = n
        with target.open("wb") as f:
            while remaining:
                chunk = self.rfile.read(min(1024 * 1024, remaining))
                if not chunk:
                    break
                f.write(chunk)
                remaining -= len(chunk)
        if remaining:
            target.unlink(missing_ok=True)
            return self._err("Upload abgebrochen.")
        item = self.app.store.add_item(target, name, note)
        self.app.store.add_log(f"Video hinzugefügt: „{name}“")
        self._json({"ok": True, "item": item})

    def _item(self, item_id: str, action: str | None):
        store, agent = self.app.store, self.app.agent
        item = store.get(item_id)
        if item is None:
            return self._err("Video nicht gefunden", 404)
        if action == "delete":
            if item["status"] == "wird_gepostet":
                return self._err("Wird gerade gepostet – bitte warten.")
            store.delete_item(item_id)
            return self._json({"ok": True})
        if item["status"] == "wird_gepostet":
            return self._err("Wird gerade gepostet – bitte warten.")
        if action == "regenerate":
            store.update_item(item_id, status="neu", error="")
            agent.run_now(agent.write_caption, item_id)
            return self._json({"ok": True})
        if action == "post":
            if not item["caption"] and store.settings["mode"] == "direct":
                return self._err("Noch kein Text – erst Text erstellen lassen oder selbst schreiben.")
            if not self.app.tiktok.connected():
                return self._err("TikTok ist nicht verbunden.")
            agent.run_now(agent.post, item_id)
            return self._json({"ok": True})
        patch = {k: v for k, v in self._body_json().items() if k in EDITABLE}
        if "status" in patch and patch["status"] not in ("text_fertig", "freigegeben"):
            return self._err("Ungültiger Status")
        if "hashtags" in patch:
            tags = patch["hashtags"]
            if isinstance(tags, str):
                tags = tags.replace(",", " ").split()
            patch["hashtags"] = claude_writer._clean_tags([str(t) for t in tags], "")
        if "caption" in patch:
            patch["caption"] = str(patch["caption"])[:claude_writer.MAX_CAPTION]
        self._json({"ok": True, "item": store.update_item(item_id, **patch)})

    def _ideas(self, body: dict):
        try:
            ideas = claude_writer.video_ideas(self.app.store.settings, str(body.get("wish", ""))[:500])
        except claude_writer.WriterError as e:
            return self._err(str(e), 502)
        self._json({"ok": True, "ideas": ideas})

    def _connect(self):
        s = self.app.store.settings
        if not s["tiktok_client_key"] or not s["tiktok_client_secret"]:
            return self._html(_page("Erst Zugangsdaten eintragen",
                                    "Trage Client Key und Client Secret deiner TikTok-App in den Einstellungen ein."), 400)
        verifier, challenge = make_pkce()
        state = secrets.token_urlsafe(24)
        with self.app.lock:
            now = time.time()
            self.app.pending_auth = {k: v for k, v in self.app.pending_auth.items() if now - v[1] < 900}
            self.app.pending_auth[state] = (verifier, now)
        self._redirect(build_auth_url(s["tiktok_client_key"], self.app.redirect_uri, s["mode"], state, challenge))

    def _callback(self, q: dict):
        state = (q.get("state") or [""])[0]
        with self.app.lock:
            pending = self.app.pending_auth.pop(state, None)
        if not pending:
            return self._html(_page("Anmeldung abgelaufen", "Bitte in der App erneut auf „Mit TikTok verbinden“ klicken."), 400)
        if q.get("error"):
            msg = (q.get("error_description") or q.get("error"))[0]
            return self._html(_page("Anmeldung abgebrochen", msg), 400)
        code = (q.get("code") or [""])[0]
        try:
            self.app.tiktok.exchange_code(code, self.app.redirect_uri, pending[0])
        except TikTokError as e:
            return self._html(_page("Anmeldung fehlgeschlagen", str(e)), 400)
        self.app.refresh_profile()
        self.app.store.add_log("TikTok verbunden.")
        self._redirect("/")

    def _media(self, item_id: str):
        item = self.app.store.get(item_id)
        if not item:
            return self._err("Nicht gefunden", 404)
        path = self.app.store.media_path(item)
        if not path.exists():
            return self._err("Datei fehlt", 404)
        size = path.stat().st_size
        ctype = mimetypes.guess_type(path.name)[0] or "video/mp4"
        start, end = 0, size - 1
        rng = re.fullmatch(r"bytes=(\d*)-(\d*)", self.headers.get("Range", ""))
        code = 200
        if rng and (rng.group(1) or rng.group(2)):
            if rng.group(1):
                start = int(rng.group(1))
                end = min(int(rng.group(2)), size - 1) if rng.group(2) else size - 1
            else:
                start = max(0, size - int(rng.group(2)))
            if start > end:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.end_headers()
                return
            code = 206
        length = end - start + 1
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(length))
        if code == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        if self.command == "HEAD":
            return
        with path.open("rb") as f:
            f.seek(start)
            left = length
            try:
                while left:
                    buf = f.read(min(512 * 1024, left))
                    if not buf:
                        break
                    self.wfile.write(buf)
                    left -= len(buf)
            except (BrokenPipeError, ConnectionResetError):
                pass


def _page(title: str, text: str) -> str:
    import html
    return (f"<!doctype html><meta charset=utf-8><title>{html.escape(title)}</title>"
            "<body style='font-family:system-ui;background:#111;color:#eee;padding:40px'>"
            f"<h2>{html.escape(title)}</h2><p>{html.escape(text)}</p><p><a style='color:#25f4ee' href='/'>Zurück zur App</a></p>")


def make_server(store: Store, port: int, agent: Agent | None = None) -> tuple[ThreadingHTTPServer, App]:
    app = App(store, port, agent)
    handler = type("BoundHandler", (Handler,), {"app": app})
    srv = ThreadingHTTPServer(("127.0.0.1", port), handler)
    srv.daemon_threads = True
    return srv, app


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="python -m agent", description="TikTok-Agent mit Claude")
    ap.add_argument("--port", type=int, default=8766)
    ap.add_argument("--data", default=None, help="Datenordner (Standard: ./data)")
    ap.add_argument("--no-browser", action="store_true")
    args = ap.parse_args(argv)
    store = Store(args.data)
    # Nach einem Absturz beim Posten nicht ewig „wird gepostet“ anzeigen
    for it in store.items:
        if it["status"] == "wird_gepostet":
            store.update_item(it["id"], status="fehler", error="Programm wurde beim Posten beendet – im TikTok-Profil prüfen.")
    srv, app = make_server(store, args.port)
    app.agent.start()
    url = f"http://localhost:{args.port}/"
    print(f"TikTok-Agent läuft: {url}  (Beenden mit Strg+C)")
    if not args.no_browser:
        threading.Timer(0.8, lambda: webbrowser.open(url)).start()
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\nBeendet.")
    finally:
        app.agent.stop()
        srv.server_close()
    return 0


assert set(STATUSES) >= {"neu", "freigegeben"}
