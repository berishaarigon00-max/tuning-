"""Der Agent: schreibt Texte, postet zu geplanten Zeiten, holt Statistiken, erstellt Wochenberichte."""

from __future__ import annotations

import datetime as dt
import threading
import time

from . import analytics, claude_writer, media
from .platforms import ORDER, PlatformError, make_all

GRACE = dt.timedelta(hours=2)          # verpasste Auto-Termine werden bis 2 h später nachgeholt
SCHEDULED_GRACE = 12 * 3600            # fest geplante Beiträge bis 12 h später nachholen
STATS_EVERY = 6 * 3600                 # Statistiken alle 6 Stunden aktualisieren


def _slots(settings: dict, day: dt.date):
    if day.weekday() not in settings["schedule"].get("days", []):
        return
    for t in sorted(settings["schedule"].get("times", [])):
        try:
            hh, mm = (int(x) for x in t.split(":"))
        except ValueError:
            continue
        yield dt.datetime.combine(day, dt.time(hh, mm))


def due_slot(settings: dict, last_done: str | None, now: dt.datetime) -> dt.datetime | None:
    """Der jüngste fällige, noch nicht erledigte Auto-Termin – oder None."""
    last = dt.datetime.fromisoformat(last_done) if last_done else None
    best = None
    for off in (1, 0):
        for slot in _slots(settings, (now - dt.timedelta(days=off)).date()):
            if slot <= now and now - slot <= GRACE and (last is None or slot > last):
                best = max(best, slot) if best else slot
    return best


def next_slot(settings: dict, now: dt.datetime) -> dt.datetime | None:
    for d in range(8):
        for slot in _slots(settings, (now + dt.timedelta(days=d)).date()):
            if slot > now:
                return slot
    return None


def overall_status(item: dict) -> str:
    res = [item.get("results", {}).get(t, {}).get("status") for t in item["targets"]]
    if all(r == "gepostet" for r in res):
        return "gepostet"
    if any(r == "gepostet" for r in res):
        return "teilweise"
    return "fehler"


class Agent:
    def __init__(self, store, platforms: dict | None = None, writer=claude_writer, clock=dt.datetime.now):
        self.store = store
        self.platforms = platforms or make_all(store)
        self.writer = writer
        self.clock = clock
        self._stop = threading.Event()
        self._busy = threading.Lock()
        self.progress: dict[str, float] = {}

    # ---------- Texte ----------
    def write_texts(self, item_id: str) -> dict:
        item = self.store.get(item_id)
        if self.store.settings["text_source"] == "manual":
            return self.store.update_item(item_id, status="text_fertig", error="")
        path = self.store.media_path(item)
        result = self.writer.write_texts(self.store.settings, media.preview_images(path), item["original_name"],
                                         item.get("note", ""), media.duration_seconds(path), item["targets"],
                                         kind=item.get("kind", "video"))
        status = "freigegeben" if self.store.settings["auto_approve"] else "text_fertig"
        self.store.add_log(f"Texte erstellt für „{item['original_name']}“")
        return self.store.update_item(item_id, status=status, error="", texts=result["texts"], reason=result["reason"])

    # ---------- Posten ----------
    def posts_today(self) -> int:
        today = self.clock().date()
        n = 0
        for i in self.store.items:
            times = [r.get("posted_at") for r in i.get("results", {}).values() if r.get("posted_at")]
            if times and dt.datetime.fromtimestamp(min(times)).date() == today:
                n += 1
        return n

    def post(self, item_id: str) -> dict:
        item = self.store.get(item_id)
        path = self.store.media_path(item)
        self.store.update_item(item_id, status="wird_gepostet", error="")
        shorts = self.store.settings["youtube_shorts_tag"]
        for key in [k for k in ORDER if k in item["targets"]]:
            if item.get("results", {}).get(key, {}).get("status") == "gepostet":
                continue  # schon erledigt (z. B. bei erneutem Versuch nach Teilfehler)
            plat = self.platforms[key]
            text = dict(item["texts"].get(key) or {"caption": "", "hashtags": []})
            text["full"] = claude_writer.full_text(key, text, shorts)
            self.store.set_result(item_id, key, status="wird_gepostet", error="")
            pkey = f"{item_id}:{key}"
            try:
                if not plat.connected():
                    raise PlatformError(key, "not_connected", "", f"{plat.label} ist nicht verbunden.")
                fn = plat.publish_image if item.get("kind") == "image" else plat.publish
                res = fn(path, text, on_progress=lambda p, k=pkey: self.progress.__setitem__(k, p))
            except PlatformError as e:
                self.store.set_result(item_id, key, status="fehler", error=str(e))
                self.store.add_log(f"{plat.label}: „{item['original_name']}“ fehlgeschlagen – {e}", "error")
                continue
            except Exception as e:  # unerwartet: Plattform überspringen, nicht alles abbrechen
                self.store.set_result(item_id, key, status="fehler", error=f"Unerwarteter Fehler: {e}")
                self.store.add_log(f"{plat.label}: unerwarteter Fehler – {e}", "error")
                continue
            finally:
                self.progress.pop(pkey, None)
            self.store.set_result(item_id, key, status="gepostet", id=res.get("id", ""), url=res.get("url", ""),
                                  note=res.get("note", ""), error="", posted_at=time.time())
            self.store.add_log(f"{plat.label}: „{item['original_name']}“ "
                               f"{'als Entwurf gesendet' if res.get('note', '').startswith('Entwurf') else 'gepostet'}.")
        return self.store.update_item(item_id, status=overall_status(self.store.get(item_id)))

    def next_auto_item(self) -> dict | None:
        ready = [i for i in self.store.items if i["status"] == "freigegeben" and not i.get("scheduled_at")]
        return min(ready, key=lambda i: i["created"]) if ready else None

    # ---------- Statistiken & Bericht ----------
    def refresh_stats(self, force: bool = False) -> dict:
        last = self.store.meta.get("stats_at", 0)
        if not force and time.time() - last < STATS_EVERY:
            return {}
        if not any(p.connected() for p in self.platforms.values()):
            return {}
        errors = analytics.refresh(self.store, self.platforms)
        self.store.meta["stats_at"] = time.time()
        self.store.save()
        for k, e in errors.items():
            self.store.add_log(f"Statistik {self.platforms[k].label}: {e}", "error")
        return errors

    def analyze(self, days: int = 30) -> dict:
        dash = analytics.dashboard(self.store.load_stats(), days)
        result = self.writer.analyze(self.store.settings, analytics.summary_for_claude(dash))
        stats = self.store.load_stats()
        stats["analysis"] = {"at": time.time(), "days": days, **result}
        self.store.save_stats(stats)
        return result

    def weekly_report(self, now: dt.datetime) -> str | None:
        """Montags ab 8 Uhr: Bericht der letzten 7 Tage speichern (mit Claude-Analyse, falls möglich)."""
        if not self.store.settings["weekly_report"] or now.weekday() != 0 or now.hour < 8:
            return None
        week = now.strftime("%G-W%V")
        if self.store.meta.get("report_week") == week:
            return None
        self.store.meta["report_week"] = week
        self.store.save()
        if not any(p.connected() for p in self.platforms.values()):
            return None
        self.refresh_stats(force=True)
        analysis = None
        try:
            analysis = self.analyze(7)
        except claude_writer.WriterError as e:
            self.store.add_log(f"Wochenbericht ohne Claude-Analyse: {e}", "error")
        dash = analytics.dashboard(self.store.load_stats(), 7)
        name = f"wochenbericht-{now.date().isoformat()}.html"
        (self.store.report_dir / name).write_text(
            analytics.report_html(dash, analysis, f"Wochenbericht {now.strftime('%d.%m.%Y')}"), "utf-8")
        self.store.add_log(f"Wochenbericht erstellt: {name} (Tab „Berichte“)")
        return name

    # ---------- Hintergrund-Schleife ----------
    def tick(self) -> None:
        if not self._busy.acquire(blocking=False):
            return
        try:
            self._tick()
        finally:
            self._busy.release()

    def _tick(self) -> None:
        for item in [i for i in self.store.items if i["status"] == "neu"]:
            try:
                self.write_texts(item["id"])
            except claude_writer.WriterError as e:
                self.store.update_item(item["id"], status="fehler", error=str(e))
                self.store.add_log(f"Texte fehlgeschlagen: {e}", "error")
                break  # z. B. Schlüssel fehlt: nicht alle Videos durchprobieren

        now = self.clock()
        ts = now.timestamp()
        # 1) fest geplante Beiträge
        for item in sorted([i for i in self.store.items if i["status"] == "freigegeben" and i.get("scheduled_at")
                            and i["scheduled_at"] <= ts], key=lambda i: i["scheduled_at"]):
            if ts - item["scheduled_at"] > SCHEDULED_GRACE:
                self.store.update_item(item["id"], status="text_fertig", scheduled_at=None,
                                       error="Termin verpasst (Programm lief nicht) – bitte neu planen.")
                self.store.add_log(f"Termin verpasst: „{item['original_name']}“", "error")
                continue
            self.post(item["id"])
        # 2) automatische Zeitfenster für freigegebene Beiträge ohne festen Termin
        slot = due_slot(self.store.settings, self.store.meta.get("last_slot"), now)
        if slot is not None:
            self.store.meta["last_slot"] = slot.isoformat()
            self.store.save()
            item = self.next_auto_item()
            if item is None:
                self.store.add_log("Zeitfenster erreicht, aber kein freigegebener Beitrag in der Warteschlange.")
            elif self.posts_today() >= int(self.store.settings["max_posts_per_day"]):
                self.store.add_log("Zeitfenster übersprungen: Tageslimit erreicht.")
            else:
                self.post(item["id"])
        # 3) Statistiken + Wochenbericht
        self.refresh_stats()
        self.weekly_report(now)

    def run_now(self, fn, *args):
        """Aktion aus der Oberfläche im Hintergrund ausführen (nacheinander mit dem Agenten-Takt)."""
        def job():
            with self._busy:
                try:
                    fn(*args)
                except claude_writer.WriterError as e:
                    if args and self.store.get(str(args[0])):
                        self.store.update_item(args[0], status="fehler", error=str(e))
                    self.store.add_log(str(e), "error")
                except Exception as e:
                    self.store.add_log(f"Unerwarteter Fehler: {e}", "error")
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
