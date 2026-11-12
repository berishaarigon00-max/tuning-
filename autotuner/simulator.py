"""Simulierter ELM327-Adapter mit physikalischem Fahrzeugmodell.

Damit lässt sich die komplette Software ohne Auto und ohne Adapter testen.
Das Modell fährt in einer Schleife: Leerlauf -> Volllast-Durchzug im 3. Gang -> Ausrollen.
"""

from __future__ import annotations

import math
import time


class SimulatedAdapter:
    name = "Simulator"

    def __init__(self, peak_hp: float = 245.0, mass_kg: float = 1450.0, realtime: bool = True,
                 dtcs: tuple[str, ...] = ("P0420",)):
        self.peak_hp = peak_hp
        self.mass = mass_kg
        self.realtime = realtime
        self.dtcs = list(dtcs)
        self.vin = "WVWZZZAUZJW123456"
        self.redline = 6500.0
        self.gear_kmh_per_rpm = 0.0185  # 3. Gang: ~120 km/h bei 6500 U/min
        self._t = 0.0
        self._last = time.monotonic()
        self.rpm = 850.0
        self.v = 0.0  # m/s
        self.phase = "idle"
        self.phase_t = 0.0

    # ---------- Fahrzeugmodell ----------
    def torque_nm(self, rpm: float) -> float:
        """Turbo-typische Kurve: Plateau, dann leistungsbegrenzter Abfall."""
        peak_kw = self.peak_hp * 0.7355
        peak_power_rpm = 5500.0
        cap = peak_kw * 1000 / (peak_power_rpm * 2 * math.pi / 60) * 1.45
        spool = min(1.0, max(0.35, (rpm - 1000) / 900))
        power_limited = peak_kw * 1000 / max(rpm, 1) / (2 * math.pi / 60)
        if rpm > peak_power_rpm:
            power_limited *= 1 - 0.25 * (rpm - peak_power_rpm) / (self.redline - peak_power_rpm)
        return min(cap * spool, power_limited)

    def advance(self, dt: float) -> None:
        self.phase_t += dt
        if self.phase == "idle":
            self.v = max(0.0, self.v - 2.0 * dt)
            self.rpm = 850.0
            self.throttle = 0.0
            if self.phase_t > 4:
                self.phase, self.phase_t = "pull", 0.0
                self.rpm = 2000.0
                self.v = self.rpm * self.gear_kmh_per_rpm / 3.6
        elif self.phase == "pull":
            self.throttle = 100.0
            omega = self.rpm * 2 * math.pi / 60
            p_wheel = self.torque_nm(self.rpm) * omega * 0.85
            drag = 0.5 * 1.2 * 0.68 * self.v ** 2 + 0.013 * self.mass * 9.81
            a = (p_wheel / max(self.v, 1.0) - drag) / (self.mass * 1.08)  # 1.08 = rotierende Massen
            self.v += a * dt
            self.rpm = self.v * 3.6 / self.gear_kmh_per_rpm
            if self.rpm >= self.redline:
                self.phase, self.phase_t = "coast", 0.0
        else:  # coast
            self.throttle = 0.0
            self.v = max(0.0, self.v - 3.0 * dt)
            self.rpm = max(850.0, self.v * 3.6 / self.gear_kmh_per_rpm)
            if self.v < 3:
                self.phase, self.phase_t = "idle", 0.0

    def _tick(self) -> None:
        if self.realtime:
            now = time.monotonic()
            dt, self._last = min(now - self._last, 0.5), now
        else:
            dt = 0.05
        steps = max(1, int(dt / 0.01))
        for _ in range(steps):
            self.advance(dt / steps)
        self._t += dt

    def restart_cycle(self) -> None:
        """Beginnt den Fahrzyklus neu (Leerlauf -> Durchzug), z. B. beim Start einer Messfahrt."""
        self.phase, self.phase_t = "idle", 0.0
        self._last = time.monotonic()

    def sim_time(self) -> float:
        return self._t

    # ---------- Sensorwerte ----------
    def _values(self) -> dict[int, bytes]:
        pull = self.phase == "pull"
        boost_kpa = 100 + (110 * min(1, (self.rpm - 1500) / 1500) if pull and self.rpm > 1500 else 0)
        map_kpa = boost_kpa if pull else 35
        load = 95 if pull else 18
        maf = (self.torque_nm(self.rpm) * self.rpm / 9549 * 1.1) if pull else 3.2  # ~1.1 g/s pro kW
        coolant = 90 + 2 * math.sin(self._t / 30)
        iat = 28 + (8 if pull else 0)
        rpm4 = int(self.rpm * 4)
        maf100 = int(maf * 100)
        lam = int((0.82 if pull else 1.0) * 65536 / 2)
        return {
            0x04: bytes([int(load * 255 / 100)]),
            0x05: bytes([int(coolant + 40)]),
            0x06: bytes([128 + (3 if pull else 1)]),
            0x07: bytes([128 + 2]),
            0x0B: bytes([min(255, int(map_kpa))]),
            0x0C: rpm4.to_bytes(2, "big"),
            0x0D: bytes([min(255, int(self.v * 3.6))]),
            0x0E: bytes([int((8 if pull else 12) + 64) * 2]),
            0x0F: bytes([int(iat + 40)]),
            0x10: maf100.to_bytes(2, "big"),
            0x11: bytes([int(self.throttle * 255 / 100)]),
            0x2F: bytes([160]),
            0x33: bytes([100]),
            0x42: (14100).to_bytes(2, "big"),
            0x44: lam.to_bytes(2, "big"),
            0x5C: bytes([int(coolant - 5 + 40)]),
        }

    @staticmethod
    def _bitmask(pids: set[int], base: int) -> bytes:
        bits = 0
        for i in range(32):
            if (base + i + 1) in pids:
                bits |= 1 << (31 - i)
        if any(p > base + 32 for p in pids):
            bits |= 1
        return bits.to_bytes(4, "big")

    # ---------- ELM327-Emulation ----------
    def send(self, cmd: str) -> str:
        cmd = cmd.strip().upper().replace(" ", "")
        if cmd == "ATZ":
            return "\r\rELM327 v2.1 (Simulator)\r\r"
        if cmd == "ATDPN":
            return "A6\r\r"
        if cmd == "ATDP":
            return "AUTO, ISO 15765-4 (CAN 11/500)\r\r"
        if cmd == "ATRV":
            return "14.1V\r\r"
        if cmd.startswith("AT"):
            return "OK\r\r"
        if self.realtime:
            time.sleep(0.02)  # echte Adapter brauchen ~15–50 ms pro Abfrage
        self._tick()
        if cmd == "04":
            self.dtcs.clear()
            return "44\r\r"
        if cmd in ("03", "07"):
            codes = self.dtcs if cmd == "03" else []
            body = f"{0x43 if cmd == '03' else 0x47:02X}{len(codes):02X}"
            for c in codes:
                a = ("PCBU".index(c[0]) << 6) | (int(c[1]) << 4) | int(c[2], 16)
                body += f"{a:02X}{c[3:5]}"
            return self._frame(body)
        if cmd.startswith("01") and len(cmd) == 4:
            pid = int(cmd[2:], 16)
            values = self._values()
            if pid in (0x00, 0x20, 0x40, 0x60, 0x80, 0xA0):
                if pid > max(values):
                    return "NO DATA\r\r"
                return f"41{pid:02X}{self._bitmask(set(values), pid).hex().upper()}\r\r"
            if pid in values:
                return f"41{pid:02X}{values[pid].hex().upper()}\r\r"
            return "NO DATA\r\r"
        if cmd == "0902":
            return self._frame("490201" + self.vin.encode().hex().upper())
        if cmd == "0904":
            cal = "8V0906259H  0002".encode()[:16].ljust(16, b"\0")
            return self._frame("490401" + cal.hex().upper())
        if cmd == "0906":
            return self._frame("490601" + "1A2B3C4D")
        return "NO DATA\r\r"

    @staticmethod
    def _frame(hexbody: str) -> str:
        """Antwort im ISO-TP-Mehrzeilenformat, wie echte CAN-Adapter sie liefern."""
        n = len(hexbody) // 2
        if n <= 7:
            return hexbody + "\r\r"
        lines = [f"{n:03X}", f"0:{hexbody[:12]}"]
        rest, i = hexbody[12:], 1
        while rest:
            lines.append(f"{i % 16:X}:{rest[:14]}")
            rest, i = rest[14:], i + 1
        return "\r".join(lines) + "\r\r"

    def close(self) -> None:
        pass
