"""Lokale Datenablage: Einstellungen, Warteschlange, Zugangsdaten, Statistiken (alles in ./data)."""

from __future__ import annotations

import copy
import json
import os
import threading
import time
import uuid
from pathlib import Path

from . import ANDROID

DEFAULT_SETTINGS = {
    "text_source": "manual" if ANDROID else "claude_code",   # claude_code (Abo) | manual | api
    "model": "claude-opus-5-5",
    "anthropic_api_key": "",
    # TikTok
    "tiktok_client_key": "",
    "tiktok_client_secret": "",
    "tiktok_mode": "inbox",            # inbox = Entwurf in der TikTok-App, direct = direkt veröffentlichen
    "tiktok_privacy": "SELF_ONLY",
    "disable_comment": False,
    "disable_duet": False,
    "disable_stitch": False,
    # Meta (Facebook + Instagram)
    "meta_app_id": "",
    "meta_app_secret": "",
    "meta_page_id": "",
    "facebook_format": "reel",         # reel | video
    "instagram_share_to_feed": True,
    # Google (YouTube)
    "google_client_id": "",
    "google_client_secret": "",
    "youtube_privacy": "public",       # public | unlisted | private
    "youtube_category": "22",
    "youtube_shorts_tag": True,
    # Agent
    "default_targets": ["tiktok"],
    "image_targets": ["instagram", "facebook"],
    "auto_approve": False,
    "max_posts_per_day": 2,
    "schedule": {"times": ["18:00"], "days": [0, 1, 2, 3, 4, 5, 6]},
    "weekly_report": True,
    "persona": {
        "niche": "",
        "audience": "",
        "tone": "locker, freundlich, mit einem Augenzwinkern",
        "language": "Deutsch",
        "fixed_hashtags": "",
        "cta": "",
        "emojis": True,
        "extra": "",
    },
}

SECRET_KEYS = ("anthropic_api_key", "tiktok_client_secret", "meta_app_secret", "google_client_secret")

# Gesamtstatus eines Beitrags
STATUSES = ("neu", "text_fertig", "freigegeben", "wird_gepostet", "gepostet", "teilweise", "fehler")


def _merge(base: dict, override: dict) -> dict:
    out = copy.deepcopy(base)
    for k, v in (override or {}).items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = _merge(out[k], v)
        elif k in out:
            out[k] = v
    return out


class Store:
    def __init__(self, data_dir: str | Path | None = None):
        self.dir = Path(data_dir or os.environ.get("ZENTRALE_DATA", "data")).resolve()
        self.media_dir = self.dir / "videos"
        self.token_dir = self.dir / "tokens"
        self.report_dir = self.dir / "berichte"
        for d in (self.media_dir, self.token_dir, self.report_dir):
            d.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._path = self.dir / "state.json"
        self._stats_path = self.dir / "statistik.json"
        raw = self._read(self._path) or {}
        self.settings = _merge(DEFAULT_SETTINGS, self._migrate_settings(raw.get("settings", {})))
        self.items: list[dict] = [self._migrate_item(i) for i in raw.get("items", [])]
        self.meta: dict = raw.get("meta", {})
        self.log: list[dict] = raw.get("log", [])
        old_token = self.dir / "tiktok_token.json"  # vom alten TikTok-Agenten
        if old_token.exists() and not (self.token_dir / "tiktok.json").exists():
            old_token.replace(self.token_dir / "tiktok.json")

    # ---------- Übernahme alter Daten (TikTok-Agent 0.1) ----------
    @staticmethod
    def _migrate_settings(s: dict) -> dict:
        s = dict(s)
        if "mode" in s:
            s.setdefault("tiktok_mode", s.pop("mode"))
        if "privacy_level" in s:
            s.setdefault("tiktok_privacy", s.pop("privacy_level"))
        return s

    @staticmethod
    def _migrate_item(it: dict) -> dict:
        if "targets" in it:
            return it
        it = dict(it)
        it["targets"] = ["tiktok"]
        it["texts"] = {"tiktok": {"caption": it.pop("caption", ""), "hashtags": it.pop("hashtags", [])}} \
            if it.get("caption") else {}
        it.pop("caption", None)
        it.pop("hashtags", None)
        it["results"] = {}
        if it.get("status") == "gepostet":
            it["results"]["tiktok"] = {"status": "gepostet", "id": it.get("publish_id", ""), "url": "",
                                       "error": "", "posted_at": it.get("posted_at")}
        it.pop("publish_id", None)
        it.setdefault("scheduled_at", None)
        return it

    # ---------- Dateien ----------
    @staticmethod
    def _read(path: Path):
        try:
            return json.loads(path.read_text("utf-8"))
        except (FileNotFoundError, json.JSONDecodeError):
            return None

    @staticmethod
    def _write(path: Path, data) -> None:
        tmp = path.with_suffix(path.suffix + ".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1), "utf-8")
        try:
            os.chmod(tmp, 0o600)  # enthält Zugangsdaten – nur für den eigenen Benutzer lesbar
        except OSError:
            pass
        tmp.replace(path)

    def save(self) -> None:
        with self._lock:
            self._write(self._path, {"settings": self.settings, "items": self.items,
                                     "meta": self.meta, "log": self.log[-300:]})

    # ---------- Einstellungen ----------
    def update_settings(self, patch: dict) -> None:
        with self._lock:
            patch = dict(patch)
            for k in SECRET_KEYS:  # leeres/maskiertes Feld = unverändert lassen
                if k in patch and (not patch[k] or "•" in str(patch[k])):
                    patch.pop(k)
            self.settings = _merge(self.settings, patch)
            self.save()

    def public_settings(self) -> dict:
        s = copy.deepcopy(self.settings)
        for k in SECRET_KEYS:
            s[k] = ("••••" + s[k][-4:]) if s[k] else ""
        return s

    # ---------- Tokens ----------
    def load_token(self, name: str) -> dict:
        return self._read(self.token_dir / f"{name}.json") or {}

    def save_token(self, name: str, token: dict) -> None:
        self._write(self.token_dir / f"{name}.json", token)

    def clear_token(self, name: str) -> None:
        (self.token_dir / f"{name}.json").unlink(missing_ok=True)

    # ---------- Statistiken ----------
    def load_stats(self) -> dict:
        st = self._read(self._stats_path) or {}
        for k in ("accounts", "posts", "history", "fetched_at"):
            st.setdefault(k, {})
        return st

    def save_stats(self, stats: dict) -> None:
        with self._lock:
            self._write(self._stats_path, stats)

    # ---------- Warteschlange ----------
    def add_item(self, file: Path, original_name: str, note: str = "", targets: list[str] | None = None,
                 scheduled_at: float | None = None, kind: str = "video") -> dict:
        default = self.settings["image_targets" if kind == "image" else "default_targets"]
        item = {
            "id": uuid.uuid4().hex[:12], "file": file.name, "original_name": original_name, "note": note,
            "kind": kind, "status": "neu" if self.settings["text_source"] != "manual" else "text_fertig",
            "targets": list(targets or default),
            "texts": {}, "reason": "", "scheduled_at": scheduled_at, "results": {}, "error": "",
            "created": time.time(),
        }
        with self._lock:
            self.items.append(item)
            self.save()
        return item

    def get(self, item_id: str) -> dict | None:
        return next((i for i in self.items if i["id"] == item_id), None)

    def update_item(self, item_id: str, **fields) -> dict:
        with self._lock:
            item = self.get(item_id)
            if item is None:
                raise KeyError(item_id)
            item.update(fields)
            self.save()
            return item

    def set_result(self, item_id: str, platform: str, **fields) -> dict:
        with self._lock:
            item = self.get(item_id)
            item.setdefault("results", {}).setdefault(platform, {}).update(fields)
            self.save()
            return item

    def delete_item(self, item_id: str) -> None:
        with self._lock:
            item = self.get(item_id)
            if item is None:
                return
            (self.media_dir / item["file"]).unlink(missing_ok=True)
            (self.media_dir / item["file"]).with_suffix(".bild.mp4").unlink(missing_ok=True)
            self.items.remove(item)
            self.save()

    def media_path(self, item: dict) -> Path:
        return self.media_dir / item["file"]

    # ---------- Protokoll ----------
    def add_log(self, text: str, level: str = "info") -> None:
        with self._lock:
            self.log.append({"t": time.time(), "level": level, "text": text})
            self.log = self.log[-300:]
            self.save()
