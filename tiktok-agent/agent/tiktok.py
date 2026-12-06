"""TikTok Content Posting API (offizielle Schnittstelle).

Ablauf: Anmeldung per OAuth (Login Kit, Desktop, PKCE) -> creator_info -> Upload-Init
-> Video in Teilstücken hochladen (PUT) -> Status abfragen.

Modi:
- inbox:  Video landet als Entwurf in der TikTok-App (Benachrichtigung), du tippst auf "Posten".
          Funktioniert ohne App-Prüfung durch TikTok. Beschreibung musst du in der App einfügen.
- direct: Video wird direkt veröffentlicht, inkl. Beschreibung. Ohne App-Prüfung (Audit) durch
          TikTok nur als privates Video ("Nur ich") und nur bei privatem Konto.
"""

from __future__ import annotations

import hashlib
import json
import os
import secrets
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

API_BASE = os.environ.get("TTAGENT_TIKTOK_API", "https://open.tiktokapis.com")
AUTH_URL = os.environ.get("TTAGENT_TIKTOK_AUTH", "https://www.tiktok.com/v2/auth/authorize/")

SCOPES = {
    "inbox": ["user.info.basic", "video.upload"],
    "direct": ["user.info.basic", "video.publish"],
}
PRIVACY_LABELS = {
    "PUBLIC_TO_EVERYONE": "Öffentlich",
    "MUTUAL_FOLLOW_FRIENDS": "Freunde",
    "FOLLOWER_OF_CREATOR": "Follower",
    "SELF_ONLY": "Nur ich (privat)",
}
DONE = {"inbox": "SEND_TO_USER_INBOX", "direct": "PUBLISH_COMPLETE"}

MB = 1024 * 1024
MIN_CHUNK, MAX_CHUNK, MAX_FINAL_CHUNK, MAX_CHUNKS = 5 * MB, 64 * MB, 128 * MB, 1000
MAX_VIDEO = 4 * 1024 * MB

HINTS = {
    "unaudited_client_can_only_post_to_private_accounts":
        "Deine TikTok-App ist noch nicht von TikTok geprüft: Direkt-Posten geht dann nur bei privatem "
        "Konto als „Nur ich“. Stelle auf Modus „Entwurf“ um oder beantrage die Prüfung (Audit).",
    "spam_risk_too_many_posts": "Tageslimit von TikTok für dieses Konto erreicht – morgen geht es weiter.",
    "spam_risk_user_banned_from_posting": "Dieses TikTok-Konto ist für das Posten gesperrt.",
    "reached_active_user_cap": "Tageskontingent deiner TikTok-App erreicht.",
    "scope_not_authorized": "Berechtigung fehlt – TikTok neu verbinden (nach Modus-Wechsel nötig).",
    "access_token_invalid": "TikTok-Anmeldung abgelaufen – TikTok neu verbinden.",
    "privacy_level_option_mismatch": "Diese Sichtbarkeit erlaubt dein Konto nicht – andere wählen.",
    "url_ownership_unverified": "Domain nicht verifiziert.",
    "invalid_file_upload": "Videoformat nicht unterstützt (MP4/MOV, H.264 empfohlen).",
    "picture_size_check_failed": "Auflösung nicht unterstützt.",
}


class TikTokError(Exception):
    def __init__(self, code: str, message: str = ""):
        self.code = code or "unknown_error"
        hint = HINTS.get(self.code, "")
        super().__init__(f"{hint or message or self.code} [{self.code}]")


def make_pkce() -> tuple[str, str]:
    """(verifier, challenge). TikToks Desktop-Login erwartet den SHA-256 als Hex-String."""
    verifier = secrets.token_urlsafe(64)[:96]
    return verifier, hashlib.sha256(verifier.encode("ascii")).hexdigest()


def build_auth_url(client_key: str, redirect_uri: str, mode: str, state: str, challenge: str) -> str:
    q = urllib.parse.urlencode({
        "client_key": client_key, "scope": ",".join(SCOPES[mode]), "response_type": "code",
        "redirect_uri": redirect_uri, "state": state,
        "code_challenge": challenge, "code_challenge_method": "S256",
    })
    return f"{AUTH_URL}?{q}"


def plan_chunks(size: int, chunk: int = 10 * MB) -> tuple[int, int]:
    """(chunk_size, total_chunk_count) nach TikToks Regeln: 5–64 MB je Teil, letzter Teil bis 128 MB."""
    if size <= 0:
        raise TikTokError("invalid_file_upload", "Datei ist leer")
    if size > MAX_VIDEO:
        raise TikTokError("invalid_file_upload", "Video größer als 4 GB")
    chunk = max(MIN_CHUNK, min(MAX_CHUNK, chunk))
    if size <= chunk:
        return size, 1
    count = size // chunk
    while count > MAX_CHUNKS or size - chunk * (count - 1) > MAX_FINAL_CHUNK:
        chunk = min(MAX_CHUNK, chunk * 2)
        count = size // chunk
    return chunk, count


def _http(method: str, url: str, *, data: bytes | None = None, headers: dict | None = None,
          timeout: float = 60) -> tuple[int, bytes]:
    req = urllib.request.Request(url, data=data, method=method, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status, r.read()
    except urllib.error.HTTPError as e:
        return e.code, e.read()
    except urllib.error.URLError as e:
        raise TikTokError("network_error", f"Keine Verbindung zu TikTok: {e.reason}")


class TikTokClient:
    REFRESH_MARGIN = 300

    def __init__(self, store):
        self.store = store

    # ---------- Anmeldung ----------
    def _token_request(self, fields: dict) -> dict:
        s = self.store.settings
        if not s["tiktok_client_key"] or not s["tiktok_client_secret"]:
            raise TikTokError("missing_client", "Client Key und Client Secret in den Einstellungen eintragen.")
        body = urllib.parse.urlencode({"client_key": s["tiktok_client_key"],
                                       "client_secret": s["tiktok_client_secret"], **fields}).encode()
        status, raw = _http("POST", f"{API_BASE}/v2/oauth/token/", data=body,
                            headers={"Content-Type": "application/x-www-form-urlencoded"})
        try:
            tok = json.loads(raw)
        except json.JSONDecodeError:
            raise TikTokError("bad_token_response", raw[:200].decode(errors="ignore"))
        if status >= 400 or "access_token" not in tok:
            raise TikTokError(str(tok.get("error") or "token_error"), str(tok.get("error_description") or ""))
        now = time.time()
        tok["expires_at"] = now + float(tok.get("expires_in", 0))
        tok["refresh_expires_at"] = now + float(tok.get("refresh_expires_in", 0))
        self.store.save_token(tok)
        return tok

    def exchange_code(self, code: str, redirect_uri: str, verifier: str) -> dict:
        return self._token_request({"code": code, "grant_type": "authorization_code",
                                    "redirect_uri": redirect_uri, "code_verifier": verifier})

    def connected(self) -> bool:
        return bool(self.store.load_token().get("access_token"))

    def access_token(self) -> str:
        tok = self.store.load_token()
        if not tok.get("access_token"):
            raise TikTokError("not_connected", "TikTok ist nicht verbunden.")
        now = time.time()
        if tok.get("expires_at", 0) - now > self.REFRESH_MARGIN:
            return tok["access_token"]
        if not tok.get("refresh_token") or tok.get("refresh_expires_at", now + 1) <= now:
            raise TikTokError("access_token_invalid")
        return self._token_request({"grant_type": "refresh_token",
                                    "refresh_token": tok["refresh_token"]})["access_token"]

    # ---------- API ----------
    def _api(self, method: str, path: str, payload: dict | None = None) -> dict:
        headers = {"Authorization": f"Bearer {self.access_token()}"}
        data = None
        if payload is not None:
            data = json.dumps(payload).encode()
            headers["Content-Type"] = "application/json; charset=UTF-8"
        status, raw = _http(method, f"{API_BASE}{path}", data=data, headers=headers)
        try:
            body = json.loads(raw or b"{}")
        except json.JSONDecodeError:
            raise TikTokError("bad_response", f"HTTP {status}")
        err = body.get("error") or {}
        if err.get("code") not in (None, "", "ok") or status >= 400:
            raise TikTokError(err.get("code") or f"http_{status}", err.get("message", ""))
        return body.get("data") or {}

    def user_info(self) -> dict:
        return self._api("GET", "/v2/user/info/?fields=open_id,display_name,avatar_url")

    def creator_info(self) -> dict:
        return self._api("POST", "/v2/post/publish/creator_info/query/", {})

    def upload(self, path: Path, title: str, on_progress=None) -> str:
        """Lädt ein Video hoch (Modus aus den Einstellungen). Gibt die publish_id zurück."""
        s = self.store.settings
        mode = s["mode"]
        size = path.stat().st_size
        chunk, count = plan_chunks(size)
        source = {"source": "FILE_UPLOAD", "video_size": size, "chunk_size": chunk,
                  "total_chunk_count": count}
        if mode == "direct":
            data = self._api("POST", "/v2/post/publish/video/init/", {
                "post_info": {
                    "title": title,
                    "privacy_level": s["privacy_level"],
                    "disable_comment": bool(s["disable_comment"]),
                    "disable_duet": bool(s["disable_duet"]),
                    "disable_stitch": bool(s["disable_stitch"]),
                    "video_cover_timestamp_ms": 1000,
                },
                "source_info": source,
            })
        else:
            data = self._api("POST", "/v2/post/publish/inbox/video/init/", {"source_info": source})
        publish_id, upload_url = data.get("publish_id"), data.get("upload_url")
        if not publish_id or not upload_url:
            raise TikTokError("bad_response", "TikTok hat keine Upload-Adresse geliefert.")

        ctype = "video/quicktime" if path.suffix.lower() == ".mov" else "video/mp4"
        with path.open("rb") as f:
            for i in range(count):
                start = i * chunk
                end = size - 1 if i == count - 1 else start + chunk - 1
                f.seek(start)
                part = f.read(end - start + 1)
                status, raw = _http("PUT", upload_url, data=part, timeout=300, headers={
                    "Content-Type": ctype, "Content-Length": str(len(part)),
                    "Content-Range": f"bytes {start}-{end}/{size}",
                })
                if status not in (200, 201, 206):
                    raise TikTokError("upload_failed", f"Upload-Teil {i + 1}/{count}: HTTP {status}")
                if on_progress:
                    on_progress((i + 1) / count)
        return publish_id

    def status(self, publish_id: str) -> dict:
        return self._api("POST", "/v2/post/publish/status/fetch/", {"publish_id": publish_id})

    def wait_done(self, publish_id: str, timeout: float = 600, interval: float = 5, sleep=time.sleep) -> dict:
        mode = self.store.settings["mode"]
        waited = 0.0
        while True:
            st = self.status(publish_id)
            s = st.get("status", "")
            if s == DONE[mode] or s == "PUBLISH_COMPLETE":
                return st
            if s == "FAILED":
                raise TikTokError(st.get("fail_reason") or "publish_failed", "TikTok meldet: fehlgeschlagen")
            if waited >= timeout:
                raise TikTokError("timeout", f"TikTok verarbeitet noch (Status {s}) – später im Profil prüfen.")
            sleep(interval)
            waited += interval
