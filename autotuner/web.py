"""Lokales Dashboard im Browser (nur Python-Standardbibliothek).

Start:  python -m autotuner gui --port COM3     (oder --port sim)
"""

from __future__ import annotations

import json
import threading
import time
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from . import advisor, datalog, dyno
from .obd import DEFAULT_LIVE, OBD, PID_BY_KEY, ObdError
from .transport import TransportError, open_transport

STATIC = Path(__file__).with_name("static")


class Session:
    """Hält die Verbindung und fragt im Hintergrund laufend Live-Daten ab."""

    def __init__(self, target: str, log_dir: Path = Path("logs")):
        self.target = target
        self.log_dir = log_dir
        self.lock = threading.Lock()
        self.obd: OBD | None = None
        self.error: str | None = None
        self.live: dict = {}
        self.info: dict = {}
        self.dyno_state = {"running": False, "progress": 0.0, "message": "", "results": []}
        self._paused = threading.Event()
        self._stop = threading.Event()

    # ---------- Verbindung ----------
    def connect(self) -> None:
        try:
            obd = OBD(open_transport(self.target))
            obd.connect()
            vin = obd.read_vin()
            car = advisor.decode_vin(vin)
            self.info = {
                "adapter": obd.elm_version, "protocol": obd.protocol, "vin": vin,
                "brand": car["brand"], "year": car["year"],
                "calids": obd.read_calibration_ids(), "cvns": obd.read_cvns(),
                "supported": [k for k, p in PID_BY_KEY.items() if p.code in obd.supported_pids()],
                "tools": [{"name": n, "covers": c, "how": h} for n, c, h in advisor.recommend_tools(car["brand"])],
                "legal": advisor.LEGAL_NOTE,
            }
            self.obd, self.error = obd, None
        except (TransportError, ObdError, OSError) as e:
            self.obd, self.error = None, str(e)

    def start(self) -> None:
        self.connect()
        threading.Thread(target=self._poll, daemon=True).start()

    def _poll(self) -> None:
        keys = DEFAULT_LIVE + ["baro", "voltage", "oil"]
        while not self._stop.is_set():
            if self.obd is None:
                time.sleep(3)
                self.connect()
                continue
            if self._paused.is_set():
                time.sleep(0.1)
                continue
            try:
                with self.lock:
                    vals = self.obd.read_many([k for k in keys if k in self.info.get("supported", [])])
                if vals.get("map") is not None:
                    vals["boost_bar"] = round((vals["map"] - (vals.get("baro") or 101)) / 100, 2)
                vals["ts"] = time.time()
                self.live = vals
            except (TransportError, ObdError, OSError) as e:
                self.error, self.obd = f"Verbindung verloren: {e}", None
            time.sleep(0.05)

    # ---------- Aktionen ----------
    def dtcs(self) -> dict:
        with self.lock:
            return {"stored": self.obd.read_dtcs(), "pending": self.obd.read_pending_dtcs()}

    def clear_dtcs(self) -> dict:
        with self.lock:
            ok = self.obd.clear_dtcs()
        return {"ok": ok}

    def check(self) -> dict:
        with self.lock:
            vals = self.obd.read_many(["coolant", "stft", "ltft", "voltage", "iat"])
            rep = advisor.health_check(vals, self.obd.read_dtcs(), self.obd.read_pending_dtcs())
        return {"ok": rep.ok, "checks": rep.checks}

    def start_dyno(self, seconds: float, car: dyno.CarParams, label: str) -> dict:
        if self.dyno_state["running"]:
            return {"ok": False, "error": "Messung läuft bereits"}
        self.dyno_state.update(running=True, progress=0.0, message="Aufzeichnung läuft …")
        threading.Thread(target=self._run_dyno, args=(seconds, car, label), daemon=True).start()
        return {"ok": True}

    def _run_dyno(self, seconds: float, car: dyno.CarParams, label: str) -> None:
        self._paused.set()
        path = self.log_dir / f"dyno_{time.strftime('%Y%m%d_%H%M%S')}.csv"
        clock = self.obd.t.sim_time if hasattr(self.obd.t, "sim_time") else time.monotonic
        if hasattr(self.obd.t, "restart_cycle"):
            self.obd.t.restart_cycle()

        def progress(t, row):
            self.dyno_state["progress"] = min(1.0, t / seconds)
            self.live = {**self.live, **{k: v for k, v in row.items() if v is not None}, "ts": time.time()}

        try:
            with self.lock:
                datalog.record(self.obd, path, datalog.DYNO_KEYS, seconds, clock=clock, on_row=progress)
            res = dyno.analyze(datalog.load(path), car)
            self.dyno_state["results"].append({
                "label": label or f"Messung {len(self.dyno_state['results']) + 1}",
                "file": str(path), "peak_hp": res.peak_hp, "peak_hp_rpm": res.peak_hp_rpm,
                "peak_nm": res.peak_nm, "peak_nm_rpm": res.peak_nm_rpm, "wheel_hp": res.wheel_hp,
                "curve": res.curve, "summary": res.summary(),
            })
            self.dyno_state["message"] = res.summary()
        except Exception as e:  # Auswertung/Verbindung
            self.dyno_state["message"] = f"Fehler: {e}"
        finally:
            self.dyno_state["running"] = False
            self._paused.clear()

    def stop(self) -> None:
        self._stop.set()


def make_handler(session: Session):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):  # ruhig bleiben
            pass

        def _json(self, obj, code=200):
            body = json.dumps(obj, ensure_ascii=False).encode()
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def _body(self) -> dict:
            n = int(self.headers.get("Content-Length") or 0)
            return json.loads(self.rfile.read(n) or b"{}") if n else {}

        def _need_conn(self) -> bool:
            if session.obd is None:
                self._json({"error": session.error or "nicht verbunden"}, 503)
                return False
            return True

        def do_GET(self):
            if self.path in ("/", "/index.html"):
                body = (STATIC / "index.html").read_bytes()
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
            elif self.path == "/api/status":
                self._json({"connected": session.obd is not None, "error": session.error,
                            "target": session.target, "info": session.info,
                            "pids": {k: {"name": p.name, "unit": p.unit} for k, p in PID_BY_KEY.items()}})
            elif self.path == "/api/live":
                self._json(session.live)
            elif self.path == "/api/dyno":
                self._json(session.dyno_state)
            elif self.path == "/api/dtc":
                if self._need_conn():
                    self._json(session.dtcs())
            elif self.path == "/api/check":
                if self._need_conn():
                    self._json(session.check())
            else:
                self._json({"error": "nicht gefunden"}, 404)

        def do_POST(self):
            # Schutz gegen Fremd-Webseiten, die per Browser auf localhost zugreifen wollen
            if self.headers.get("Content-Type", "").split(";")[0] != "application/json":
                return self._json({"error": "Content-Type muss application/json sein"}, 415)
            b = self._body()
            if self.path == "/api/plan":
                try:
                    return self._json(advisor.stage1_estimate(float(b["hp"]), float(b["nm"]), b["engine"]))
                except (KeyError, ValueError) as e:
                    return self._json({"error": f"Ungültige Eingabe: {e}"}, 400)
            if not self._need_conn():
                return
            if self.path == "/api/dtc/clear":
                self._json(session.clear_dtcs())
            elif self.path == "/api/dyno/start":
                car = dyno.CarParams(mass_kg=float(b.get("mass", 1450)), cd_a=float(b.get("cda", 0.68)),
                                     drivetrain_eff=float(b.get("eff", 0.85)))
                self._json(session.start_dyno(float(b.get("seconds", 20)), car, str(b.get("label", ""))[:40]))
            else:
                self._json({"error": "nicht gefunden"}, 404)

    return Handler


def serve(target: str, host: str = "127.0.0.1", http_port: int = 8765, open_browser: bool = True) -> None:
    session = Session(target)
    session.start()
    srv = ThreadingHTTPServer((host, http_port), make_handler(session))
    url = f"http://{host}:{http_port}/"
    status = "verbunden" if session.obd else f"NICHT verbunden ({session.error}) – versuche es weiter"
    print(f"Fahrzeug: {status}\nDashboard: {url}  (Strg+C beendet)")
    if open_browser:
        webbrowser.open(url)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        session.stop()
        srv.server_close()
