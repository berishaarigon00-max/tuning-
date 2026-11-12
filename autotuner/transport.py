"""Physische Verbindung zum OBD-Adapter (USB/Bluetooth-COM-Port oder WLAN).

Alle Transporte bieten dieselbe Schnittstelle:
    send(cmd: str) -> str   # schickt einen Befehl, liefert die Antwort bis zum ">"-Prompt
    close()
"""

from __future__ import annotations

import socket
import time


class TransportError(Exception):
    pass


class SerialTransport:
    """ELM327/OBDLink über USB oder Bluetooth (erscheint als COM-Port bzw. /dev/rfcomm*)."""

    def __init__(self, port: str, baudrate: int = 38400, timeout: float = 5.0):
        try:
            import serial  # pyserial
        except ImportError as exc:  # pragma: no cover
            raise TransportError("pyserial fehlt: bitte 'pip install pyserial' ausführen") from exc
        try:
            self._ser = serial.Serial(port, baudrate=baudrate, timeout=0.1)
        except Exception as exc:
            raise TransportError(f"Port {port} konnte nicht geöffnet werden: {exc}") from exc
        self.timeout = timeout
        self.name = f"{port} @ {baudrate} Baud"

    def send(self, cmd: str) -> str:
        self._ser.reset_input_buffer()
        self._ser.write((cmd + "\r").encode("ascii"))
        self._ser.flush()
        buf = bytearray()
        deadline = time.monotonic() + self.timeout
        while time.monotonic() < deadline:
            chunk = self._ser.read(256)
            if chunk:
                buf.extend(chunk)
                if b">" in chunk:
                    break
        else:
            raise TransportError(f"Zeitüberschreitung bei Befehl {cmd!r}")
        return buf.decode("ascii", errors="ignore").replace(">", "")

    def close(self) -> None:
        self._ser.close()


class TcpTransport:
    """WLAN-Adapter (meist 192.168.0.10:35000)."""

    def __init__(self, host: str = "192.168.0.10", port: int = 35000, timeout: float = 5.0):
        try:
            self._sock = socket.create_connection((host, port), timeout=timeout)
        except OSError as exc:
            raise TransportError(f"Keine Verbindung zu {host}:{port}: {exc}") from exc
        self._sock.settimeout(timeout)
        self.name = f"WLAN {host}:{port}"

    def send(self, cmd: str) -> str:
        self._sock.sendall((cmd + "\r").encode("ascii"))
        buf = bytearray()
        try:
            while b">" not in buf:
                chunk = self._sock.recv(256)
                if not chunk:
                    raise TransportError("Verbindung vom Adapter geschlossen")
                buf.extend(chunk)
        except socket.timeout as exc:
            raise TransportError(f"Zeitüberschreitung bei Befehl {cmd!r}") from exc
        return buf.decode("ascii", errors="ignore").replace(">", "")

    def close(self) -> None:
        self._sock.close()


def list_serial_ports() -> list[tuple[str, str]]:
    """Gefundene COM-Ports als (Gerät, Beschreibung)."""
    try:
        from serial.tools import list_ports
    except ImportError:  # pragma: no cover
        return []
    return [(p.device, p.description or "") for p in list_ports.comports()]


def open_transport(target: str):
    """Öffnet anhand eines Ziel-Strings den passenden Transport.

    "sim"                 -> eingebauter Fahrzeug-Simulator
    "tcp:192.168.0.10:35000" -> WLAN-Adapter
    "COM3" / "/dev/ttyUSB0"  -> USB/Bluetooth
    "COM3@115200"            -> mit Baudrate
    """
    if target == "sim" or target.startswith("sim:"):
        from .simulator import SimulatedAdapter

        hp = float(target.split(":", 1)[1]) if ":" in target else 245.0
        return SimulatedAdapter(peak_hp=hp)
    if target.startswith("tcp:"):
        _, host, port = (target.split(":") + ["35000"])[:3]
        return TcpTransport(host, int(port))
    if "@" in target:
        port, baud = target.split("@", 1)
        return SerialTransport(port, int(baud))
    return SerialTransport(target)
