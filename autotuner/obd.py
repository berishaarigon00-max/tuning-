"""OBD-II-Protokoll über einen ELM327-kompatiblen Adapter (SAE J1979 / ISO 15031).

Funktioniert herstellerübergreifend: Benziner ab 2001, Diesel ab 2004 (EU),
USA ab 1996.
"""

from __future__ import annotations

import re
from dataclasses import dataclass
from typing import Callable

from .dtc import describe_dtc


class ObdError(Exception):
    pass


@dataclass(frozen=True)
class Pid:
    code: int
    key: str
    name: str
    unit: str
    nbytes: int
    decode: Callable[[list[int]], float]


def _ab(d: list[int]) -> int:
    return d[0] * 256 + d[1]


PIDS: dict[int, Pid] = {
    p.code: p
    for p in [
        Pid(0x04, "load", "Motorlast", "%", 1, lambda d: d[0] * 100 / 255),
        Pid(0x05, "coolant", "Kühlwasser", "°C", 1, lambda d: d[0] - 40),
        Pid(0x06, "stft", "Kurzzeit-Gemischkorrektur", "%", 1, lambda d: (d[0] - 128) * 100 / 128),
        Pid(0x07, "ltft", "Langzeit-Gemischkorrektur", "%", 1, lambda d: (d[0] - 128) * 100 / 128),
        Pid(0x0B, "map", "Saugrohrdruck (absolut)", "kPa", 1, lambda d: float(d[0])),
        Pid(0x0C, "rpm", "Drehzahl", "U/min", 2, lambda d: _ab(d) / 4),
        Pid(0x0D, "speed", "Geschwindigkeit", "km/h", 1, lambda d: float(d[0])),
        Pid(0x0E, "timing", "Zündzeitpunkt", "° v. OT", 1, lambda d: d[0] / 2 - 64),
        Pid(0x0F, "iat", "Ansauglufttemperatur", "°C", 1, lambda d: d[0] - 40),
        Pid(0x10, "maf", "Luftmasse", "g/s", 2, lambda d: _ab(d) / 100),
        Pid(0x11, "throttle", "Drosselklappe", "%", 1, lambda d: d[0] * 100 / 255),
        Pid(0x2F, "fuel", "Tankinhalt", "%", 1, lambda d: d[0] * 100 / 255),
        Pid(0x33, "baro", "Luftdruck", "kPa", 1, lambda d: float(d[0])),
        Pid(0x42, "voltage", "Bordspannung", "V", 2, lambda d: _ab(d) / 1000),
        Pid(0x44, "lambda", "Lambda (Soll)", "λ", 2, lambda d: _ab(d) * 2 / 65536),
        Pid(0x5C, "oil", "Öltemperatur", "°C", 1, lambda d: d[0] - 40),
    ]
}
PID_BY_KEY = {p.key: p for p in PIDS.values()}

# Standard-Werte für Live-Anzeige und Messfahrt (schnelle Abfolge = wichtig zuerst)
DEFAULT_LIVE = ["rpm", "speed", "throttle", "load", "map", "timing", "iat", "coolant", "maf", "stft", "ltft"]

_LINE_PREFIX = re.compile(r"^[0-9A-F]:")


def _clean_lines(raw: str) -> list[str]:
    lines = []
    for line in raw.replace("\n", "\r").split("\r"):
        line = line.strip().replace(" ", "").upper()
        if not line or line.startswith("SEARCHING"):
            continue
        lines.append(line)
    return lines


_HEX_LINE = re.compile(r"^([0-9A-F]:)?[0-9A-F]+$")


def _hex_lines(raw: str, cmd: str) -> list[str]:
    """Nur die Datenzeilen; wirft ObdError, wenn das Fahrzeug nicht antwortet."""
    lines = _clean_lines(raw)
    data = [l for l in lines if _HEX_LINE.match(l)]
    if not data:
        raise ObdError(f"Fahrzeug antwortet nicht auf {cmd}: {' '.join(lines) or 'keine Antwort'}")
    return data


def _payload(lines: list[str]) -> str:
    """Fasst (ggf. mehrteilige ISO-TP-) Antwortzeilen zu einem Hex-String zusammen."""
    framed = [l[2:] for l in lines if _LINE_PREFIX.match(l)]
    return "".join(framed) if framed else "".join(lines)


class OBD:
    def __init__(self, transport):
        self.t = transport
        self.protocol = "?"
        self.is_can = True
        self.elm_version = "?"
        self._supported: set[int] | None = None
        self._last_lines: list[str] = []

    # ---------- Verbindungsaufbau ----------
    def connect(self) -> None:
        reset = [l.strip() for l in self.t.send("ATZ").replace("\r", "\n").splitlines() if l.strip()]
        self.elm_version = reset[-1] if reset else "?"
        for cmd in ("ATE0", "ATL0", "ATS0", "ATH0", "ATAT1", "ATSP0"):
            self.t.send(cmd)
        # erste Abfrage startet die automatische Protokollsuche
        self.query(0x01, 0x00)
        dpn = self.t.send("ATDPN").strip().upper().lstrip("A")
        self.is_can = dpn[:1] in ("6", "7", "8", "9", "A", "B", "C")
        self.protocol = self.t.send("ATDP").strip()

    def close(self) -> None:
        self.t.close()

    # ---------- Rohzugriff ----------
    def query(self, mode: int, pid: int | None = None) -> list[int]:
        cmd = f"{mode:02X}" + (f"{pid:02X}" if pid is not None else "")
        lines = _hex_lines(self.t.send(cmd), cmd)
        self._last_lines = lines
        data = _payload(lines)
        header = f"{mode + 0x40:02X}" + (f"{pid:02X}" if pid is not None else "")
        idx = data.find(header)
        if idx < 0:
            raise ObdError(f"Unerwartete Antwort auf {cmd}: {data}")
        body = data[idx + len(header):]
        return [int(body[i:i + 2], 16) for i in range(0, len(body) - 1, 2)]

    # ---------- Mode 01: Live-Daten ----------
    def supported_pids(self) -> set[int]:
        if self._supported is None:
            sup: set[int] = set()
            base = 0x00
            while base <= 0xA0:
                try:
                    d = self.query(0x01, base)
                except ObdError:
                    break
                bits = int.from_bytes(bytes(d[:4]), "big")
                for i in range(32):
                    if bits & (1 << (31 - i)):
                        sup.add(base + i + 1)
                if not bits & 1:
                    break
                base += 0x20
            self._supported = sup
        return self._supported

    def read(self, key: str) -> float | None:
        pid = PID_BY_KEY[key]
        if pid.code not in self.supported_pids():
            return None
        try:
            d = self.query(0x01, pid.code)
        except ObdError:
            return None
        if len(d) < pid.nbytes:
            return None
        return round(pid.decode(d[: pid.nbytes]), 2)

    def read_many(self, keys: list[str]) -> dict[str, float | None]:
        return {k: self.read(k) for k in keys}

    # ---------- Mode 09: Fahrzeug-Infos ----------
    def _mode09_bytes(self, pid: int) -> list[int]:
        d = self.query(0x09, pid)
        if self.is_can:
            return d[1:]  # erstes Byte = Anzahl Datensätze
        # Alt-Protokolle (K-Line/J1850): jede Zeile "49 pid seq b1 b2 b3 b4"
        out: list[int] = []
        for line in self._last_lines:
            if line.startswith(f"49{pid:02X}"):
                body = line[6:]
                out += [int(body[i:i + 2], 16) for i in range(0, len(body) - 1, 2)]
        return out

    def _mode09_text(self, pid: int) -> str:
        d = self._mode09_bytes(pid)
        return bytes(b for b in d if 0x20 <= b < 0x7F).decode("ascii").strip()

    def read_vin(self) -> str | None:
        try:
            vin = self._mode09_text(0x02)
        except ObdError:
            return None
        vin = vin[-17:] if len(vin) >= 17 else vin
        return vin or None

    def read_calibration_ids(self) -> list[str]:
        """Software-Kennungen (CALID) der Steuergeräte – wichtig für die Tool-Auswahl."""
        try:
            d = self._mode09_bytes(0x04)
        except ObdError:
            return []
        ids = []
        for i in range(0, len(d), 16):
            s = bytes(b for b in d[i:i + 16] if 0x20 <= b < 0x7F).decode("ascii").strip()
            if s:
                ids.append(s)
        return ids

    def read_cvns(self) -> list[str]:
        """Prüfsummen der Steuergeräte-Software (CVN). Ändern sich nach einem Flash."""
        try:
            d = self._mode09_bytes(0x06)
        except ObdError:
            return []
        return ["".join(f"{b:02X}" for b in d[i:i + 4]) for i in range(0, len(d) - 3, 4)]

    # ---------- Mode 03/07/04: Fehlerspeicher ----------
    def _dtcs(self, mode: int) -> list[str]:
        try:
            d = self.query(mode)
        except ObdError:
            return []
        if self.is_can and d:
            d = d[1:]
        codes = []
        for i in range(0, len(d) - 1, 2):
            a, b = d[i], d[i + 1]
            if a == 0 and b == 0:
                continue
            codes.append("PCBU"[a >> 6] + str((a >> 4) & 3) + f"{a & 0xF:X}{b:02X}")
        return codes

    def read_dtcs(self) -> list[tuple[str, str]]:
        return [(c, describe_dtc(c)) for c in self._dtcs(0x03)]

    def read_pending_dtcs(self) -> list[tuple[str, str]]:
        return [(c, describe_dtc(c)) for c in self._dtcs(0x07)]

    def clear_dtcs(self) -> bool:
        try:
            lines = _hex_lines(self.t.send("04"), "04")
        except ObdError:
            return False
        return any(l.startswith("44") for l in lines)
