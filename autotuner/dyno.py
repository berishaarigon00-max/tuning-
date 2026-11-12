"""Leistungsmessung aus einer Messfahrt ("Straßen-Prüfstand").

Vorgehen: Im 3. Gang (oder 4.) bei ca. 2000 U/min Vollgas bis kurz vor den Begrenzer,
auf ebener, gesperrter Strecke bzw. Prüfgelände. Aus Drehzahlanstieg, Fahrzeugmasse und
Fahrwiderständen wird die Leistung berechnet:

    P_rad = (m_eff * a + F_luft + F_roll) * v
    P_motor ≈ P_rad / Wirkungsgrad Antriebsstrang

Ergebnis ist eine Schätzung (typisch ±5–10 %). Wichtig ist der Vergleich vorher/nachher
unter gleichen Bedingungen (gleiche Strecke, Gang, Temperatur, Beladung).
"""

from __future__ import annotations

import math
import statistics
from dataclasses import dataclass, field


@dataclass
class CarParams:
    mass_kg: float = 1450.0         # Leergewicht + Fahrer + Tank
    cd_a: float = 0.68               # cw-Wert * Stirnfläche [m²]
    crr: float = 0.013               # Rollwiderstand
    drivetrain_eff: float = 0.85     # Front/Heck ~0.85, Allrad ~0.80
    rot_mass_factor: float = 1.08    # Zuschlag für drehende Massen (Gang 3)
    air_density: float = 1.2


@dataclass
class DynoResult:
    peak_hp: float
    peak_hp_rpm: float
    peak_nm: float
    peak_nm_rpm: float
    wheel_hp: float
    curve: list[dict] = field(default_factory=list)  # [{rpm, hp, nm}]
    samples: int = 0
    duration_s: float = 0.0

    def summary(self) -> str:
        return (f"≈ {self.peak_hp:.0f} PS bei {self.peak_hp_rpm:.0f} U/min, "
                f"≈ {self.peak_nm:.0f} Nm bei {self.peak_nm_rpm:.0f} U/min "
                f"(am Rad ≈ {self.wheel_hp:.0f} PS)")


def find_pull(rows: list[dict]) -> list[dict]:
    """Längster Abschnitt mit stetig steigender Drehzahl unter Volllast."""
    best: list[dict] = []
    cur: list[dict] = []
    for r in rows:
        rpm = r.get("rpm")
        full = (r.get("throttle") is None or r["throttle"] >= 80) and (r.get("load") is None or r["load"] >= 70)
        if rpm is None or not full:
            if len(cur) > len(best):
                best = cur
            cur = []
            continue
        if cur and rpm < cur[-1]["rpm"] - 150:  # Schaltvorgang / Gas weg
            if len(cur) > len(best):
                best = cur
            cur = []
        cur.append(r)
    if len(cur) > len(best):
        best = cur
    if not best or best[-1]["rpm"] - best[0]["rpm"] < 1500:
        raise ValueError("Kein gültiger Volllast-Durchzug gefunden (mind. 1500 U/min Anstieg bei Vollgas nötig).")
    return best


def _smooth(xs: list[float], half: int) -> list[float]:
    out = []
    for i in range(len(xs)):
        lo, hi = max(0, i - half), min(len(xs), i + half + 1)
        out.append(sum(xs[lo:hi]) / (hi - lo))
    return out


def analyze(rows: list[dict], car: CarParams | None = None, bin_rpm: int = 250) -> DynoResult:
    car = car or CarParams()
    pull = find_pull(rows)
    ratios = [r["speed"] / r["rpm"] for r in pull if r.get("speed") and r["speed"] > 15 and r["rpm"] > 0]
    if len(ratios) < 3:
        raise ValueError("Zu wenige Geschwindigkeitswerte im Durchzug.")
    k = statistics.median(ratios)  # km/h pro U/min im gefahrenen Gang

    t = [r["t"] for r in pull]
    rpm = _smooth([r["rpm"] for r in pull], 2)
    v = [x * k / 3.6 for x in rpm]

    pts = []
    win = 0.4  # s, Fenster für die Ableitung
    for i in range(len(pull)):
        j0 = max(0, i - 1)
        while j0 > 0 and t[i] - t[j0] < win / 2:
            j0 -= 1
        j1 = min(len(pull) - 1, i + 1)
        while j1 < len(pull) - 1 and t[j1] - t[i] < win / 2:
            j1 += 1
        dt = t[j1] - t[j0]
        if dt <= 0:
            continue
        a = (v[j1] - v[j0]) / dt
        drag = 0.5 * car.air_density * car.cd_a * v[i] ** 2 + car.crr * car.mass_kg * 9.81
        p_wheel = (car.mass_kg * car.rot_mass_factor * a + drag) * v[i]
        if p_wheel <= 0:
            continue
        pts.append((rpm[i], p_wheel))

    if not pts:
        raise ValueError("Keine auswertbaren Messpunkte.")

    bins: dict[int, list[float]] = {}
    for r, p in pts:
        bins.setdefault(int(r // bin_rpm) * bin_rpm, []).append(p)
    curve = []
    for b in sorted(bins):
        p_engine = statistics.mean(bins[b]) / car.drivetrain_eff
        center = b + bin_rpm / 2
        hp = p_engine / 735.5
        nm = p_engine / (center * 2 * math.pi / 60)
        curve.append({"rpm": center, "hp": round(hp, 1), "nm": round(nm, 1)})
    # Randbins (halb gefüllt) verzerren – nur Bins mit genug Punkten verwenden
    curve = [c for c, b in zip(curve, sorted(bins)) if len(bins[b]) >= 2] or curve

    top_hp = max(curve, key=lambda c: c["hp"])
    top_nm = max(curve, key=lambda c: c["nm"])
    return DynoResult(
        peak_hp=top_hp["hp"], peak_hp_rpm=top_hp["rpm"],
        peak_nm=top_nm["nm"], peak_nm_rpm=top_nm["rpm"],
        wheel_hp=top_hp["hp"] * car.drivetrain_eff,
        curve=curve, samples=len(pull), duration_s=round(t[-1] - t[0], 2),
    )


def compare(before: DynoResult, after: DynoResult) -> str:
    dhp = after.peak_hp - before.peak_hp
    dnm = after.peak_nm - before.peak_nm
    return (f"Leistung: {before.peak_hp:.0f} → {after.peak_hp:.0f} PS ({dhp:+.0f} PS, {dhp / before.peak_hp * 100:+.1f} %)\n"
            f"Drehmoment: {before.peak_nm:.0f} → {after.peak_nm:.0f} Nm ({dnm:+.0f} Nm, {dnm / before.peak_nm * 100:+.1f} %)")
