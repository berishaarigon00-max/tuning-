"""TikTok: Login Kit (Desktop, PKCE) + Content Posting API + Display API (Statistiken).

Modi:
- inbox:  Video landet als Entwurf in der TikTok-App; dort Text einfügen und posten.
          Funktioniert ohne App-Prüfung durch TikTok.
- direct: Video wird direkt mit Text veröffentlicht. Ohne Prüfung (Audit) nur privat ("Nur ich").
"""

from __future__ import annotations

import json
import time
from pathlib import Path

from .base import Platform, PlatformError, form, http, parse_json, pkce, video_type

API = "https://open.tiktokapis.com"
AUTH_URL = "https://www.tiktok.com/v2/auth/authorize/"

PRIVACY_LABELS = {
    "PUBLIC_TO_EVERYONE": "Öffentlich",
    "MUTUAL_FOLLOW_FRIENDS": "Freunde",
    "FOLLOWER_OF_CREATOR": "Follower",
    "SELF_ONLY": "Nur ich (privat)",
}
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
    "scope_not_authorized": "Berechtigung fehlt – TikTok neu verbinden und alle Häkchen setzen.",
    "access_token_invalid": "TikTok-Anmeldung abgelaufen – TikTok neu verbinden.",
    "privacy_level_option_mismatch": "Diese Sichtbarkeit erlaubt dein Konto nicht – andere wählen.",
    "invalid_file_upload": "Videoformat nicht unterstützt (MP4/MOV, H.264 empfohlen).",
    "picture_size_check_failed": "Auflösung nicht unterstützt.",
}


def plan_chunks(size: int, chunk: int = 10 * MB) -> tuple[int, int]:
    """(chunk_size, total_chunk_count): 5–64 MB je Teil, letzter Teil bis 128 MB."""
    if size <= 0:
        raise PlatformError("tiktok", "invalid_file_upload", "Datei ist leer")
    if size > MAX_VIDEO:
        raise PlatformError("tiktok", "invalid_file_upload", "Video größer als 4 GB")
    chunk = max(MIN_CHUNK, min(MAX_CHUNK, chunk))
    if size <= chunk:
        return size, 1
    count = size // chunk
    while count > MAX_CHUNKS or size - chunk * (count - 1) > MAX_FINAL_CHUNK:
        chunk = min(MAX_CHUNK, chunk * 2)
        count = size // chunk
    return chunk, count


class TikTok(Platform):
    key, label, token_name = "tiktok", "TikTok", "tiktok"
    setup_fields = ("tiktok_client_key", "tiktok_client_secret")

    def scopes(self) -> list[str]:
        base = ["user.info.basic", "user.info.stats", "video.list"]
        return base + (["video.publish"] if self.s["tiktok_mode"] == "direct" else ["video.upload"])

    def err(self, code, message="", hint=""):
        return PlatformError("tiktok", code, message, hint or HINTS.get(code, ""))

    # ---------- Anmeldung ----------
    def auth_url(self, redirect_uri, state):
        verifier, challenge = pkce(hex_challenge=True)
        q = form({"client_key": self.s["tiktok_client_key"], "scope": ",".join(self.scopes()),
                  "response_type": "code", "redirect_uri": redirect_uri, "state": state,
                  "code_challenge": challenge, "code_challenge_method": "S256"}).decode()
        return f"{AUTH_URL}?{q}", verifier

    def _token_request(self, fields: dict) -> dict:
        status, _, raw = http("POST", f"{API}/v2/oauth/token/", platform="tiktok", data=form({
            "client_key": self.s["tiktok_client_key"], "client_secret": self.s["tiktok_client_secret"], **fields}),
            headers={"Content-Type": "application/x-www-form-urlencoded"})
        tok = parse_json(raw)
        if status >= 400 or "access_token" not in tok:
            raise self.err(str(tok.get("error") or "token_error"), str(tok.get("error_description") or ""))
        now = time.time()
        tok["expires_at"] = now + float(tok.get("expires_in", 0))
        tok["refresh_expires_at"] = now + float(tok.get("refresh_expires_in", 0))
        self.save_token(tok)
        return tok

    def finish_auth(self, params, redirect_uri, verifier):
        self._token_request({"code": params.get("code", ""), "grant_type": "authorization_code",
                             "redirect_uri": redirect_uri, "code_verifier": verifier})
        self.refresh_profile()

    def refresh_profile(self):
        u = self._api("GET", "/v2/user/info/?fields=open_id,display_name,avatar_url").get("user", {})
        info = {"name": u.get("display_name", ""), "avatar": u.get("avatar_url", "")}
        try:
            info["creator"] = self.creator_info()
        except PlatformError:
            pass
        self.set_account(info)

    def access_token(self) -> str:
        tok = self.token()
        if not tok.get("access_token"):
            raise self.err("not_connected", "TikTok ist nicht verbunden.")
        if not self.expired(tok):
            return tok["access_token"]
        if not tok.get("refresh_token") or tok.get("refresh_expires_at", time.time() + 1) <= time.time():
            raise self.err("access_token_invalid")
        return self._token_request({"grant_type": "refresh_token", "refresh_token": tok["refresh_token"]})["access_token"]

    def _api(self, method: str, path: str, payload: dict | None = None) -> dict:
        headers = {"Authorization": f"Bearer {self.access_token()}"}
        data = None
        if payload is not None:
            data = json.dumps(payload).encode()
            headers["Content-Type"] = "application/json; charset=UTF-8"
        status, _, raw = http(method, f"{API}{path}", data=data, headers=headers, platform="tiktok")
        body = parse_json(raw)
        err = body.get("error") or {}
        if err.get("code") not in (None, "", "ok") or status >= 400:
            raise self.err(err.get("code") or f"http_{status}", err.get("message", ""))
        return body.get("data") or {}

    def creator_info(self) -> dict:
        return self._api("POST", "/v2/post/publish/creator_info/query/", {})

    # ---------- Posten ----------
    def publish(self, path: Path, text: dict, on_progress=None) -> dict:
        s = self.s
        direct = s["tiktok_mode"] == "direct"
        info = self.creator_info()
        options = info.get("privacy_level_options") or []
        if direct and options and s["tiktok_privacy"] not in options:
            raise self.err("privacy_level_option_mismatch")
        size = path.stat().st_size
        chunk, count = plan_chunks(size)
        source = {"source": "FILE_UPLOAD", "video_size": size, "chunk_size": chunk, "total_chunk_count": count}
        if direct:
            data = self._api("POST", "/v2/post/publish/video/init/", {
                "post_info": {"title": text["full"][:self.max_caption], "privacy_level": s["tiktok_privacy"],
                              "disable_comment": bool(s["disable_comment"]), "disable_duet": bool(s["disable_duet"]),
                              "disable_stitch": bool(s["disable_stitch"]), "video_cover_timestamp_ms": 1000},
                "source_info": source})
        else:
            data = self._api("POST", "/v2/post/publish/inbox/video/init/", {"source_info": source})
        publish_id, upload_url = data.get("publish_id"), data.get("upload_url")
        if not publish_id or not upload_url:
            raise self.err("bad_response", "TikTok hat keine Upload-Adresse geliefert.")
        with path.open("rb") as f:
            for i in range(count):
                start = i * chunk
                end = size - 1 if i == count - 1 else start + chunk - 1
                f.seek(start)
                part = f.read(end - start + 1)
                status, _, _ = http("PUT", upload_url, data=part, timeout=300, platform="tiktok", headers={
                    "Content-Type": video_type(path), "Content-Length": str(len(part)),
                    "Content-Range": f"bytes {start}-{end}/{size}"})
                if status not in (200, 201, 206):
                    raise self.err("upload_failed", f"Upload-Teil {i + 1}/{count}: HTTP {status}")
                if on_progress:
                    on_progress((i + 1) / count)
        self.wait_done(publish_id)
        return {"id": publish_id, "url": "",
                "note": "" if direct else "Entwurf in deiner TikTok-App – dort Text einfügen und posten."}

    def wait_done(self, publish_id: str, timeout: float = 600, interval: float = 5, sleep=time.sleep) -> dict:
        waited = 0.0
        while True:
            st = self._api("POST", "/v2/post/publish/status/fetch/", {"publish_id": publish_id})
            s = st.get("status", "")
            if s in ("SEND_TO_USER_INBOX", "PUBLISH_COMPLETE"):
                return st
            if s == "FAILED":
                raise self.err(st.get("fail_reason") or "publish_failed", "TikTok meldet: fehlgeschlagen")
            if waited >= timeout:
                raise self.err("timeout", f"TikTok verarbeitet noch (Status {s}) – später im Profil prüfen.")
            sleep(interval)
            waited += interval

    # ---------- Statistiken ----------
    def stats(self) -> dict:
        u = self._api("GET", "/v2/user/info/?fields=open_id,display_name,follower_count,"
                             "following_count,likes_count,video_count").get("user", {})
        posts, cursor = [], None
        for _ in range(5):  # bis zu 100 Videos
            body = {"max_count": 20} | ({"cursor": cursor} if cursor else {})
            d = self._api("POST", "/v2/video/list/?fields=id,title,video_description,create_time,share_url,"
                                  "view_count,like_count,comment_count,share_count,duration", body)
            for v in d.get("videos", []):
                posts.append({"id": v.get("id"), "title": v.get("title") or v.get("video_description") or "",
                              "created": float(v.get("create_time") or 0), "url": v.get("share_url", ""),
                              "views": v.get("view_count"), "likes": v.get("like_count"),
                              "comments": v.get("comment_count"), "shares": v.get("share_count")})
            if not d.get("has_more"):
                break
            cursor = d.get("cursor")
        return {"account": {"name": u.get("display_name", ""), "followers": u.get("follower_count"),
                            "total_likes": u.get("likes_count"), "media_count": u.get("video_count")},
                "posts": posts}


