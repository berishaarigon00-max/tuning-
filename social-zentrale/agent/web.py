"""Lokale Weboberfläche + Agent. Start: python -m agent  →  http://localhost:8766"""

from __future__ import annotations

import argparse
import datetime as dt
import html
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

from . import ANDROID, __version__, analytics, claude_writer, media
from .platforms import ORDER, PlatformError
from .platforms.tiktok import PRIVACY_LABELS
from .scheduler import Agent, next_slot
from .store import Store

STATIC = Path(__file__).parent / "static"
MAX_UPLOAD = 4 * 1024 ** 3


class App:
    def __init__(self, store: Store, port: int, agent: Agent | None = None):
        self.store = store
        self.port = port
        self.agent = agent or Agent(store)
        self.platforms = self.agent.platforms
        self.pending_auth: dict[str, tuple[str, str, float]] = {}  # state -> (plattform, verifier, zeit)
        self.lock = threading.Lock()

    @property
    def redirect_uri(self) -> str:
        return f"http://localhost:{self.port}/callback/"

    def state(self) -> dict:
        s = self.store
        nxt = next_slot(s.settings, dt.datetime.now())
        plats = {}
        for k, p in self.platforms.items():
            plats[k] = {"label": p.label, "configured": p.configured(), "connected": p.connected(),
                        "account": p.account()}
        meta_tok = s.load_token("meta")
        return {
            "version": __version__,
            "settings": s.public_settings(),
            "items": sorted(s.items, key=lambda i: (i.get("scheduled_at") or 9e12, -i["created"])),
            "log": s.log[-100:][::-1],
            "platforms": plats,
            "order": list(ORDER),
            "meta_pages": [{"id": p["id"], "name": p["name"],
                            "instagram": (p.get("instagram_business_account") or {}).get("username")}
                           for p in meta_tok.get("pages", [])],
            "next_slot": nxt.isoformat(timespec="minutes") if nxt else None,
            "posts_today": self.agent.posts_today(),
            "ffmpeg": media.has_ffmpeg(),
            "image_video": media.can_image_video(),
            "android": ANDROID,
            "progress": self.agent.progress,
            "models": claude_writer.MODELS,
            "privacy_labels": PRIVACY_LABELS,
            "redirect_uri": self.redirect_uri,
            "claude_ready": {"api": bool(s.settings["anthropic_api_key"]), "manual": True,
                             "claude_code": bool(claude_writer.claude_code_path())}[s.settings["text_source"]],
            "claude_code_found": bool(claude_writer.claude_code_path()),
            "text_sources": claude_writer.TEXT_SOURCES,
            "reports": sorted((f.name for f in s.report_dir.glob("*.html")), reverse=True)[:30],
            "stats_at": s.meta.get("stats_at"),
        }


class Handler(BaseHTTPRequestHandler):
    app: App
    server_version = "SocialZentrale"

    def log_message(self, fmt, *args):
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
        return self.headers.get("X-Zentrale") == "1"

    def _body_json(self) -> dict:
        n = int(self.headers.get("Content-Length") or 0)
        if n > 1_000_000:
            raise ValueError("Anfrage zu groß")
        data = json.loads(self.rfile.read(n) or b"{}")
        if not isinstance(data, dict):
            raise ValueError("JSON-Objekt erwartet")
        return data

    def _days(self, q: dict) -> int:
        try:
            return max(1, min(365, int((q.get("days") or ["30"])[0])))
        except ValueError:
            return 30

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
        if path == "/api/stats":
            stats = self.app.store.load_stats()
            dash = analytics.dashboard(stats, self._days(q))
            dash["analysis"] = stats.get("analysis")
            return self._json(dash)
        if path == "/bericht":
            stats = self.app.store.load_stats()
            days = self._days(q)
            ana = stats.get("analysis") if (stats.get("analysis") or {}).get("days") == days else None
            return self._html(analytics.report_html(analytics.dashboard(stats, days), ana,
                                                    f"Social-Media-Bericht – {days} Tage"))
        if path == "/export.csv":
            days = self._days(q)
            body = analytics.csv_export(self.app.store.load_stats(), days).encode("utf-8")
            return self._send(200, body, "text/csv; charset=utf-8", {
                "Content-Disposition": f'attachment; filename="social-statistik-{dt.date.today()}-{days}tage.csv"'})
        m = re.fullmatch(r"/berichte/(wochenbericht-\d{4}-\d{2}-\d{2}\.html)", path)
        if m:
            f = self.app.store.report_dir / m.group(1)
            return self._html(f.read_text("utf-8")) if f.exists() else self._err("Nicht gefunden", 404)
        m = re.fullmatch(r"/connect/([a-z]+)", path)
        if m:
            return self._connect(m.group(1))
        if path == "/callback/":
            return self._callback({k: v[0] for k, v in q.items()})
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
            if path == "/api/stats/refresh":
                errors = self.app.agent.refresh_stats(force=True)
                return self._json({"ok": True, "errors": errors})
            if path == "/api/analyze":
                return self._analyze(self._body_json())
            m = re.fullmatch(r"/api/disconnect/([a-z]+)", path)
            if m and m.group(1) in self.app.platforms:
                p = self.app.platforms[m.group(1)]
                p.disconnect()
                self.app.store.add_log(f"{p.label} getrennt.")
                return self._json({"ok": True})
            m = re.fullmatch(r"/api/items/([0-9a-f]{12})(?:/(regenerate|post|delete))?", path)
            if m:
                return self._item(m.group(1), m.group(2))
        except (ValueError, json.JSONDecodeError) as e:
            return self._err(f"Ungültige Anfrage: {e}")
        self._err("Nicht gefunden", 404)

    # ---------- Einstellungen ----------
    def _settings(self, patch: dict):
        store = self.app.store
        patch = {k: v for k, v in patch.items() if k in store.settings}
        choices = {"tiktok_mode": ("inbox", "direct"), "tiktok_privacy": tuple(PRIVACY_LABELS),
                   "model": tuple(claude_writer.MODELS), "facebook_format": ("reel", "video"),
                   "text_source": tuple(claude_writer.TEXT_SOURCES),
                   "youtube_privacy": ("public", "unlisted", "private")}
        for k, allowed in choices.items():
            if k in patch and patch[k] not in allowed:
                return self._err(f"Ungültiger Wert für {k}")
        for k in ("default_targets", "image_targets"):
            if k in patch:
                patch[k] = [t for t in ORDER if t in (patch[k] or [])]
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
        if "meta_page_id" in patch:
            pages = {p["id"] for p in store.load_token("meta").get("pages", [])}
            if patch["meta_page_id"] and pages and patch["meta_page_id"] not in pages:
                return self._err("Unbekannte Facebook-Seite")
        old_mode = store.settings["tiktok_mode"]
        store.update_settings(patch)
        if patch.get("meta_page_id") and store.load_token("meta"):
            self.app.platforms["facebook"]._remember_accounts()
        if patch.get("tiktok_mode") and patch["tiktok_mode"] != old_mode and self.app.platforms["tiktok"].connected():
            store.add_log("TikTok-Modus geändert – bitte TikTok neu verbinden (andere Berechtigung).", "error")
        self._json({"ok": True, "settings": store.public_settings()})

    # ---------- Beiträge ----------
    def _upload(self):
        q = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
        name = Path((q.get("name") or ["video.mp4"])[0]).name[:200]
        note = (q.get("note") or [""])[0][:1000]
        targets = [t for t in ORDER if t in (q.get("targets") or [""])[0].split(",")]
        ext = Path(name).suffix.lower()
        kind = media.kind_of(name)
        if kind is None:
            return self._err("Nur Videos (MP4, MOV, WEBM) oder Bilder (JPG, PNG, WEBP).")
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
        item = self.app.store.add_item(target, name, note, targets or None, kind=kind)
        self.app.store.add_log(f"{'Bild' if kind == 'image' else 'Video'} hinzugefügt: „{name}“")
        self._json({"ok": True, "item": item})

    def _item(self, item_id: str, action: str | None):
        store, agent = self.app.store, self.app.agent
        item = store.get(item_id)
        if item is None:
            return self._err("Beitrag nicht gefunden", 404)
        if item["status"] == "wird_gepostet":
            return self._err("Wird gerade gepostet – bitte warten.")
        if action == "delete":
            store.delete_item(item_id)
            return self._json({"ok": True})
        if action == "regenerate":
            store.update_item(item_id, status="neu", error="")
            agent.run_now(agent.write_texts, item_id)
            return self._json({"ok": True})
        if action == "post":
            missing = [self.app.platforms[t].label for t in item["targets"] if not self.app.platforms[t].connected()
                       and item.get("results", {}).get(t, {}).get("status") != "gepostet"]
            if missing:
                return self._err("Nicht verbunden: " + ", ".join(missing))
            agent.run_now(agent.post, item_id)
            return self._json({"ok": True})
        return self._edit(item, self._body_json())

    def _edit(self, item: dict, body: dict):
        store = self.app.store
        patch = {}
        if "note" in body:
            patch["note"] = str(body["note"])[:1000]
        if "targets" in body:
            targets = [t for t in ORDER if t in (body["targets"] or [])]
            if not targets:
                return self._err("Mindestens eine Plattform auswählen.")
            patch["targets"] = targets
        if "texts" in body and isinstance(body["texts"], dict):
            texts = dict(item.get("texts") or {})
            for k, t in body["texts"].items():
                if k not in ORDER or not isinstance(t, dict):
                    continue
                tags = t.get("hashtags", [])
                if isinstance(tags, str):
                    tags = tags.replace(",", " ").split()
                new = {"caption": str(t.get("caption", ""))[:claude_writer.LIMITS[k]],
                       "hashtags": claude_writer.clean_tags([str(x) for x in tags], "", 30)}
                if k == "youtube":
                    new["title"] = str(t.get("title", ""))[:100]
                texts[k] = new
            patch["texts"] = texts
        if "scheduled_at" in body:
            v = body["scheduled_at"]
            if v in (None, ""):
                patch["scheduled_at"] = None
            else:
                try:
                    ts = dt.datetime.fromisoformat(str(v)).timestamp()
                except ValueError:
                    return self._err("Ungültiges Datum")
                if ts < time.time() - 60:
                    return self._err("Der Termin liegt in der Vergangenheit.")
                patch["scheduled_at"] = ts
        if "status" in body:
            if body["status"] not in ("text_fertig", "freigegeben"):
                return self._err("Ungültiger Status")
            patch["status"] = body["status"]
        self._json({"ok": True, "item": store.update_item(item["id"], **patch)})

    # ---------- Claude ----------
    def _ideas(self, body: dict):
        top = [p["title"] for p in analytics.dashboard(self.app.store.load_stats(), 90)["top_posts"] if p["title"]]
        try:
            ideas = claude_writer.video_ideas(self.app.store.settings, str(body.get("wish", ""))[:500], top_posts=top)
        except claude_writer.WriterError as e:
            return self._err(str(e), 502)
        self._json({"ok": True, "ideas": ideas})

    def _analyze(self, body: dict):
        days = max(1, min(365, int(body.get("days") or 30)))
        if not self.app.store.load_stats()["accounts"]:
            return self._err("Noch keine Statistiken – erst eine Plattform verbinden und „Aktualisieren“ klicken.")
        try:
            result = self.app.agent.analyze(days)
        except claude_writer.WriterError as e:
            return self._err(str(e), 502)
        self._json({"ok": True, "analysis": result})

    # ---------- Anmeldung ----------
    def _connect(self, key: str):
        p = self.app.platforms.get(key)
        if p is None:
            return self._err("Unbekannte Plattform", 404)
        if not p.configured():
            return self._html(_page("Erst Zugangsdaten eintragen",
                                    f"Trage die App-Zugangsdaten für {p.label} unter „Verbindungen“ ein und speichere."), 400)
        state = secrets.token_urlsafe(24)
        url, verifier = p.auth_url(self.app.redirect_uri, state)
        with self.app.lock:
            now = time.time()
            self.app.pending_auth = {k: v for k, v in self.app.pending_auth.items() if now - v[2] < 900}
            self.app.pending_auth[state] = (key, verifier, now)
        self._redirect(url)

    def _callback(self, q: dict):
        with self.app.lock:
            pending = self.app.pending_auth.pop(q.get("state", ""), None)
        if not pending:
            return self._html(_page("Anmeldung abgelaufen", "Bitte in der App erneut auf „Verbinden“ klicken."), 400)
        key, verifier, _ = pending
        p = self.app.platforms[key]
        if q.get("error"):
            return self._html(_page("Anmeldung abgebrochen", q.get("error_description") or q.get("error_reason")
                                    or q["error"]), 400)
        try:
            p.finish_auth(q, self.app.redirect_uri, verifier)
        except PlatformError as e:
            return self._html(_page(f"{p.label}: Anmeldung fehlgeschlagen", str(e)), 400)
        self.app.store.add_log(f"{p.label} verbunden.")
        self.app.agent.run_now(self.app.agent.refresh_stats, True)
        if ANDROID:  # Anmeldung lief im Browser des Handys – von dort zurück in die App
            return self._html(_page(f"{p.label} ist verbunden ✓", "Du kannst jetzt zur Social-Zentrale zurückkehren."))
        self._redirect("/#verbindungen")

    # ---------- Vorschauvideo ----------
    def _media(self, item_id: str):
        item = self.app.store.get(item_id)
        if not item:
            return self._err("Nicht gefunden", 404)
        path = self.app.store.media_path(item)
        if not path.exists():
            return self._err("Datei fehlt", 404)
        size = path.stat().st_size
        ctype = mimetypes.guess_type(path.name)[0] or "video/mp4"
        start, end, code = 0, size - 1, 200
        rng = re.fullmatch(r"bytes=(\d*)-(\d*)", self.headers.get("Range", ""))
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
    return (f"<!doctype html><meta charset=utf-8><title>{html.escape(title)}</title>"
            "<body style='font-family:system-ui;background:#111;color:#eee;padding:40px'>"
            f"<h2>{html.escape(title)}</h2><p>{html.escape(text)}</p>"
            f"<p><a style='color:#25f4ee;font-size:20px' href='{APP_LINK if ANDROID else '/'}'>Zurück zur App</a></p>")


APP_LINK = "socialzentrale://open"


def make_server(store: Store, port: int, agent: Agent | None = None) -> tuple[ThreadingHTTPServer, App]:
    app = App(store, port, agent)
    handler = type("BoundHandler", (Handler,), {"app": app})
    srv = ThreadingHTTPServer(("127.0.0.1", port), handler)
    srv.daemon_threads = True
    return srv, app


def recover(store: Store) -> None:
    """Nach Absturz beim Posten nicht ewig „wird gepostet“ anzeigen."""
    for it in store.items:
        if it["status"] == "wird_gepostet":
            for r in it.get("results", {}).values():
                if r.get("status") == "wird_gepostet":
                    r.update(status="fehler", error="Programm wurde beim Posten beendet – im Profil prüfen.")
            store.update_item(it["id"], status="fehler")


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(prog="python -m agent", description="Social-Zentrale mit Claude")
    ap.add_argument("--port", type=int, default=8766)
    ap.add_argument("--data", default=None, help="Datenordner (Standard: ./data)")
    ap.add_argument("--no-browser", action="store_true")
    args = ap.parse_args(argv)
    store = Store(args.data)
    recover(store)
    srv, app = make_server(store, args.port)
    app.agent.start()
    url = f"http://localhost:{args.port}/"
    print(f"Social-Zentrale läuft: {url}  (Beenden mit Strg+C)")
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
