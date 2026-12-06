"""Lokale Datenablage: Einstellungen, Warteschlange, Zugangsdaten (alles in ./data)."""

from __future__ import annotations

import copy
import json
import os
import threading
import time
import uuid
from pathlib import Path

DEFAULT_SETTINGS = {
    "model": "claude-opus-5-5",
    "anthropic_api_key": "",
    "tiktok_client_key": "",
    "tiktok_client_secret": "",
    "mode": "inbox",              # inbox = Entwurf in der TikTok-App, direct = direkt veröffentlichen
    "privacy_level": "SELF_ONLY",
    "disable_comment": False,
    "disable_duet": False,
    "disable_stitch": False,
    "auto_approve": False,        # True = ohne Freigabe posten
    "max_posts_per_day": 2,
    "schedule": {"times": ["18:00"], "days": [0, 1, 2, 3, 4, 5, 6]},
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

SECRET_KEYS = ("anthropic_api_key", "tiktok_client_secret")

STATUSES = ("neu", "text_fertig", "freigegeben", "wird_gepostet", "gepostet", "fehler")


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
        self.dir = Path(data_dir or os.environ.get("TTAGENT_DATA", "data")).resolve()
        self.media_dir = self.dir / "videos"
        self.media_dir.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._path = self.dir / "state.json"
        self._token_path = self.dir / "tiktok_token.json"
        raw = self._read(self._path) or {}
        self.settings = _merge(DEFAULT_SETTINGS, raw.get("settings", {}))
        self.items: list[dict] = raw.get("items", [])
        self.meta: dict = raw.get("meta", {})
        self.log: list[dict] = raw.get("log", [])

    # ---------- Dateien ----------
    @staticmethod
    def _read(path: Path):
        try:
            return json.loads(path.read_text("utf-8"))
        except (FileNotFoundError, json.JSONDecodeError):
            return None

    @staticmethod
    def _write(path: Path, data) -> None:
        tmp = path.with_suffix(".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), "utf-8")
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

    # ---------- TikTok-Token ----------
    def load_token(self) -> dict:
        return self._read(self._token_path) or {}

    def save_token(self, token: dict) -> None:
        self._write(self._token_path, token)

    def clear_token(self) -> None:
        self._token_path.unlink(missing_ok=True)

    # ---------- Warteschlange ----------
    def add_item(self, file: Path, original_name: str, note: str = "") -> dict:
        item = {
            "id": uuid.uuid4().hex[:12], "file": file.name, "original_name": original_name,
            "note": note, "status": "neu", "caption": "", "hashtags": [], "reason": "",
            "publish_id": "", "error": "", "created": time.time(), "posted_at": None,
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

    def delete_item(self, item_id: str) -> None:
        with self._lock:
            item = self.get(item_id)
            if item is None:
                return
            (self.media_dir / item["file"]).unlink(missing_ok=True)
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
