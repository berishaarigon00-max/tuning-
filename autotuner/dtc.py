"""Klartext für Fehlercodes (DTC). Enthält die für Tuning wichtigsten generischen P-Codes."""

KNOWN = {
    "P0010": "Nockenwellenversteller Stromkreis (Bank 1)",
    "P0011": "Nockenwellenversteller – Steuerzeit zu früh (Bank 1)",
    "P0016": "Kurbelwelle/Nockenwelle – Lage unplausibel",
    "P0087": "Kraftstoffdruck zu niedrig (Rail)",
    "P0088": "Kraftstoffdruck zu hoch (Rail)",
    "P0100": "Luftmassenmesser – Stromkreis",
    "P0101": "Luftmassenmesser – Bereich/Leistung",
    "P0102": "Luftmassenmesser – Signal zu niedrig",
    "P0106": "Saugrohrdrucksensor – Bereich/Leistung",
    "P0113": "Ansauglufttemperatur – Signal zu hoch",
    "P0128": "Kühlmitteltemperatur unter Regelwert (Thermostat?)",
    "P0171": "Gemisch zu mager (Bank 1)",
    "P0172": "Gemisch zu fett (Bank 1)",
    "P0174": "Gemisch zu mager (Bank 2)",
    "P0175": "Gemisch zu fett (Bank 2)",
    "P0191": "Kraftstoffdrucksensor – Bereich/Leistung",
    "P0234": "Ladedruck zu hoch (Overboost)",
    "P0236": "Ladedrucksensor – Bereich/Leistung",
    "P0238": "Ladedrucksensor – Signal zu hoch",
    "P0299": "Ladedruck zu niedrig (Underboost)",
    "P0300": "Zündaussetzer – mehrere Zylinder",
    "P0301": "Zündaussetzer Zylinder 1",
    "P0302": "Zündaussetzer Zylinder 2",
    "P0303": "Zündaussetzer Zylinder 3",
    "P0304": "Zündaussetzer Zylinder 4",
    "P0305": "Zündaussetzer Zylinder 5",
    "P0306": "Zündaussetzer Zylinder 6",
    "P0325": "Klopfsensor 1 – Stromkreis",
    "P0327": "Klopfsensor 1 – Signal zu niedrig",
    "P0335": "Kurbelwellensensor – Stromkreis",
    "P0340": "Nockenwellensensor – Stromkreis",
    "P0401": "Abgasrückführung – Durchfluss zu gering",
    "P0420": "Katalysator – Wirkungsgrad unter Schwellwert (Bank 1)",
    "P0430": "Katalysator – Wirkungsgrad unter Schwellwert (Bank 2)",
    "P0441": "Tankentlüftung – Durchfluss fehlerhaft",
    "P0455": "Tankentlüftung – großes Leck",
    "P0500": "Geschwindigkeitssensor",
    "P0562": "Bordspannung zu niedrig",
    "P0606": "Steuergerät – interner Prozessorfehler",
    "P0700": "Getriebesteuerung meldet Fehler",
    "P1297": "Ladeluftschlauch undicht (herstellerspezifisch, oft VAG)",
    "P2002": "Partikelfilter – Wirkungsgrad unter Schwellwert",
    "P2004": "Saugrohrklappen – hängen offen",
    "P2015": "Saugrohrklappen-Positionssensor",
    "P2096": "Nachkat-Gemisch zu mager",
    "P2097": "Nachkat-Gemisch zu fett",
    "P2187": "Leerlauf zu mager (Bank 1)",
    "P2188": "Leerlauf zu fett (Bank 1)",
    "P2563": "Turbolader-Ladedruckregelung – Positionssensor",
    "P3081": "Motortemperatur zu niedrig (herstellerspezifisch)",
}

SYSTEMS = {"P": "Antrieb", "C": "Fahrwerk", "B": "Karosserie", "U": "Netzwerk/Kommunikation"}

# Codes, bei denen KEIN Tuning durchgeführt werden darf, bis der Fehler behoben ist
TUNING_BLOCKERS = (
    "P0087", "P0171", "P0174", "P0234", "P0299", "P0300", "P0301", "P0302", "P0303",
    "P0304", "P0305", "P0306", "P0325", "P0327", "P0335", "P0340", "P0606", "P0016",
)


def describe_dtc(code: str) -> str:
    if code in KNOWN:
        return KNOWN[code]
    system = SYSTEMS.get(code[:1], "Unbekannt")
    kind = "herstellerspezifisch" if code[1:2] in ("1", "3") else "generisch"
    return f"{system}-Fehler ({kind}) – Bedeutung im Werkstatthandbuch nachschlagen"
