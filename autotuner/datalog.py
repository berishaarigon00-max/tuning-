"""Aufzeichnen von Live-Daten in CSV-Dateien und Einlesen für die Auswertung."""

from __future__ import annotations

import csv
import time
from pathlib import Path

from .obd import OBD

# Für die Messfahrt nur das Nötigste abfragen -> höhere Abtastrate
DYNO_KEYS = ["rpm", "speed", "throttle"]


def record(obd: OBD, path: str | Path, keys: list[str], duration_s: float,
           clock=time.monotonic, on_row=None) -> int:
    """Zeichnet bis duration_s auf. Gibt die Anzahl Zeilen zurück."""
    keys = [k for k in keys if obd.read(k) is not None or k == "rpm"]
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    n = 0
    start = clock()
    with path.open("w", newline="") as f:
        w = csv.writer(f)
        w.writerow(["t"] + keys)
        while True:
            row = obd.read_many(keys)
            t = clock() - start
            w.writerow([f"{t:.3f}"] + ["" if row[k] is None else row[k] for k in keys])
            n += 1
            if on_row:
                on_row(t, row)
            if t >= duration_s:
                break
    return n


def load(path: str | Path) -> list[dict]:
    rows = []
    with Path(path).open(newline="") as f:
        for r in csv.DictReader(f):
            rows.append({k: (float(v) if v not in ("", None) else None) for k, v in r.items()})
    return rows
