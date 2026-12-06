"""Gemeinsame Bausteine aller Plattformen: HTTP, Fehler, PKCE, Basisklasse."""

from __future__ import annotations

import base64
import hashlib
import json
import secrets
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
from pathlib import Path


class PlatformError(Exception):
    def __init__(self, platform: str, code: str, message: str = "", hint: str = ""):
        self.platform, self.code = platform, code or "unknown_error"
        super().__init__(f"{hint or message or self.code} [{self.code}]")


def http(method: str, url: str, *, params: dict | None = None, data=None, headers: dict | None = None,
         timeout: float = 60, platform: str = "") -> tuple[int, dict, bytes]:
    """Einfacher HTTP-Aufruf. `data` darf bytes, Dateiobjekt oder Iterable sein."""
    if params:
        url += ("&" if "?" in url else "?") + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, dict(r.headers), r.read()
    except urllib.error.HTTPError as e:
        return e.code, dict(e.headers or {}), e.read()
    except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
        raise PlatformError(platform, "network_error",
                            f"Keine Verbindung: {getattr(e, 'reason', e)}")


def parse_json(raw: bytes) -> dict:
    try:
        out = json.loads(raw or b"{}")
        return out if isinstance(out, dict) else {"data": out}
    except json.JSONDecodeError:
        return {"_raw": raw[:300].decode(errors="ignore")}


def form(fields: dict) -> bytes:
    return urllib.parse.urlencode({k: v for k, v in fields.items() if v is not None}).encode()


def pkce(hex_challenge: bool = False) -> tuple[str, str]:
    """(verifier, challenge). TikTok-Desktop will den SHA-256 als Hex, alle anderen base64url (RFC 7636)."""
    verifier = secrets.token_urlsafe(64)[:96]
    digest = hashlib.sha256(verifier.encode("ascii")).digest()
    challenge = digest.hex() if hex_challenge else base64.urlsafe_b64encode(digest).rstrip(b"=").decode()
    return verifier, challenge


def multipart(fields: dict, file_field: str, path: Path, content_type: str) -> tuple[int, str, object]:
    """Multipart-Body als Generator (große Videos werden nicht in den Speicher geladen)."""
    boundary = "----zentrale" + uuid.uuid4().hex
    pre = b"".join(
        f'--{boundary}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'.encode()
        for k, v in fields.items() if v is not None)
    pre += (f'--{boundary}\r\nContent-Disposition: form-data; name="{file_field}"; filename="{path.name}"\r\n'
            f"Content-Type: {content_type}\r\n\r\n").encode()
    post = f"\r\n--{boundary}--\r\n".encode()
    size = len(pre) + path.stat().st_size + len(post)

    def body():
        yield pre
        with path.open("rb") as f:
            while chunk := f.read(1024 * 1024):
                yield chunk
        yield post
    return size, f"multipart/form-data; boundary={boundary}", body()


def video_type(path: Path) -> str:
    return {".mov": "video/quicktime", ".webm": "video/webm"}.get(path.suffix.lower(), "video/mp4")


class Platform:
    """Basisklasse. Jede Plattform speichert ihren Token unter data/tokens/<token_name>.json."""
    key = ""
    label = ""
    token_name = ""
    setup_fields: tuple[str, ...] = ()   # Einstellungen, die für die Anmeldung nötig sind
    max_caption = 2200

    def __init__(self, store):
        self.store = store

    @property
    def s(self) -> dict:
        return self.store.settings

    def err(self, code: str, message: str = "", hint: str = "") -> PlatformError:
        return PlatformError(self.key, code, message, hint)

    def configured(self) -> bool:
        return all(self.s.get(f) for f in self.setup_fields)

    def token(self) -> dict:
        return self.store.load_token(self.token_name)

    def save_token(self, tok: dict) -> None:
        self.store.save_token(self.token_name, tok)

    def connected(self) -> bool:
        return bool(self.token().get("access_token"))

    def account(self) -> dict:
        """Name/Bild des verbundenen Kontos (für die Oberfläche)."""
        return self.store.meta.get("accounts", {}).get(self.key) or {}

    def set_account(self, info: dict) -> None:
        self.store.meta.setdefault("accounts", {})[self.key] = info
        self.store.save()

    def disconnect(self) -> None:
        self.store.clear_token(self.token_name)
        self.store.meta.get("accounts", {}).pop(self.key, None)
        self.store.save()

    # --- von Unterklassen zu implementieren ---
    def auth_url(self, redirect_uri: str, state: str) -> tuple[str, str]:
        raise NotImplementedError

    def finish_auth(self, params: dict, redirect_uri: str, verifier: str) -> None:
        raise NotImplementedError

    def publish(self, path: Path, text: dict, on_progress=None) -> dict:
        """Gibt {"id":..., "url":..., "note":...} zurück."""
        raise NotImplementedError

    def publish_image(self, path: Path, text: dict, on_progress=None) -> dict:
        """Standard: Bild als kurzes Video hochladen (TikTok/YouTube haben keinen Bild-Upload per Datei)."""
        from ..media import image_to_video
        try:
            video = image_to_video(path)
        except RuntimeError as e:
            raise self.err("image_unsupported", "", str(e))
        res = self.publish(video, text, on_progress)
        res["note"] = ((res.get("note") or "") + " Bild wurde als kurzes Video gepostet.").strip()
        return res

    def stats(self) -> dict:
        """{"account": {"name", "followers", ...}, "posts": [{id,title,created,url,views,likes,comments,shares}]}"""
        raise NotImplementedError

    # --- Hilfen ---
    @staticmethod
    def expired(tok: dict, margin: float = 300) -> bool:
        return bool(tok.get("expires_at")) and tok["expires_at"] - time.time() < margin
