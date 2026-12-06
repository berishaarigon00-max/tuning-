"""Einstieg für die Android-App: Server + Agent im Hintergrund starten, Takt von außen anstoßen."""

from __future__ import annotations

import os
import threading

_lock = threading.Lock()
_app = None


def start(data_dir: str, port: int = 8766) -> None:
    """Startet Webserver und Agent genau einmal pro Prozess."""
    global _app
    with _lock:
        if _app is not None:
            return
        try:  # Zertifikate für HTTPS mitbringen, falls Python die des Systems nicht findet
            import certifi
            os.environ.setdefault("SSL_CERT_FILE", certifi.where())
        except ImportError:
            pass
        from .store import Store
        from .web import make_server, recover
        store = Store(data_dir)
        recover(store)
        srv, app = make_server(store, port)
        app.agent.start(interval=30)
        threading.Thread(target=srv.serve_forever, name="zentrale-web", daemon=True).start()
        store.add_log("App gestartet.")
        _app = app


def tick() -> None:
    """Vom Android-Wecker aufgerufen, damit auch im Energiesparmodus gepostet wird."""
    if _app is not None:
        _app.agent.tick()
