"""Kommandozeile:  python -m autotuner <befehl> [optionen]"""

from __future__ import annotations

import argparse
import sys
import time
from pathlib import Path

from . import advisor, datalog, dyno
from .obd import DEFAULT_LIVE, OBD, PID_BY_KEY
from .transport import TransportError, list_serial_ports, open_transport

PORT_HELP = ("Adapter: COM3 / /dev/ttyUSB0 (USB/Bluetooth), tcp:192.168.0.10:35000 (WLAN) "
             "oder 'sim' für den Simulator")


def _connect(port: str) -> OBD:
    print(f"Verbinde mit {port} …")
    obd = OBD(open_transport(port))
    obd.connect()
    print(f"Verbunden: {obd.elm_version} · Protokoll: {obd.protocol}")
    return obd


def cmd_ports(_a) -> None:
    ports = list_serial_ports()
    if not ports:
        print("Keine COM-Ports gefunden. Adapter eingesteckt bzw. per Bluetooth gekoppelt?")
    for dev, desc in ports:
        print(f"  {dev:<20} {desc}")
    print("WLAN-Adapter: --port tcp:192.168.0.10:35000 (vorher mit dem WLAN des Adapters verbinden)")


def cmd_info(a) -> None:
    obd = _connect(a.port)
    vin = obd.read_vin()
    car = advisor.decode_vin(vin)
    print(f"\nFahrgestellnummer: {vin or 'nicht auslesbar'}")
    print(f"Marke:             {car['brand'] or 'unbekannt'}")
    print(f"Baujahr (VIN):     {car['year'] or 'unbekannt'}")
    cal = obd.read_calibration_ids()
    print(f"Software-Kennung:  {', '.join(cal) or 'nicht auslesbar'}")
    cvn = obd.read_cvns()
    print(f"Prüfsumme (CVN):   {', '.join(cvn) or 'nicht auslesbar'}")
    sup = sorted(PID_BY_KEY[k].name for k in PID_BY_KEY if PID_BY_KEY[k].code in obd.supported_pids())
    print(f"Verfügbare Werte:  {', '.join(sup)}")
    _print_tools(car["brand"])
    obd.close()


def _print_tools(brand):
    tools = advisor.recommend_tools(brand)
    print("\nWerkzeuge für die Leistungssteigerung (Steuergerät programmieren):")
    if advisor.group_of(brand) == "tesla":
        print("  Elektroautos von Tesla lassen sich nicht per OBD tunen – nur Hersteller-Upgrades.")
    for name, covers, how in tools:
        print(f"  • {name}\n      passt für: {covers}\n      {how}")
    print("  → Kompatibilität immer anhand der Software-Kennung beim Anbieter prüfen.")
    print("\n" + advisor.LEGAL_NOTE)


def cmd_live(a) -> None:
    obd = _connect(a.port)
    keys = [k for k in (a.keys.split(",") if a.keys else DEFAULT_LIVE)]
    sup = obd.supported_pids()
    keys = [k for k in keys if k in PID_BY_KEY and PID_BY_KEY[k].code in sup]
    print("Strg+C zum Beenden\n")
    try:
        while True:
            vals = obd.read_many(keys)
            boost = ""
            if vals.get("map") is not None:
                baro = obd.read("baro") or 101
                boost = f" | Ladedruck {(vals['map'] - baro) / 100:+.2f} bar"
            line = " | ".join(f"{PID_BY_KEY[k].name} {v:.0f}{PID_BY_KEY[k].unit}" if v is not None else ""
                              for k, v in vals.items())
            print("\r" + line + boost + "   ", end="", flush=True)
            time.sleep(a.interval)
    except KeyboardInterrupt:
        print()
    obd.close()


def cmd_dtc(a) -> None:
    obd = _connect(a.port)
    if a.clear:
        if input("Fehlerspeicher wirklich löschen? Motor aus, Zündung an. (ja/nein) ").strip().lower() == "ja":
            print("Gelöscht." if obd.clear_dtcs() else "Löschen fehlgeschlagen.")
    stored, pending = obd.read_dtcs(), obd.read_pending_dtcs()
    print("\nGespeicherte Fehler:" if stored else "\nKeine gespeicherten Fehler.")
    for c, d in stored:
        print(f"  {c}  {d}")
    if pending:
        print("Sporadische Fehler:")
        for c, d in pending:
            print(f"  {c}  {d}")
    obd.close()


def cmd_check(a) -> None:
    obd = _connect(a.port)
    vals = obd.read_many(["coolant", "stft", "ltft", "voltage", "iat"])
    rep = advisor.health_check(vals, obd.read_dtcs(), obd.read_pending_dtcs())
    print("\nTuning-Check:")
    for status, name, detail in rep.checks:
        print(f"  [{status:^7}] {name}: {detail}")
    print("\n✔ Fahrzeug bereit für Leistungssteigerung." if rep.ok else "\n✘ Erst Probleme beheben, dann tunen!")
    obd.close()


def cmd_log(a) -> None:
    obd = _connect(a.port)
    keys = datalog.DYNO_KEYS if a.dyno else (a.keys.split(",") if a.keys else DEFAULT_LIVE)
    out = a.out or f"logs/log_{time.strftime('%Y%m%d_%H%M%S')}.csv"
    if a.dyno:
        print("Messfahrt: 3. Gang, ~2000 U/min, dann Vollgas bis kurz vor den Begrenzer. "
              "NUR auf abgesperrter Strecke/Prüfgelände!")
    print(f"Zeichne {a.seconds:.0f} s auf → {out}")
    clock = obd.t.sim_time if hasattr(obd.t, "sim_time") else time.monotonic
    if a.dyno and hasattr(obd.t, "restart_cycle"):
        obd.t.restart_cycle()
    shown = [0.0]

    def progress(t, r):
        if t - shown[0] >= 0.5:
            shown[0] = t
            print(f"\r  {t:5.1f} s  {r.get('rpm') or 0:5.0f} U/min", end="", flush=True)

    n = datalog.record(obd, out, keys, a.seconds, clock=clock, on_row=progress)
    print(f"\n{n} Messpunkte gespeichert.")
    obd.close()
    if a.dyno:
        _print_dyno(out, a)


def _car_params(a) -> dyno.CarParams:
    return dyno.CarParams(mass_kg=a.mass, cd_a=a.cda, drivetrain_eff=a.eff)


def _print_dyno(path, a) -> dyno.DynoResult:
    res = dyno.analyze(datalog.load(path), _car_params(a))
    print(f"\nErgebnis ({Path(path).name}): {res.summary()}")
    for c in res.curve:
        bar = "█" * int(c["hp"] / 8)
        print(f"  {c['rpm']:5.0f} U/min  {c['hp']:6.1f} PS  {c['nm']:6.1f} Nm  {bar}")
    return res


def cmd_dyno(a) -> None:
    res = _print_dyno(a.file, a)
    if a.compare:
        before = dyno.analyze(datalog.load(a.compare), _car_params(a))
        print("\nVergleich (vorher → nachher):\n" + dyno.compare(before, res))


def cmd_plan(a) -> None:
    est = advisor.stage1_estimate(a.hp, a.nm, a.engine)
    print(f"Serie: {a.hp:.0f} PS / {a.nm:.0f} Nm ({a.engine})")
    if a.engine == "elektro":
        print("Elektromotoren: keine Software-Optimierung per OBD möglich.")
        return
    print(f"Realistisch mit Software-Optimierung (Stage 1): {est['hp'][0]}–{est['hp'][1]} PS, "
          f"{est['nm'][0]}–{est['nm'][1]} Nm")
    if a.engine == "sauger":
        print("Hinweis: Bei Saugmotoren bringt Software allein wenig. Mehr bringen Nockenwellen, "
              "Ansaugung/Abgas mit Abstimmung oder ein Kompressor-Kit.")
    print("Ablauf: 1) check  2) Messfahrt vorher (log --dyno)  3) Flash mit passendem Werkzeug "
          "(info)  4) check + Messfahrt nachher  5) dyno --compare  6) TÜV-Eintragung")


def cmd_gui(a) -> None:
    from .web import serve

    serve(a.port, host=a.host, http_port=a.http_port, open_browser=not a.no_browser)


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="autotuner", description="OBD-II Tuning-Werkzeug – Diagnose, Messen, Tuning-Assistent")
    sub = p.add_subparsers(dest="cmd", required=True)

    def with_port(sp):
        sp.add_argument("--port", "-p", required=True, help=PORT_HELP)
        return sp

    sub.add_parser("ports", help="verfügbare Adapter-Ports auflisten").set_defaults(fn=cmd_ports)
    with_port(sub.add_parser("info", help="Fahrzeug & Steuergerät erkennen, passende Tuning-Tools")).set_defaults(fn=cmd_info)

    sp = with_port(sub.add_parser("live", help="Live-Daten anzeigen"))
    sp.add_argument("--keys", help=f"Komma-Liste, z. B. rpm,map,iat. Verfügbar: {','.join(PID_BY_KEY)}")
    sp.add_argument("--interval", type=float, default=0.2)
    sp.set_defaults(fn=cmd_live)

    sp = with_port(sub.add_parser("dtc", help="Fehlerspeicher lesen/löschen"))
    sp.add_argument("--clear", action="store_true")
    sp.set_defaults(fn=cmd_dtc)

    with_port(sub.add_parser("check", help="Prüfen, ob der Motor tuning-tauglich ist")).set_defaults(fn=cmd_check)

    def with_car(sp):
        sp.add_argument("--mass", type=float, default=1450, help="Fahrzeugmasse inkl. Fahrer [kg]")
        sp.add_argument("--cda", type=float, default=0.68, help="cw × Stirnfläche [m²]")
        sp.add_argument("--eff", type=float, default=0.85, help="Wirkungsgrad Antrieb (Allrad ~0.80)")
        return sp

    sp = with_car(with_port(sub.add_parser("log", help="Daten aufzeichnen (CSV)")))
    sp.add_argument("--out", "-o")
    sp.add_argument("--seconds", "-s", type=float, default=30)
    sp.add_argument("--keys")
    sp.add_argument("--dyno", action="store_true", help="Messfahrt für Leistungsmessung")
    sp.set_defaults(fn=cmd_log)

    sp = with_car(sub.add_parser("dyno", help="Leistung aus Messfahrt berechnen"))
    sp.add_argument("file")
    sp.add_argument("--compare", help="ältere Messung (vorher) zum Vergleich")
    sp.set_defaults(fn=cmd_dyno)

    sp = sub.add_parser("plan", help="realistisches Tuning-Potenzial abschätzen")
    sp.add_argument("--hp", type=float, required=True)
    sp.add_argument("--nm", type=float, required=True)
    sp.add_argument("--engine", choices=list(advisor.STAGE1), default="turbo_benzin")
    sp.set_defaults(fn=cmd_plan)

    sp = with_port(sub.add_parser("gui", help="Dashboard im Browser starten"))
    sp.add_argument("--host", default="127.0.0.1")
    sp.add_argument("--http-port", type=int, default=8765)
    sp.add_argument("--no-browser", action="store_true")
    sp.set_defaults(fn=cmd_gui)
    return p


def main(argv=None) -> int:
    a = build_parser().parse_args(argv)
    try:
        a.fn(a)
    except TransportError as e:
        print(f"Verbindungsfehler: {e}", file=sys.stderr)
        return 2
    except ValueError as e:
        print(f"Fehler: {e}", file=sys.stderr)
        return 1
    return 0
