"""Tuning-Berater: Fahrzeug erkennen, Zustand prüfen, passende Flash-Werkzeuge vorschlagen.

Das eigentliche Umprogrammieren des Motorsteuergeräts erfolgt bewusst über etablierte,
fahrzeugspezifisch getestete Werkzeuge. Jedes Steuergerät hat eigene Protokolle,
Sicherheitszugänge und Prüfsummen; ein ungetesteter Flash kann das Steuergerät
unbrauchbar machen oder den Motor beschädigen.
"""

from __future__ import annotations

import datetime as _dt
from dataclasses import dataclass, field

from .dtc import TUNING_BLOCKERS

WMI = {
    "WVW": "Volkswagen", "WV1": "Volkswagen Nutzfahrzeuge", "WV2": "Volkswagen Nutzfahrzeuge",
    "WAU": "Audi", "WUA": "Audi Sport", "TMB": "Skoda", "VSS": "Seat/Cupra", "WP0": "Porsche", "WP1": "Porsche",
    "WBA": "BMW", "WBS": "BMW M", "WBY": "BMW i", "WMW": "Mini",
    "WDB": "Mercedes-Benz", "WDD": "Mercedes-Benz", "W1K": "Mercedes-Benz", "W1N": "Mercedes-Benz", "WDC": "Mercedes-Benz",
    "W0L": "Opel", "W0V": "Opel", "WF0": "Ford", "1FA": "Ford", "1FT": "Ford", "1FM": "Ford", "2FM": "Ford", "3FA": "Ford",
    "VF1": "Renault", "VF3": "Peugeot", "VF7": "Citroën", "VR3": "Peugeot", "UU1": "Dacia",
    "ZFA": "Fiat", "ZAR": "Alfa Romeo", "ZFF": "Ferrari", "ZHW": "Lamborghini",
    "JTD": "Toyota", "JTE": "Toyota", "JTM": "Toyota", "JTN": "Toyota", "SB1": "Toyota", "JT2": "Toyota",
    "JHM": "Honda", "SHH": "Honda", "JN1": "Nissan", "SJN": "Nissan", "JMZ": "Mazda", "JM1": "Mazda",
    "JF1": "Subaru", "JF2": "Subaru", "JMB": "Mitsubishi", "JA3": "Mitsubishi", "JS2": "Suzuki", "TSM": "Suzuki",
    "KMH": "Hyundai", "TMA": "Hyundai", "KNA": "Kia", "KNE": "Kia", "U5Y": "Kia",
    "YV1": "Volvo", "YS3": "Saab", "SAL": "Land Rover", "SAJ": "Jaguar", "SCC": "Lotus",
    "1G1": "Chevrolet", "1GC": "Chevrolet", "1G6": "Cadillac", "2C3": "Chrysler/Dodge", "1C4": "Jeep",
    "5YJ": "Tesla", "7SA": "Tesla", "LRW": "Tesla",
}

GROUPS = {
    "vag": {"Volkswagen", "Volkswagen Nutzfahrzeuge", "Audi", "Audi Sport", "Skoda", "Seat/Cupra"},
    "bmw": {"BMW", "BMW M", "BMW i", "Mini"},
    "mercedes": {"Mercedes-Benz"},
    "ford": {"Ford"},
    "gm": {"Chevrolet", "Cadillac", "Opel"},
    "subaru": {"Subaru"},
    "mitsubishi": {"Mitsubishi"},
    "honda": {"Honda"},
    "nissan": {"Nissan"},
    "toyota": {"Toyota"},
    "porsche": {"Porsche"},
    "tesla": {"Tesla"},
}

TOOLS = {
    "vag": [
        ("VW_Flash (Open Source)", "Simos 8.5/10/12/18 (z. B. 1.8/2.0 TSI EA888), DQ250/DQ381-Getriebe",
         "github.com/bri3d/VW_Flash · Interface: Macchina A0 oder J2534-Adapter"),
        ("Autotuner / Alientech KESS3 / bFlash", "fast alle VAG-Steuergeräte inkl. MG1/MD1 (oft über Bench/Boot)",
         "kommerziell, meist über Tuning-Fachbetrieb"),
        ("VCDS / OBDeleven", "Codierung & Anpassung (keine Leistungssteigerung)", "Werkstatt-Diagnose"),
    ],
    "bmw": [
        ("bootmod3", "B58, S58, N55, S55, B48 u. a.", "Interface: BMW ENET-Kabel (F/G-Serie)"),
        ("MHD Flasher", "N54, N55, S55, B58, S58 u. a.", "Interface: ENET-Kabel oder WLAN-Adapter"),
        ("xHP", "ZF-8HP-Automatikgetriebe (Schaltpunkte, Drehmoment-Limits)", "Interface: ENET"),
    ],
    "mercedes": [
        ("Autotuner / KESS3 / Magicmotorsport Flex", "viele Bosch-/Continental-Steuergeräte; neuere oft nur Bench",
         "kommerziell, meist Tuning-Fachbetrieb"),
    ],
    "ford": [
        ("COBB Accessport", "Focus ST/RS, Fiesta ST, Mustang EcoBoost u. a.", "Handgerät, fertige Kennfelder"),
        ("HP Tuners", "v. a. US-Modelle (Mustang, F-150)", "Interface: MPVI"),
    ],
    "gm": [
        ("HP Tuners", "GM-Steuergeräte (E38, E92, …)", "Interface: MPVI"),
        ("EFILive", "GM Benzin/Diesel", "Interface: FlashScan/AutoCal"),
        ("Autotuner / KESS3", "Opel (Bosch/Delphi/Continental)", "kommerziell"),
    ],
    "subaru": [
        ("RomRaider + EcuFlash (Open Source)", "WRX/STI, Forester XT, BRZ (ältere Denso)",
         "romraider.com · Interface: Tactrix OpenPort 2.0"),
        ("COBB Accessport", "WRX/STI, BRZ", "Handgerät"),
        ("EcuTek", "BRZ/GR86, WRX", "über EcuTek-Händler"),
    ],
    "mitsubishi": [
        ("EcuFlash (Open Source)", "Lancer Evo, Colt Ralliart (Denso)", "Interface: Tactrix OpenPort 2.0"),
    ],
    "honda": [
        ("Hondata FlashPro", "Civic Type R/Si, Accord, Integra", "hondata.com"),
        ("KTuner", "Civic, Accord, Type R", "ktuner.com"),
    ],
    "nissan": [
        ("EcuTek", "GT-R, 370Z, Z (RZ34)", "über EcuTek-Händler"),
        ("COBB Accessport", "GT-R, 370Z", "Handgerät"),
        ("UpRev", "VQ/VR-Motoren", "Interface: Osiris-Kabel"),
    ],
    "toyota": [
        ("EcuTek", "GR86, GR Yaris/Corolla, Supra (über BMW-Tools: B58)", "über EcuTek-Händler"),
        ("bootmod3 / MHD", "GR Supra A90 (B58)", "ENET"),
    ],
    "porsche": [
        ("Cobb / Autotuner / KESS3", "Macan, 911, Cayenne (modellabhängig)", "meist Fachbetrieb"),
    ],
    "tesla": [],
}

GENERIC = [
    ("Autotuner / Alientech KESS3 / Magicmotorsport Flex / bFlash",
     "breiteste Abdeckung über alle Marken (OBD, Bench, Boot)", "kommerziell – in der Regel über einen Tuning-Fachbetrieb"),
]

# grobe, realistische Zugewinne für eine reine Software-Optimierung ("Stage 1")
STAGE1 = {
    "turbo_benzin": (0.15, 0.25, 0.20, 0.30),
    "turbo_diesel": (0.18, 0.30, 0.20, 0.35),
    "sauger": (0.03, 0.08, 0.03, 0.06),
    "elektro": (0.0, 0.0, 0.0, 0.0),
}


def decode_vin(vin: str | None) -> dict:
    if not vin or len(vin) != 17:
        return {"vin": vin, "brand": None, "year": None}
    vin = vin.upper()
    brand = WMI.get(vin[:3])
    year = None
    codes = "ABCDEFGHJKLMNPRSTVWXY123456789"
    c = vin[9]
    if c in codes:
        base = 1980 + codes.index(c)
        cur = _dt.date.today().year + 1
        while base + 30 <= cur:
            base += 30
        year = base
    return {"vin": vin, "brand": brand, "year": year}


def group_of(brand: str | None) -> str | None:
    for g, brands in GROUPS.items():
        if brand in brands:
            return g
    return None


def recommend_tools(brand: str | None) -> list[tuple[str, str, str]]:
    g = group_of(brand)
    if g == "tesla":
        return []
    return TOOLS.get(g, []) + GENERIC


def stage1_estimate(hp: float, nm: float, engine: str) -> dict:
    lo_hp, hi_hp, lo_nm, hi_nm = STAGE1[engine]
    return {
        "hp": (round(hp * (1 + lo_hp)), round(hp * (1 + hi_hp))),
        "nm": (round(nm * (1 + lo_nm)), round(nm * (1 + hi_nm))),
    }


@dataclass
class HealthReport:
    ok: bool
    checks: list[tuple[str, str, str]] = field(default_factory=list)  # (Status, Prüfung, Detail)

    def add(self, status: str, name: str, detail: str):
        self.checks.append((status, name, detail))
        if status == "FEHLER":
            self.ok = False


def health_check(values: dict, dtcs: list[tuple[str, str]], pending: list[tuple[str, str]]) -> HealthReport:
    """Prüft, ob der Motor gesund genug für eine Leistungssteigerung ist."""
    rep = HealthReport(ok=True)

    blockers = [c for c, _ in dtcs + pending if c in TUNING_BLOCKERS]
    if blockers:
        rep.add("FEHLER", "Fehlerspeicher", f"Kritische Fehler: {', '.join(blockers)} – erst reparieren!")
    elif dtcs or pending:
        rep.add("WARNUNG", "Fehlerspeicher", f"{len(dtcs) + len(pending)} Fehler gespeichert – vor dem Tuning prüfen")
    else:
        rep.add("OK", "Fehlerspeicher", "keine Fehler")

    cool = values.get("coolant")
    if cool is None:
        rep.add("INFO", "Kühlwasser", "nicht verfügbar")
    elif cool < 75:
        rep.add("WARNUNG", "Kühlwasser", f"{cool:.0f} °C – Motor erst warmfahren (≥ 80 °C)")
    elif cool > 108:
        rep.add("FEHLER", "Kühlwasser", f"{cool:.0f} °C – zu heiß, Kühlsystem prüfen")
    else:
        rep.add("OK", "Kühlwasser", f"{cool:.0f} °C")

    trims = [values.get("stft"), values.get("ltft")]
    if None not in trims:
        total = trims[0] + trims[1]
        if abs(total) > 15:
            rep.add("FEHLER", "Gemischkorrektur", f"{total:+.1f} % – Falschluft/Einspritzung prüfen")
        elif abs(total) > 8:
            rep.add("WARNUNG", "Gemischkorrektur", f"{total:+.1f} % – grenzwertig")
        else:
            rep.add("OK", "Gemischkorrektur", f"{total:+.1f} %")

    volt = values.get("voltage")
    if volt is not None:
        if volt < 12.4:
            rep.add("FEHLER", "Bordspannung", f"{volt:.1f} V – Batterie laden! Beim Flashen Ladegerät anschließen")
        else:
            rep.add("OK", "Bordspannung", f"{volt:.1f} V (beim Flashen trotzdem Ladegerät ≥ 10 A verwenden)")

    iat = values.get("iat")
    if iat is not None and iat > 55:
        rep.add("WARNUNG", "Ansaugluft", f"{iat:.0f} °C – Hitzestau, Ladeluftkühler prüfen")
    return rep


LEGAL_NOTE = (
    "Rechtliches (DE): Jede Leistungssteigerung muss vom TÜV/DEKRA eingetragen werden "
    "(Gutachten des Tuners), sonst erlischt die Betriebserlaubnis. Versicherung informieren. "
    "Abgasrelevante Systeme (Kat, Partikelfilter, AGR, AdBlue/SCR, Lambdasonden) dürfen "
    "nicht deaktiviert werden."
)
