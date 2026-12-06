"""Statistiken: abrufen, Verlauf speichern, Kennzahlen, beste Postzeiten, CSV und Bericht."""

from __future__ import annotations

import csv
import datetime as dt
import html
import io
import statistics
import time

from .platforms import ORDER, PlatformError

LABELS = {"tiktok": "TikTok", "instagram": "Instagram", "youtube": "YouTube", "facebook": "Facebook"}
DAYS_DE = ["Mo", "Di", "Mi", "Do", "Fr", "Sa", "So"]
BLOCKS = [f"{h:02d}–{h + 3:02d}" for h in range(0, 24, 3)]  # 3-Stunden-Blöcke
# Kategorische Farben (Reihenfolge fest, CVD-geprüft) – hell für den Bericht, dunkel für die App
COLORS_LIGHT = {"tiktok": "#257de0", "instagram": "#f47230", "youtube": "#00b894", "facebook": "#f2a600"}


def refresh(store, platforms: dict, only: list[str] | None = None) -> dict[str, str]:
    """Holt Statistiken aller verbundenen Plattformen. Gibt {plattform: fehlertext} zurück."""
    stats = store.load_stats()
    errors = {}
    today = dt.date.today().isoformat()
    for key, p in platforms.items():
        if (only and key not in only) or not p.connected():
            continue
        try:
            data = p.stats()
        except PlatformError as e:
            errors[key] = str(e)
            continue
        acc, posts = data["account"], data["posts"]
        stats["accounts"][key] = acc
        stats["posts"][key] = posts
        stats["fetched_at"][key] = time.time()
        hist = [h for h in stats["history"].get(key, []) if h["date"] != today]
        hist.append({"date": today, "followers": acc.get("followers"),
                     "views": sum(p.get("views") or 0 for p in posts)})
        stats["history"][key] = hist[-730:]
    store.save_stats(stats)
    return errors


def _num(v) -> float:
    return float(v or 0)


def interactions(p: dict) -> float:
    return _num(p.get("likes")) + _num(p.get("comments")) + _num(p.get("shares"))


def _metric(p: dict) -> float:
    """Leistungswert eines Posts: Aufrufe, wenn bekannt, sonst Interaktionen."""
    return _num(p["views"]) if p.get("views") is not None else interactions(p)


def scored_posts(stats: dict) -> list[dict]:
    """Alle Posts mit 'perf' = Wert relativ zum Median der eigenen Plattform (1.0 = normal)."""
    out = []
    for key in ORDER:
        posts = [dict(p, platform=key) for p in stats["posts"].get(key, []) if p.get("created")]
        if not posts:
            continue
        med = statistics.median(_metric(p) for p in posts) or 1.0
        for p in posts:
            p["perf"] = round(_metric(p) / med, 2)
            out.append(p)
    return out


def best_times(posts: list[dict], tz=None) -> dict:
    grid = [[{"sum": 0.0, "n": 0} for _ in BLOCKS] for _ in DAYS_DE]
    for p in posts:
        t = dt.datetime.fromtimestamp(p["created"], tz)
        cell = grid[t.weekday()][t.hour // 3]
        cell["sum"] += p["perf"]
        cell["n"] += 1
    cells = []
    for d, row in enumerate(grid):
        for b, c in enumerate(row):
            c["avg"] = round(c["sum"] / c["n"], 2) if c["n"] else None
            if c["n"]:
                cells.append((d, b, c))
    multi = [x for x in cells if x[2]["n"] >= 2] or cells
    top = sorted(multi, key=lambda x: x[2]["avg"], reverse=True)[:3]
    n = len(posts)
    return {"grid": [[{"avg": c["avg"], "n": c["n"]} for c in row] for row in grid],
            "top": [{"day": DAYS_DE[d], "block": BLOCKS[b], "avg": c["avg"], "n": c["n"]} for d, b, c in top],
            "posts": n,
            "confidence": "gut" if n >= 40 else "mittel" if n >= 15 else "gering"}


def dashboard(stats: dict, days: int = 30, now: float | None = None) -> dict:
    now = now or time.time()
    start = now - days * 86400
    posts = scored_posts(stats)
    plats = {}
    for key in ORDER:
        acc = stats["accounts"].get(key)
        if not acc:
            continue
        hist = [h for h in stats["history"].get(key, []) if h.get("followers") is not None]
        start_date = dt.date.fromtimestamp(start).isoformat()
        in_range = [h for h in hist if h["date"] >= start_date]
        base = in_range[0]["followers"] if in_range else None
        recent = [p for p in posts if p["platform"] == key and p["created"] >= start]
        views = [p["views"] for p in recent if p.get("views") is not None]
        inter = sum(interactions(p) for p in recent)
        plats[key] = {
            "label": LABELS[key], "name": acc.get("name", ""), "followers": acc.get("followers"),
            "follower_change": (acc.get("followers") - base) if (base is not None and acc.get("followers") is not None) else None,
            "posts": len(recent), "views": sum(views) if views else None, "interactions": int(inter),
            "engagement": round(inter / sum(views) * 100, 2) if views and sum(views) else None,
            "history": [{"date": h["date"], "followers": h["followers"]} for h in in_range],
            "fetched_at": stats["fetched_at"].get(key),
        }
    recent_all = [p for p in posts if p["created"] >= start]
    top = sorted(recent_all, key=lambda p: p["perf"], reverse=True)[:10]
    return {"days": days, "platforms": plats,
            "top_posts": [_post_view(p) for p in top],
            "best_times": best_times([p for p in posts if p["created"] >= now - 180 * 86400]),
            "totals": {"followers": sum(p["followers"] or 0 for p in plats.values()),
                       "posts": sum(p["posts"] for p in plats.values()),
                       "views": sum(p["views"] or 0 for p in plats.values()),
                       "interactions": sum(p["interactions"] for p in plats.values())}}


def _post_view(p: dict) -> dict:
    return {"platform": p["platform"], "title": (p.get("title") or "")[:140], "created": p["created"],
            "url": p.get("url", ""), "views": p.get("views"), "likes": p.get("likes"),
            "comments": p.get("comments"), "shares": p.get("shares"), "perf": p["perf"]}


def summary_for_claude(dash: dict) -> dict:
    return {
        "zeitraum_tage": dash["days"],
        "plattformen": {LABELS[k]: {kk: v[kk] for kk in ("followers", "follower_change", "posts", "views",
                                                         "interactions", "engagement")}
                        for k, v in dash["platforms"].items()},
        "top_posts": [{"plattform": LABELS[p["platform"]], "text": p["title"][:100],
                       "wochentag_uhrzeit": dt.datetime.fromtimestamp(p["created"]).strftime("%a %H:%M"),
                       "aufrufe": p["views"], "likes": p["likes"], "kommentare": p["comments"],
                       "leistung_vs_median": p["perf"]} for p in dash["top_posts"]],
        "beste_zeitbloecke": dash["best_times"]["top"],
        "anzahl_posts_fuer_zeitanalyse": dash["best_times"]["posts"],
    }


def csv_export(stats: dict, days: int = 30) -> str:
    """CSV für Excel (deutsch: Semikolon, Dezimalkomma, UTF-8 mit BOM)."""
    start = time.time() - days * 86400
    buf = io.StringIO()
    w = csv.writer(buf, delimiter=";")
    w.writerow(["Plattform", "Datum", "Uhrzeit", "Text/Titel", "Aufrufe", "Likes", "Kommentare", "Geteilt",
                "Engagement-Rate %", "Leistung vs. Durchschnitt", "Link"])
    for p in sorted(scored_posts(stats), key=lambda p: p["created"], reverse=True):
        if p["created"] < start:
            continue
        t = dt.datetime.fromtimestamp(p["created"])
        er = (interactions(p) / p["views"] * 100) if p.get("views") else None
        w.writerow([LABELS[p["platform"]], t.strftime("%d.%m.%Y"), t.strftime("%H:%M"),
                    " ".join((p.get("title") or "").split())[:300],
                    *("" if p.get(k) is None else p[k] for k in ("views", "likes", "comments", "shares")),
                    "" if er is None else f"{er:.2f}".replace(".", ","), f"{p['perf']:.2f}".replace(".", ","),
                    p.get("url", "")])
    return "﻿" + buf.getvalue()


# ---------------- Bericht (druckbar → „Als PDF speichern“) ----------------

def _fmt(v, suffix="") -> str:
    if v is None:
        return "–"
    if isinstance(v, float) and not v.is_integer():
        return f"{v:,.2f}".replace(",", "X").replace(".", ",").replace("X", ".") + suffix
    return f"{int(v):,}".replace(",", ".") + suffix


def _spark(points: list[float], color: str, w=220, h=48) -> str:
    if len(points) < 2:
        return '<span class="mute">Verlauf entsteht ab dem 2. Abruf</span>'
    lo, hi = min(points), max(points)
    span = (hi - lo) or 1
    xy = [(i * (w - 8) / (len(points) - 1) + 4, h - 6 - (v - lo) / span * (h - 12)) for i, v in enumerate(points)]
    path = " ".join(f"{'M' if i == 0 else 'L'}{x:.1f},{y:.1f}" for i, (x, y) in enumerate(xy))
    lx, ly = xy[-1]
    return (f'<svg width="{w}" height="{h}" viewBox="0 0 {w} {h}" role="img" aria-label="Follower-Verlauf">'
            f'<path d="{path}" fill="none" stroke="{color}" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>'
            f'<circle cx="{lx:.1f}" cy="{ly:.1f}" r="4" fill="{color}" stroke="#fff" stroke-width="2"/></svg>')


def report_html(dash: dict, analysis: dict | None, title: str = "Social-Media-Bericht") -> str:
    e = html.escape
    rows = []
    for k, p in dash["platforms"].items():
        ch = p["follower_change"]
        rows.append(f"<tr><td><span class='dot' style='background:{COLORS_LIGHT[k]}'></span>{e(p['label'])}"
                    f"<div class='mute'>{e(p['name'])}</div></td><td>{_fmt(p['followers'])}</td>"
                    f"<td>{'–' if ch is None else ('+' if ch >= 0 else '') + _fmt(ch)}</td><td>{_fmt(p['posts'])}</td>"
                    f"<td>{_fmt(p['views'])}</td><td>{_fmt(p['interactions'])}</td><td>{_fmt(p['engagement'], ' %')}</td>"
                    f"<td>{_spark([h['followers'] for h in p['history']], COLORS_LIGHT[k])}</td></tr>")
    top = "".join(
        f"<tr><td>{e(LABELS[p['platform']])}</td><td>{dt.datetime.fromtimestamp(p['created']).strftime('%d.%m. %H:%M')}</td>"
        f"<td>{e(p['title'][:90]) or '<span class=mute>(ohne Text)</span>'}</td><td>{_fmt(p['views'])}</td>"
        f"<td>{_fmt(p['likes'])}</td><td>{_fmt(p['comments'])}</td><td>{_fmt(p['perf'])}×</td></tr>"
        for p in dash["top_posts"]) or "<tr><td colspan=7 class=mute>Keine Posts im Zeitraum.</td></tr>"
    bt = dash["best_times"]
    vals = [c["avg"] for row in bt["grid"] for c in row if c["avg"] is not None]
    hi = max(vals) if vals else 1
    ramp = ["#cce3fd", "#9dc8f7", "#6aabf1", "#338ced", "#2370cd", "#17579f", "#0e3d7e"]
    heat = "<tr><th></th>" + "".join(f"<th>{b}</th>" for b in BLOCKS) + "</tr>"
    for d, row in enumerate(bt["grid"]):
        heat += f"<tr><th>{DAYS_DE[d]}</th>"
        for c in row:
            if c["avg"] is None:
                heat += "<td class='hc empty'></td>"
            else:
                i = min(len(ramp) - 1, int(c["avg"] / hi * (len(ramp) - 1)))
                fg = "#fff" if i >= 3 else "#191919"
                val = f"{c['avg']:.1f}".replace(".", ",")
                heat += (f"<td class='hc' style='background:{ramp[i]};color:{fg}' "
                         f"title='{c['n']} Posts, Leistung {val}×'>{val}×</td>")
        heat += "</tr>"
    ana = ""
    if analysis:
        li = lambda xs: "".join(f"<li>{e(x)}</li>" for x in xs)  # noqa: E731
        ana = (f"<h2>Einschätzung von Claude</h2><p>{e(analysis['summary'])}</p>"
               f"<div class='two'><div><h3>Was gut lief</h3><ul>{li(analysis['highlights'])}</ul></div>"
               f"<div><h3>Was du ändern solltest</h3><ul>{li(analysis['improvements'])}</ul></div></div>"
               f"<h3>Beste Postzeiten</h3><p>{e(analysis['best_times'])}</p>"
               f"<h3>Nächste Video-Ideen</h3><ul>{li(analysis['next_ideas'])}</ul>")
    t = dash["totals"]
    return f"""<!doctype html><html lang="de"><head><meta charset="utf-8"><title>{e(title)}</title>
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
body{{font:14px/1.5 system-ui,-apple-system,Segoe UI,Roboto,sans-serif;color:#191919;background:#fff;max-width:1000px;margin:0 auto;padding:28px 16px}}
h1{{font-size:24px;margin:0}}h2{{font-size:18px;margin:28px 0 10px}}h3{{font-size:15px;margin:14px 0 6px}}
.mute{{color:#666;font-size:12px}}table{{border-collapse:collapse;width:100%}}th,td{{text-align:left;padding:7px 8px;border-bottom:1px solid #e5e5e5;vertical-align:middle}}
th{{font-size:12px;color:#666;font-weight:600}}.kpis{{display:grid;grid-template-columns:repeat(4,1fr);gap:12px;margin-top:16px}}
.kpi{{border:1px solid #e5e5e5;border-radius:10px;padding:12px}}.kpi b{{display:block;font-size:24px}}
.dot{{display:inline-block;width:10px;height:10px;border-radius:50%;margin-right:6px}}
.hc{{text-align:center;font-size:12px;border:2px solid #fff;border-radius:4px;min-width:44px}}.hc.empty{{background:#f4f4f4}}
.two{{display:grid;grid-template-columns:1fr 1fr;gap:20px}}.bar{{display:flex;gap:10px;margin:14px 0}}
button{{font:inherit;padding:8px 14px;border-radius:8px;border:1px solid #ccc;background:#f6f6f6;cursor:pointer}}
@media(max-width:700px){{.kpis,.two{{grid-template-columns:1fr 1fr}}.wide{{overflow-x:auto}}}}
@media print{{.bar{{display:none}}body{{padding:0}}}}
</style></head><body>
<div class="bar"><button onclick="print()">Als PDF speichern / drucken</button><button onclick="history.back()">Zurück</button></div>
<h1>{e(title)}</h1><div class="mute">Letzte {dash['days']} Tage · erstellt am {dt.datetime.now().strftime('%d.%m.%Y %H:%M')}</div>
<div class="kpis"><div class="kpi"><span class="mute">Follower gesamt</span><b>{_fmt(t['followers'])}</b></div>
<div class="kpi"><span class="mute">Posts</span><b>{_fmt(t['posts'])}</b></div>
<div class="kpi"><span class="mute">Aufrufe</span><b>{_fmt(t['views'])}</b></div>
<div class="kpi"><span class="mute">Interaktionen</span><b>{_fmt(t['interactions'])}</b></div></div>
<h2>Plattformen</h2><div class="wide"><table><tr><th>Plattform</th><th>Follower</th><th>Veränderung</th><th>Posts</th><th>Aufrufe</th>
<th>Interaktionen</th><th>Engagement</th><th>Follower-Verlauf</th></tr>{''.join(rows) or '<tr><td colspan=8 class=mute>Noch keine Plattform verbunden.</td></tr>'}</table></div>
<div class="mute">Engagement = (Likes + Kommentare + Geteilt) ÷ Aufrufe. Facebook liefert keine Aufrufe pro Beitrag.</div>
<h2>Top-Posts</h2><div class="wide"><table><tr><th>Plattform</th><th>Datum</th><th>Text</th><th>Aufrufe</th><th>Likes</th><th>Kommentare</th><th>Leistung</th></tr>{top}</table></div>
<div class="mute">Leistung = Aufrufe (bzw. Interaktionen) im Vergleich zum Durchschnittspost derselben Plattform. 2,0× = doppelt so gut.</div>
<h2>Beste Postzeiten</h2><div class="wide"><table>{heat}</table></div>
<div class="mute">Grundlage: {bt['posts']} Posts der letzten 180 Tage · Aussagekraft: {bt['confidence']}. Zahl = durchschnittliche Leistung der Posts in diesem Zeitfenster.</div>
{ana}
</body></html>"""
