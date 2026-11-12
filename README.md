# AutoTuner

Ein Tuning-Werkzeug für alle Automarken. Du verbindest den Laptop über einen OBD-Adapter mit dem Auto und kannst dann:

| Funktion | Was sie macht |
|---|---|
| **Live-Daten** | Drehzahl, Ladedruck, Zündung, Temperaturen, Gemisch, Luftmasse, Batterie in Echtzeit |
| **Tuning-Check** | Prüft, ob der Motor gesund genug für mehr Leistung ist (Fehler, Temperaturen, Gemisch, Batterie) |
| **Leistungsmessung** | Misst PS und Nm aus einer Messfahrt („Straßen-Prüfstand“), mit Vergleich vorher/nachher |
| **Leistung steigern** | Erkennt Fahrzeug und Steuergerät (Fahrgestellnummer, Software-Kennung) und zeigt, mit welchem Flash-Werkzeug dein Steuergerät programmiert werden kann; schätzt realistische Zugewinne ab |
| **Fehlerspeicher** | Fehler auf Deutsch auslesen und löschen |
| **Simulator** | Alles ohne Auto und ohne Adapter ausprobieren |

Es funktioniert bei allen Autos mit OBD-II: in der EU Benziner ab 2001 und Diesel ab 2004, in den USA ab 1996.

## Wichtig: Wie die Leistungssteigerung funktioniert

Mehr Leistung bekommst du, indem die Software im Motorsteuergerät (ECU) geändert wird. Jedes Steuergerät (Bosch MED17/MG1, Siemens Simos, Denso, Continental …) hat eigene Protokolle, Sicherheitssperren und Prüfsummen. Ein fehlerhafter Schreibvorgang kann das Steuergerät unbrauchbar machen, ein falsches Kennfeld kann den Motor zerstören.

Deshalb schreibt AutoTuner **nicht selbst** ins Steuergerät. Es übernimmt alles drumherum:

1. **Tuning-Check:** Ist der Motor gesund?
2. **Messfahrt vorher:** Wie viel Leistung hat das Auto wirklich?
3. **Steuergerät erkennen:** AutoTuner zeigt dir das passende, erprobte Flash-Werkzeug für dein Auto, z. B.:
   - VW/Audi/Skoda/Seat: VW_Flash (Open Source)
   - BMW: bootmod3 oder MHD
   - Subaru: RomRaider/EcuFlash
   - Honda: Hondata
   - Alle Marken: Autotuner, KESS3 oder bFlash
4. **Flashen:** Damit spielst du die Software auf. Vorher immer das Original sichern.
5. **Check und Messfahrt nachher:** Hat es funktioniert, und läuft der Motor gesund?

## Welcher Adapter?

| Zweck | Empfehlung | ca. Preis |
|---|---|---|
| AutoTuner (Live-Daten, Messung, Fehler) | **OBDLink EX** (USB) oder **OBDLink MX+** (Bluetooth) | 60–120 € |
| Günstig zum Ausprobieren | ELM327 USB mit FTDI-Chip | 15–25 € |
| Flashen | hängt vom Flash-Werkzeug ab, z. B. Tactrix OpenPort 2.0, BMW-ENET-Kabel, Macchina A0 | 30–200 € |

Billige ELM327-Klone („v2.1“) sind oft fehlerhaft und langsam. **Zum Flashen niemals einen ELM327 verwenden.**

## Installation

1. Installiere [Python 3.10 oder neuer](https://www.python.org/downloads/). Unter Windows dabei den Haken bei **„Add Python to PATH“** setzen.
2. Lade dieses Projekt herunter (auf GitHub: Code → Download ZIP) und entpacke es.
3. **Windows:** Doppelklick auf `start_windows.bat`. **Linux/macOS:** `./start.sh` ausführen.
4. Port eingeben. Mit `sim` startet der Simulator, dann kannst du alles ohne Auto testen.

Danach öffnet sich das Dashboard im Browser.

### Adapter verbinden

- **USB:** einstecken und den COM-Port aus der Liste nehmen (z. B. `COM3`).
- **Bluetooth:** erst in Windows koppeln (PIN meist `1234` oder `0000`). Danach erscheint ein COM-Port.
- **WLAN:** Laptop mit dem WLAN des Adapters verbinden, dann Port `tcp:192.168.0.10:35000` eingeben.

Den Adapter in die OBD-Buchse stecken (meist unter dem Lenkrad) und die Zündung einschalten.

## Kommandozeile

```bash
python -m autotuner ports                       # Adapter finden
python -m autotuner info  --port COM3           # Fahrzeug, Steuergerät, passende Tuning-Tools
python -m autotuner check --port COM3           # Tuning-Check
python -m autotuner live  --port COM3           # Live-Daten
python -m autotuner dtc   --port COM3 [--clear] # Fehlerspeicher
python -m autotuner log   --port COM3 --dyno -s 20 -o logs/serie.csv --mass 1450
python -m autotuner dyno  logs/stage1.csv --compare logs/serie.csv
python -m autotuner plan  --hp 150 --nm 250 --engine turbo_diesel
python -m autotuner gui   --port COM3           # Dashboard
```

Mit `--port sim` (oder z. B. `--port sim:300` für 300 PS) läuft alles mit dem Simulator.

## Leistungsmessung richtig machen

- **Nur auf abgesperrter Strecke oder Prüfgelände**, nicht im öffentlichen Verkehr.
- Ebene Strecke, 3. Gang, bei ca. 2000 U/min Messung starten, Vollgas bis kurz vor den Begrenzer.
- Masse richtig eintragen (Leergewicht + Fahrer + Tank). Für Allrad „Allrad“ wählen.
- Für den Vergleich vorher/nachher: gleiche Strecke, gleicher Gang, ähnliche Temperatur.
- Das Ergebnis ist eine Schätzung (±5–10 %). Der Vergleich zwischen zwei Messungen ist deutlich genauer.

## Rechtliches (Deutschland)

- Jede Leistungssteigerung muss beim **TÜV/DEKRA eingetragen** werden (mit Gutachten des Tuners). Ohne Eintragung erlischt die Betriebserlaubnis.
- Die **Versicherung** muss informiert werden.
- Abgasanlagen abschalten (Kat, Partikelfilter, AGR, AdBlue, Lambdasonden) ist verboten. Diese Software unterstützt das nicht.
- Durch Tuning kann die Herstellergarantie erlöschen.

## Für Entwickler

```
autotuner/
  transport.py   USB/Bluetooth (pyserial) und WLAN (TCP)
  obd.py         OBD-II-Protokoll (Mode 01/03/04/07/09), ELM327-Befehle, ISO-TP-Mehrzeilen
  dtc.py         Fehlercodes auf Deutsch, Tuning-Blocker
  simulator.py   ELM327-Emulation mit physikalischem Fahrzeugmodell
  datalog.py     CSV-Aufzeichnung
  dyno.py        Leistungsberechnung aus Drehzahlanstieg + Fahrwiderständen
  advisor.py     VIN-Erkennung, Tool-Empfehlungen, Tuning-Check, Stage-1-Schätzung
  cli.py         Kommandozeile
  web.py         lokaler Webserver für das Dashboard (nur 127.0.0.1)
  static/        Dashboard-Oberfläche
tests/           python -m unittest discover -s tests
```
