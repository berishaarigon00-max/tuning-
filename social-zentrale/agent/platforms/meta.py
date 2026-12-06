"""Facebook-Seite + Instagram (Business/Creator) über eine gemeinsame Meta-Anmeldung (Facebook Login).

Eine Meta-App im Entwicklungsmodus genügt für dein eigenes Konto (du bist Admin der App) –
keine App-Prüfung nötig. Instagram muss ein Business- oder Creator-Konto sein und mit
einer Facebook-Seite verknüpft sein (Meta-Vorgabe).
"""

from __future__ import annotations

import os
import time
from pathlib import Path

from .base import Platform, PlatformError, form, http, multipart, parse_json, video_type

VERSION = os.environ.get("ZENTRALE_GRAPH_VERSION", "v27.0")
GRAPH = f"https://graph.facebook.com/{VERSION}"
GRAPH_VIDEO = f"https://graph-video.facebook.com/{VERSION}"
RUPLOAD = "https://rupload.facebook.com"
IMAGE_TYPES = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".webp": "image/webp"}
DIALOG = f"https://www.facebook.com/{VERSION}/dialog/oauth"

SCOPES = ["pages_show_list", "pages_read_engagement", "pages_manage_posts", "read_insights",
          "business_management", "instagram_basic", "instagram_content_publish", "instagram_manage_insights"]

HINTS = {
    190: "Meta-Anmeldung abgelaufen oder widerrufen – neu verbinden.",
    200: "Berechtigung fehlt – neu verbinden und alle Häkchen (Seite + Instagram-Konto) setzen.",
    10: "Berechtigung fehlt – neu verbinden und alle Häkchen setzen.",
    4: "Meta-Aufruflimit erreicht – später erneut versuchen.",
    17: "Meta-Aufruflimit erreicht – später erneut versuchen.",
    32: "Meta-Aufruflimit erreicht – später erneut versuchen.",
    9007: "Instagram verarbeitet das Video noch.",
    36003: "Seitenverhältnis nicht erlaubt (Reels: 9:16 empfohlen).",
}


def _err(platform: str, body: dict, status: int) -> PlatformError:
    e = body.get("error") or {}
    code = e.get("code")
    return PlatformError(platform, f"meta_{code or status}", e.get("error_user_msg") or e.get("message", ""),
                         HINTS.get(code, ""))


class MetaBase(Platform):
    token_name = "meta"
    setup_fields = ("meta_app_id", "meta_app_secret")

    def graph(self, method: str, path: str, *, params: dict | None = None, data: dict | None = None,
              base: str | None = None, token: str | None = None) -> dict:
        params = dict(params or {})
        if token is None:
            token = self.page()["access_token"]
        if token:  # "" = ohne Token (Anmelde-Aufrufe)
            params["access_token"] = token
        body = form(data) if data is not None else (b"" if method == "POST" else None)
        status, _, raw = http(method, f"{base or GRAPH}/{path.lstrip('/')}", params=params, data=body,
                              headers={"Content-Type": "application/x-www-form-urlencoded"} if body is not None else {},
                              platform=self.key, timeout=120)
        out = parse_json(raw)
        if status >= 400 or "error" in out:
            raise _err(self.key, out, status)
        return out

    # ---------- gemeinsame Anmeldung ----------
    def auth_url(self, redirect_uri, state):
        q = form({"client_id": self.s["meta_app_id"], "redirect_uri": redirect_uri, "state": state,
                  "response_type": "code", "scope": ",".join(SCOPES)}).decode()
        return f"{DIALOG}?{q}", ""

    def finish_auth(self, params, redirect_uri, verifier):
        app = {"client_id": self.s["meta_app_id"], "client_secret": self.s["meta_app_secret"]}
        short = self.graph("GET", "oauth/access_token", token="", params={
            **app, "redirect_uri": redirect_uri, "code": params.get("code", "")})
        long = self.graph("GET", "oauth/access_token", token="", params={
            **app, "grant_type": "fb_exchange_token", "fb_exchange_token": short["access_token"]})
        user_token = long["access_token"]
        pages = self.graph("GET", "me/accounts", token=user_token, params={
            "fields": "id,name,access_token,instagram_business_account{id,username}", "limit": 100}).get("data", [])
        if not pages:
            raise PlatformError(self.key, "no_pages", "",
                                "Keine Facebook-Seite gefunden. Du brauchst eine Seite (auch für Instagram) "
                                "und musst sie bei der Anmeldung auswählen.")
        self.save_token({"access_token": user_token, "pages": pages,
                         "expires_at": time.time() + float(long.get("expires_in") or 60 * 86400)})
        if self.s.get("meta_page_id") not in {p["id"] for p in pages}:
            self.store.update_settings({"meta_page_id": pages[0]["id"]})
        self.store.meta.setdefault("accounts", {})
        self._remember_accounts()

    def pages(self) -> list[dict]:
        return self.token().get("pages", [])

    def page(self) -> dict:
        pages = self.pages()
        for p in pages:
            if p["id"] == self.s.get("meta_page_id"):
                return p
        if pages:
            return pages[0]
        raise PlatformError(self.key, "not_connected", "", "Meta (Facebook/Instagram) ist nicht verbunden.")

    def _remember_accounts(self):
        p = self.page()
        acc = self.store.meta.setdefault("accounts", {})
        acc["facebook"] = {"name": p["name"]}
        ig = p.get("instagram_business_account")
        if ig:
            acc["instagram"] = {"name": "@" + ig.get("username", "")}
        else:
            acc.pop("instagram", None)
        self.store.save()

    def disconnect(self):
        self.store.clear_token("meta")
        for k in ("facebook", "instagram"):
            self.store.meta.get("accounts", {}).pop(k, None)
        self.store.save()


class Facebook(MetaBase):
    key, label = "facebook", "Facebook-Seite"
    max_caption = 5000

    def connected(self) -> bool:
        return bool(self.pages())

    def publish(self, path: Path, text: dict, on_progress=None) -> dict:
        p = self.page()
        if self.s["facebook_format"] == "reel":
            start = self.graph("POST", f"{p['id']}/video_reels", data={"upload_phase": "start"})
            vid = start.get("video_id")
            if not vid:
                raise self.err("bad_response", "Facebook hat keine Video-ID geliefert.")
            size = path.stat().st_size
            with path.open("rb") as f:
                status, _, raw = http("POST", f"{RUPLOAD}/video-upload/{VERSION}/{vid}", data=f, timeout=900,
                                      platform=self.key, headers={
                                          "Authorization": f"OAuth {p['access_token']}", "offset": "0",
                                          "file_size": str(size), "Content-Length": str(size)})
            out = parse_json(raw)
            if status >= 400 or not out.get("success", True) or "error" in out:
                raise _err(self.key, out, status)
            if on_progress:
                on_progress(0.9)
            self.graph("POST", f"{p['id']}/video_reels", data={
                "upload_phase": "finish", "video_id": vid, "video_state": "PUBLISHED",
                "description": text["full"][:self.max_caption]})
            return {"id": vid, "url": f"https://www.facebook.com/reel/{vid}", "note": ""}
        size, ctype, body = multipart({"description": text["full"][:self.max_caption],
                                       "access_token": p["access_token"]}, "source", path, video_type(path))
        status, _, raw = http("POST", f"{GRAPH_VIDEO}/{p['id']}/videos", data=body, timeout=1800,
                              platform=self.key, headers={"Content-Type": ctype, "Content-Length": str(size)})
        out = parse_json(raw)
        if status >= 400 or "error" in out or not out.get("id"):
            raise _err(self.key, out, status)
        return {"id": out["id"], "url": f"https://www.facebook.com/{p['id']}/videos/{out['id']}", "note": ""}

    def upload_photo(self, path: Path, message: str, published: bool) -> dict:
        p = self.page()
        size, ctype, body = multipart({"message": message if published else None,
                                       "published": "true" if published else "false",
                                       "access_token": p["access_token"]}, "source", path,
                                      IMAGE_TYPES.get(path.suffix.lower(), "image/jpeg"))
        status, _, raw = http("POST", f"{GRAPH}/{p['id']}/photos", data=body, timeout=300, platform=self.key,
                              headers={"Content-Type": ctype, "Content-Length": str(size)})
        out = parse_json(raw)
        if status >= 400 or "error" in out or not out.get("id"):
            raise _err(self.key, out, status)
        return out

    def publish_image(self, path: Path, text: dict, on_progress=None) -> dict:
        out = self.upload_photo(path, text["full"][:self.max_caption], published=True)
        post = out.get("post_id") or out["id"]
        return {"id": post, "url": f"https://www.facebook.com/{post}", "note": ""}

    def stats(self) -> dict:
        p = self.page()
        info = self.graph("GET", p["id"], params={"fields": "name,followers_count,fan_count"})
        data = self.graph("GET", f"{p['id']}/posts", params={
            "fields": "id,message,created_time,permalink_url,shares,"
                      "reactions.summary(total_count).limit(0),comments.summary(total_count).limit(0)",
            "limit": 50}).get("data", [])
        posts = [{"id": d["id"], "title": d.get("message", ""), "created": _ts(d.get("created_time")),
                  "url": d.get("permalink_url", ""), "views": None,
                  "likes": (d.get("reactions") or {}).get("summary", {}).get("total_count"),
                  "comments": (d.get("comments") or {}).get("summary", {}).get("total_count"),
                  "shares": (d.get("shares") or {}).get("count", 0)} for d in data]
        return {"account": {"name": info.get("name", ""),
                            "followers": info.get("followers_count", info.get("fan_count"))}, "posts": posts}


class Instagram(MetaBase):
    key, label = "instagram", "Instagram"
    max_caption = 2200

    def ig_id(self) -> str:
        ig = self.page().get("instagram_business_account")
        if not ig:
            raise PlatformError("instagram", "no_instagram", "",
                                "Mit deiner Facebook-Seite ist kein Instagram-Business-/Creator-Konto verknüpft. "
                                "In der Instagram-App: Einstellungen → Kontoart → Professionell, dann mit der Seite verknüpfen.")
        return ig["id"]

    def connected(self) -> bool:
        try:
            return bool(self.pages()) and bool(self.page().get("instagram_business_account"))
        except PlatformError:
            return False

    def publish(self, path: Path, text: dict, on_progress=None, sleep=time.sleep, timeout: float = 900) -> dict:
        ig, token = self.ig_id(), self.page()["access_token"]
        c = self.graph("POST", f"{ig}/media", params={"upload_type": "resumable"}, data={
            "media_type": "REELS", "caption": text["full"][:self.max_caption],
            "share_to_feed": "true" if self.s["instagram_share_to_feed"] else "false"})
        cid, uri = c.get("id"), c.get("uri", "")
        if not cid or not uri.startswith(f"{RUPLOAD}/"):
            raise self.err("bad_response", "Instagram hat keine Upload-Adresse geliefert.")
        size = path.stat().st_size
        with path.open("rb") as f:
            status, _, raw = http("POST", uri, data=f, timeout=900, platform=self.key, headers={
                "Authorization": f"OAuth {token}", "offset": "0", "file_size": str(size),
                "Content-Type": "application/octet-stream", "Content-Length": str(size)})
        out = parse_json(raw)
        if status >= 400 or "error" in out:
            raise _err(self.key, out, status)
        if on_progress:
            on_progress(0.6)
        waited = 0.0
        while True:
            st = self.graph("GET", cid, params={"fields": "status_code,status"})
            code = st.get("status_code")
            if code == "FINISHED":
                break
            if code in ("ERROR", "EXPIRED"):
                raise self.err("processing_failed", "", f"Instagram konnte das Video nicht verarbeiten: {st.get('status', code)}. "
                                                        "Reels brauchen MP4/MOV (H.264), 3 s – 15 min, ideal 9:16.")
            if waited >= timeout:
                raise self.err("timeout", "", "Instagram verarbeitet das Video noch – später erneut „Jetzt posten“.")
            sleep(5)
            waited += 5
        media = self.graph("POST", f"{ig}/media_publish", data={"creation_id": cid})
        mid = media.get("id", "")
        url = ""
        try:
            url = self.graph("GET", mid, params={"fields": "permalink"}).get("permalink", "")
        except PlatformError:
            pass
        return {"id": mid, "url": url, "note": ""}

    def publish_image(self, path: Path, text: dict, on_progress=None, sleep=time.sleep) -> dict:
        """Instagram nimmt Bilder nur per öffentlicher Adresse an. Deshalb: Bild unveröffentlicht auf die
        eigene Facebook-Seite laden, dessen Adresse an Instagram geben, danach wieder löschen."""
        ig = self.ig_id()
        fb = Facebook(self.store)
        photo = fb.upload_photo(path, "", published=False)
        try:
            imgs = self.graph("GET", photo["id"], params={"fields": "images"}).get("images") or []
            if not imgs:
                raise self.err("bad_response", "", "Bildadresse konnte nicht ermittelt werden.")
            url = max(imgs, key=lambda i: i.get("width", 0))["source"]
            c = self.graph("POST", f"{ig}/media", data={"image_url": url, "caption": text["full"][:self.max_caption]})
            cid = c.get("id")
            for _ in range(60):
                code = self.graph("GET", cid, params={"fields": "status_code"}).get("status_code")
                if code == "FINISHED":
                    break
                if code in ("ERROR", "EXPIRED"):
                    raise self.err("processing_failed", "", "Instagram konnte das Bild nicht verarbeiten "
                                                            "(Seitenverhältnis zwischen 4:5 und 1,91:1 nötig).")
                sleep(2)
            mid = self.graph("POST", f"{ig}/media_publish", data={"creation_id": cid}).get("id", "")
        finally:
            try:
                self.graph("DELETE", photo["id"])
            except PlatformError:
                pass
        link = ""
        try:
            link = self.graph("GET", mid, params={"fields": "permalink"}).get("permalink", "")
        except PlatformError:
            pass
        return {"id": mid, "url": link, "note": ""}

    def stats(self) -> dict:
        ig = self.ig_id()
        info = self.graph("GET", ig, params={"fields": "username,followers_count,media_count"})
        media = self.graph("GET", f"{ig}/media", params={
            "fields": "id,caption,media_type,media_product_type,timestamp,permalink,like_count,comments_count",
            "limit": 50}).get("data", [])
        posts = []
        for i, m in enumerate(media):
            p = {"id": m["id"], "title": m.get("caption", ""), "created": _ts(m.get("timestamp")),
                 "url": m.get("permalink", ""), "views": None, "likes": m.get("like_count"),
                 "comments": m.get("comments_count"), "shares": None}
            if i < 25:  # Detailzahlen nur für die neuesten (spart Aufrufe)
                try:
                    rows = self.graph("GET", f"{m['id']}/insights", params={"metric": "views,shares,saved,reach"})
                    vals = {r["name"]: (r.get("values") or [{}])[0].get("value") for r in rows.get("data", [])}
                    p["views"], p["shares"], p["saved"], p["reach"] = (vals.get("views"), vals.get("shares"),
                                                                       vals.get("saved"), vals.get("reach"))
                except PlatformError:
                    pass
            posts.append(p)
        return {"account": {"name": "@" + info.get("username", ""), "followers": info.get("followers_count"),
                            "media_count": info.get("media_count")}, "posts": posts}


def _ts(iso: str | None) -> float:
    if not iso:
        return 0.0
    from datetime import datetime
    return datetime.strptime(iso.replace("Z", "+0000"), "%Y-%m-%dT%H:%M:%S%z").timestamp()
