"""YouTube: Google-Anmeldung (OAuth, Desktop-App, PKCE) + YouTube Data API v3.

Wichtig (Google-Vorgaben):
- Videos, die über ein ungeprüftes API-Projekt hochgeladen werden, sind zunächst „privat“
  gesperrt, bis Google das Projekt geprüft hat (kostenloses Audit-Formular).
- Steht der OAuth-Zustimmungsbildschirm auf „Testing“, läuft die Anmeldung nach 7 Tagen ab.
  Auf „In production“ stellen (ohne Verifizierung möglich, du klickst einmal die Warnung weg).
- Kontingent: 10.000 Einheiten/Tag, ein Upload kostet viel davon (ca. 6 Uploads/Tag).
- Hochkant-Videos bis 3 Minuten werden automatisch als Short angezeigt.
"""

from __future__ import annotations

import json
import time
from pathlib import Path

from .base import Platform, PlatformError, form, http, parse_json, pkce, video_type

AUTH_URL = "https://accounts.google.com/o/oauth2/v2/auth"
TOKEN_URL = "https://oauth2.googleapis.com/token"
API = "https://www.googleapis.com/youtube/v3"
UPLOAD = "https://www.googleapis.com/upload/youtube/v3/videos"
SCOPES = ["https://www.googleapis.com/auth/youtube.upload", "https://www.googleapis.com/auth/youtube.readonly"]

HINTS = {
    "quotaExceeded": "YouTube-Tageskontingent aufgebraucht – morgen geht es weiter.",
    "uploadLimitExceeded": "YouTube-Uploadlimit für heute erreicht.",
    "invalid_grant": "Google-Anmeldung abgelaufen – YouTube neu verbinden (Tipp: Zustimmungsbildschirm auf „In production“).",
    "youtubeSignupRequired": "Zu deinem Google-Konto gehört noch kein YouTube-Kanal.",
    "invalidTitle": "Ungültiger Titel (max. 100 Zeichen, keine < >).",
    "forbidden": "Keine Berechtigung – YouTube neu verbinden und Upload erlauben.",
}


def _err(body: dict, status: int) -> PlatformError:
    e = body.get("error")
    if isinstance(e, dict):
        reason = ((e.get("errors") or [{}])[0].get("reason")) or e.get("status") or f"http_{status}"
        return PlatformError("youtube", reason, e.get("message", ""), HINTS.get(reason, ""))
    code = str(e or f"http_{status}")
    return PlatformError("youtube", code, str(body.get("error_description", "")), HINTS.get(code, ""))


def clean_title(title: str) -> str:
    t = " ".join(title.replace("<", "").replace(">", "").split())
    return (t[:97] + "…") if len(t) > 100 else t or "Neues Video"


class YouTube(Platform):
    key, label, token_name = "youtube", "YouTube", "youtube"
    setup_fields = ("google_client_id", "google_client_secret")
    max_caption = 5000

    # ---------- Anmeldung ----------
    def auth_url(self, redirect_uri, state):
        verifier, challenge = pkce()
        q = form({"client_id": self.s["google_client_id"], "redirect_uri": redirect_uri, "response_type": "code",
                  "scope": " ".join(SCOPES), "access_type": "offline", "prompt": "consent", "state": state,
                  "code_challenge": challenge, "code_challenge_method": "S256"}).decode()
        return f"{AUTH_URL}?{q}", verifier

    def _token(self, fields: dict) -> dict:
        status, _, raw = http("POST", TOKEN_URL, platform="youtube", data=form({
            "client_id": self.s["google_client_id"], "client_secret": self.s["google_client_secret"], **fields}),
            headers={"Content-Type": "application/x-www-form-urlencoded"})
        tok = parse_json(raw)
        if status >= 400 or "access_token" not in tok:
            raise _err(tok, status)
        old = self.token()
        tok.setdefault("refresh_token", old.get("refresh_token"))  # Google schickt ihn nur beim ersten Mal
        tok["expires_at"] = time.time() + float(tok.get("expires_in", 3600))
        self.save_token(tok)
        return tok

    def finish_auth(self, params, redirect_uri, verifier):
        self._token({"code": params.get("code", ""), "grant_type": "authorization_code",
                     "redirect_uri": redirect_uri, "code_verifier": verifier})
        ch = self.channel()
        self.set_account({"name": ch.get("snippet", {}).get("title", "")})

    def access_token(self) -> str:
        tok = self.token()
        if not tok.get("access_token"):
            raise PlatformError("youtube", "not_connected", "", "YouTube ist nicht verbunden.")
        if not self.expired(tok):
            return tok["access_token"]
        if not tok.get("refresh_token"):
            raise PlatformError("youtube", "invalid_grant", "", HINTS["invalid_grant"])
        return self._token({"grant_type": "refresh_token", "refresh_token": tok["refresh_token"]})["access_token"]

    def _api(self, path: str, params: dict) -> dict:
        status, _, raw = http("GET", f"{API}/{path}", params=params, platform="youtube",
                              headers={"Authorization": f"Bearer {self.access_token()}"})
        out = parse_json(raw)
        if status >= 400:
            raise _err(out, status)
        return out

    def channel(self) -> dict:
        items = self._api("channels", {"part": "snippet,statistics,contentDetails", "mine": "true"}).get("items", [])
        if not items:
            raise PlatformError("youtube", "youtubeSignupRequired", "", HINTS["youtubeSignupRequired"])
        return items[0]

    # ---------- Posten ----------
    def publish(self, path: Path, text: dict, on_progress=None) -> dict:
        meta = {"snippet": {"title": clean_title(text.get("title") or text.get("caption", "")),
                            "description": text["full"][:self.max_caption],
                            "tags": _tags(text.get("hashtags", [])),
                            "categoryId": str(self.s["youtube_category"])},
                "status": {"privacyStatus": self.s["youtube_privacy"], "selfDeclaredMadeForKids": False}}
        size = path.stat().st_size
        status, headers, raw = http("POST", UPLOAD, params={"uploadType": "resumable", "part": "snippet,status"},
                                    data=json.dumps(meta).encode(), platform="youtube", headers={
                                        "Authorization": f"Bearer {self.access_token()}",
                                        "Content-Type": "application/json; charset=UTF-8",
                                        "X-Upload-Content-Length": str(size),
                                        "X-Upload-Content-Type": video_type(path)})
        location = {k.lower(): v for k, v in headers.items()}.get("location")
        if status >= 400 or not location:
            raise _err(parse_json(raw), status)
        with path.open("rb") as f:
            status, _, raw = http("PUT", location, data=f, timeout=3600, platform="youtube", headers={
                "Authorization": f"Bearer {self.access_token()}", "Content-Type": video_type(path),
                "Content-Length": str(size)})
        out = parse_json(raw)
        if status >= 400 or not out.get("id"):
            raise _err(out, status)
        vid = out["id"]
        note = ""
        if (out.get("status") or {}).get("privacyStatus") == "private" and self.s["youtube_privacy"] != "private":
            note = "Google hat das Video privat gesetzt (ungeprüftes API-Projekt) – in YouTube Studio freigeben."
        return {"id": vid, "url": f"https://youtube.com/shorts/{vid}", "note": note}

    # ---------- Statistiken ----------
    def stats(self) -> dict:
        ch = self.channel()
        st = ch.get("statistics", {})
        uploads = ch.get("contentDetails", {}).get("relatedPlaylists", {}).get("uploads")
        posts = []
        if uploads:
            items = self._api("playlistItems", {"part": "contentDetails", "playlistId": uploads,
                                                "maxResults": 50}).get("items", [])
            ids = [i["contentDetails"]["videoId"] for i in items if i.get("contentDetails")]
            if ids:
                for v in self._api("videos", {"part": "snippet,statistics", "id": ",".join(ids)}).get("items", []):
                    s, sn = v.get("statistics", {}), v.get("snippet", {})
                    posts.append({"id": v["id"], "title": sn.get("title", ""), "created": _ts(sn.get("publishedAt")),
                                  "url": f"https://youtu.be/{v['id']}", "views": _int(s.get("viewCount")),
                                  "likes": _int(s.get("likeCount")), "comments": _int(s.get("commentCount")),
                                  "shares": None})
        return {"account": {"name": ch.get("snippet", {}).get("title", ""),
                            "followers": _int(st.get("subscriberCount")), "total_views": _int(st.get("viewCount")),
                            "media_count": _int(st.get("videoCount"))}, "posts": posts}


def _tags(tags: list[str]) -> list[str]:
    out, total = [], 0
    for t in tags:
        t = t.strip().lstrip("#")
        if t and total + len(t) + 1 <= 450:
            out.append(t)
            total += len(t) + 1
    return out


def _int(v):
    try:
        return int(v)
    except (TypeError, ValueError):
        return None


def _ts(iso: str | None) -> float:
    if not iso:
        return 0.0
    from datetime import datetime, timezone
    return datetime.strptime(iso[:19], "%Y-%m-%dT%H:%M:%S").replace(tzinfo=timezone.utc).timestamp()
