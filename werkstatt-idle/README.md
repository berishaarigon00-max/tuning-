# Werkstatt-Idle

Idle-Spiel (Browser/Artifact, später Android-App mit Google-Play-Käufen).

- `src/engine.js` – Spielmechanik und Balance (Zahlen in `BAL`)
- `src/game.html` – Oberfläche; `src/parts/` – Design aus Version 2
- `tools/build.js` – baut `dist/werkstatt-idle.html` (eine Datei)
- `tools/sim.js` – Balancing-Simulation: `node tools/sim.js 400 20 0` (Tage, Minuten je Sitzung, zahlend 0/1)
- `tools/check.js` – Browser-Test mit Screenshots
- `original-v2.html` – die alte Version zum Vergleich

Balance (Simulation, 3 Sitzungen à 20 Min. am Tag): letzte Ausbau-Stufe nach ca. 354 Tagen,
aktive Spieler ca. 283 Tage, zahlende Spieler ca. 263 Tage.

Echtgeld-Produkte (in der Play Console genau so anlegen): diamonds_100, diamonds_550,
diamonds_1200, diamonds_2500 (verbrauchbar), starter_pack (einmalig).
