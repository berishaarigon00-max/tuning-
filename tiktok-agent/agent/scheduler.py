"""Der Agent: schreibt Texte für neue Videos und postet sie zu den geplanten Zeiten."""

from __future__ import annotations

import datetime as dt
import threading
import time

from . import claude_writer, media
from .tiktok import TikTokClient, TikTokError

GRACE = dt.timedelta(hours=2)  # verpasste Termine (Laptop war aus) werden bis 2 h später nachgeholt


def due_slot(settings: dict, last_done: str | None, now: dt.datetime) -> dt.datetime | None:
    """Der jüngste fällige, noch nicht erledigte Termin – oder None."""
    sched = settings["schedule"]
    last = dt.datetime.fromisoformat(last_done) if last_done else None
    best = None
    for day_offset in (1, 0):  # gestern (für Termine kurz vor Mitternacht) und heute
        day = (now - dt.timedelta(days=day_offset)).date()
        if day.weekday() not in sched.get("days", []):
            continue
        for t in sched.get("times", []):
            try:
                hh, mm = (int(x) for x in t.split(":"))
            except ValueError:
                continue
            slot = dt.datetime.combine(day, dt.time(hh, mm))
            if slot <= now and now - slot <= GRACE and (last is None or slot > last):
                best = max(best, slot) if best else slot
    return best


def next_slot(settings: dict, now: dt.datetime) -> dt.datetime | None:
    sched = settings["schedule"]
    for d in range(8):
        day = (now + dt.timedelta(days=d)).date()
        if day.weekday() not in sched.get("days", []):
            continue
        for t in sorted(sched.get("times", [])):
            try:
                hh, mm = (int(x) for x in t.split(":"))
            except ValueError:
                continue
            slot = dt.datetime.combine(day, dt.time(hh, mm))
            if slot > now:
                return slot
    return None


class Agent:
    def __init__(self, store, tiktok: TikTokClient | None = None, writer=claude_writer,
                 clock=dt.datetime.now):
        self.store = store
        self.tiktok = tiktok or TikTokClient(store)
        self.writer = writer
        self.clock = clock
        self._stop = threading.Event()
        self._busy = threading.Lock()
        self.progress: dict[str, float] = {}

    # ---------- Texte ----------
    def write_caption(self, item_id: str) -> dict:
        item = self.store.get(item_id)
        path = self.store.media_path(item)
        frames = media.frames_jpeg(path)
        result = self.writer.write_caption(self.store.settings, frames, item["original_name"],
                                           item.get("note", ""), media.duration_seconds(path))
        status = "freigegeben" if self.store.settings["auto_approve"] else "text_fertig"
        self.store.add_log(f"Text erstellt für „{item['original_name']}“")
        return self.store.update_item(item_id, status=status, error="", **result)

    # ---------- Posten ----------
    def posts_today(self) -> int:
        today = self.clock().date()
        return sum(1 for i in self.store.items if i.get("posted_at")
                   and dt.datetime.fromtimestamp(i["posted_at"]).date() == today)

    def post(self, item_id: str) -> dict:
        item = self.store.get(item_id)
        s = self.store.settings
        path = self.store.media_path(item)
        self.store.update_item(item_id, status="wird_gepostet", error="")
        try:
            info = self.tiktok.creator_info()
            options = info.get("privacy_level_options") or []
            if s["mode"] == "direct" and options and s["privacy_level"] not in options:
                raise TikTokError("privacy_level_option_mismatch")
            max_dur = info.get("max_video_post_duration_sec")
            dur = media.duration_seconds(path)
            if max_dur and dur and dur > max_dur:
                raise TikTokError("duration_too_long", f"Video ist {dur:.0f} s lang, erlaubt sind {max_dur} s.")
            title = claude_writer.full_text(item["caption"], item["hashtags"])
            publish_id = self.tiktok.upload(path, title,
                                            on_progress=lambda p: self.progress.__setitem__(item_id, p))
            self.store.update_item(item_id, publish_id=publish_id)
            self.tiktok.wait_done(publish_id)
        except TikTokError as e:
            self.store.add_log(f"Posten fehlgeschlagen („{item['original_name']}“): {e}", "error")
            return self.store.update_item(item_id, status="fehler", error=str(e))
        finally:
            self.progress.pop(item_id, None)
        where = "als Entwurf in deine TikTok-App geschickt" if s["mode"] == "inbox" else "veröffentlicht"
        self.store.add_log(f"„{item['original_name']}“ {where}.")
        return self.store.update_item(item_id, status="gepostet", posted_at=time.time())

    def next_to_post(self) -> dict | None:
        ready = [i for i in self.store.items if i["status"] == "freigegeben"]
        return min(ready, key=lambda i: i["created"]) if ready else None

    # ---------- Hintergrund-Schleife ----------
    def tick(self) -> None:
        if not self._busy.acquire(blocking=False):
            return
        try:
            for item in [i for i in self.store.items if i["status"] == "neu"]:
                try:
                    self.write_caption(item["id"])
                except claude_writer.WriterError as e:
                    self.store.update_item(item["id"], status="fehler", error=str(e))
                    self.store.add_log(f"Text fehlgeschlagen: {e}", "error")
                    break  # z. B. Schlüssel fehlt: nicht alle Videos durchprobieren

            now = self.clock()
            slot = due_slot(self.store.settings, self.store.meta.get("last_slot"), now)
            if slot is None:
                return
            self.store.meta["last_slot"] = slot.isoformat()
            self.store.save()
            if not self.tiktok.connected():
                self.store.add_log("Termin übersprungen: TikTok ist nicht verbunden.", "error")
                return
            if self.posts_today() >= int(self.store.settings["max_posts_per_day"]):
                self.store.add_log("Termin übersprungen: Tageslimit erreicht.")
                return
            item = self.next_to_post()
            if item is None:
                self.store.add_log("Termin erreicht, aber kein freigegebenes Video in der Warteschlange.")
                return
            self.post(item["id"])
        finally:
            self._busy.release()

    def run_now(self, fn, *args):
        """Aktion aus der Oberfläche im Hintergrund ausführen (blockiert den Agenten-Takt)."""
        def job():
            with self._busy:
                try:
                    fn(*args)
                except claude_writer.WriterError as e:
                    self.store.update_item(args[0], status="fehler", error=str(e))
                    self.store.add_log(str(e), "error")
        threading.Thread(target=job, daemon=True).start()

    def start(self, interval: float = 20) -> None:
        def loop():
            while not self._stop.is_set():
                try:
                    self.tick()
                except Exception as e:  # Agent soll nie still sterben
                    self.store.add_log(f"Unerwarteter Fehler: {e}", "error")
                self._stop.wait(interval)
        threading.Thread(target=loop, daemon=True).start()

    def stop(self) -> None:
        self._stop.set()
