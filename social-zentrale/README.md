# Social-Zentrale – kostenlos planen, posten und auswerten

Deine eigene Social-Media-Zentrale für **TikTok, Instagram, YouTube und Facebook**. Sie läuft auf deinem Laptop und kostet keine Abo-Gebühr. Die Daten bleiben bei dir im Ordner `data/`.

| Funktion | Was sie macht |
|---|---|
| **Planen & Posten** | Bild oder Video hochladen und Plattformen anhaken. Den Text schreibst du selbst, oder **Claude** schreibt für jede Plattform einen passenden Text: TikTok kurz, Instagram mit Zeilenumbrüchen, YouTube mit Titel. Du gibst frei, dann postet die Zentrale zum festen Termin oder im nächsten Zeitfenster aus deinem Zeitplan. |
| **Kalender** | Vergangene Woche und die nächsten zwei Wochen: was gepostet wurde und was geplant ist. |
| **Statistik-Dashboard** | Follower, Follower-Verlauf, Aufrufe, Likes, Kommentare und Engagement pro Plattform, dazu deine Top-Posts. Die Zahlen werden automatisch alle 6 Stunden geholt. |
| **Beste Postzeit** | Eine Heatmap zeigt, zu welchen Wochentagen und Uhrzeiten deine Posts am besten laufen. Mit einem Klick übernimmst du die Zeiten in den Zeitplan. |
| **KI-Analyse** | Claude wertet deine Zahlen aus: was gut lief, was du ändern solltest, wann du posten solltest und welche Videos als Nächstes sinnvoll sind. |
| **Berichte & Export** | Ein Bericht als Seite, den du als PDF speichern kannst. Alle Posts als CSV für Excel. Jeden Montag entsteht automatisch ein Wochenbericht. |
| **Video-Ideen** | Claude schlägt Videos mit Hook, Ablauf und fertigem Text vor und orientiert sich an deinen erfolgreichsten Videos. |

---

## Was kostet das?

| | Kosten |
|---|---|
| Diese App | 0 € |
| Entwickler-Apps bei TikTok, Meta und Google | 0 € |
| Texte über dein **Claude-Abo** (Claude Code) | 0 € extra. Zählt nur zu den Nutzungslimits deines Abos. **Standard.** |
| Texte selbst schreiben | 0 € |
| Claude-API (nur falls du sie willst) | etwa 0,1–4 Cent pro Beitrag |

Die Textquelle stellst du unter **Einstellungen → Texte** ein.

---

## Starten

- **Windows:** [Python](https://www.python.org/downloads/) installieren und dabei „Add Python to PATH“ anhaken. Dann `start_windows.bat` doppelklicken.
- **Mac/Linux:** `./start.sh` ausführen.

Danach öffnet sich der Browser mit `http://localhost:8766`.

**Empfohlen: ffmpeg installieren.** Dann sieht Claude Standbilder aus deinen Videos und schreibt passendere Texte.
- Windows: `winget install ffmpeg`
- Mac: `brew install ffmpeg`
- Linux: `sudo apt install ffmpeg`

**Du hast schon den TikTok-Agenten benutzt?** Kopiere dessen Ordner `data/` in diesen Ordner. Einstellungen, Warteschlange und die TikTok-Anmeldung werden automatisch übernommen.

---

## Bilder posten

| Plattform | So wird das Bild gepostet |
|---|---|
| Instagram | als normaler Bild-Beitrag |
| Facebook-Seite | als Foto-Beitrag |
| TikTok, YouTube | als 6-Sekunden-Video aus dem Bild. Dafür ist ffmpeg nötig. Beide nehmen per Schnittstelle keine Bild-Dateien an. |

Neue Bilder gehen standardmäßig an Instagram und Facebook. Das änderst du unter **Einstellungen**. Der Text ist optional.

---

## Android-App

Im Ordner `social-zentrale-app` liegt die Handy-Version als APK. Dort läuft alles im Handy, ohne Laptop. Details stehen in der dortigen README.

---

## Einrichtung (einmalig)

Alles Weitere machst du im Tab **Verbindungen**. Jede Plattform hat dort eine aufklappbare **Anleitung** mit den genauen Klicks. Die Redirect-URI ist überall `http://localhost:8766/callback/`.

1. **Texte:** Nichts zu tun, wenn Claude Code auf dem Laptop installiert und mit deinem Abo angemeldet ist (einmal `claude` im Terminal starten und einloggen). Die Zentrale ruft es im Hintergrund auf. Ohne Claude Code wählst du „Selbst schreiben“.
2. **TikTok:** Auf developers.tiktok.com eine App anlegen.
   - Produkte: Login Kit und Content Posting API
   - Scopes: `user.info.basic`, `user.info.stats`, `video.list`, `video.upload`
   - Eine Sandbox mit deinem Konto anlegen
3. **Instagram + Facebook:** Auf developers.facebook.com eine Business-App mit Facebook Login anlegen.
   - Die App darf im Entwicklungsmodus bleiben. Als Admin darfst du damit alles für dein eigenes Konto, ohne Prüfung durch Meta.
   - Instagram muss ein Business- oder Creator-Konto sein und mit deiner Facebook-Seite verknüpft sein.
4. **YouTube:** Auf console.cloud.google.com ein Projekt anlegen.
   - YouTube Data API v3 aktivieren.
   - Den Zustimmungsbildschirm auf „In Produktion“ stellen.
   - Einen OAuth-Client vom Typ „Desktop-App“ anlegen.

---

## Was die Plattformen erlauben

Die Zentrale benutzt nur die offiziellen Schnittstellen. Deshalb gelten die Regeln der Plattformen für eigene Entwickler-Apps:

| Plattform | Funktioniert sofort | Einschränkung, bis die Plattform deine App prüft |
|---|---|---|
| **TikTok** | Video als Entwurf in die TikTok-App. Dort Text einfügen („Text kopieren“) und posten. Statistiken funktionieren. | Direkt öffentlich posten erst nach TikTok-Audit. Vorher geht Direkt-Posten nur privat. |
| **Instagram** | Reels werden mit Text direkt veröffentlicht. Statistiken funktionieren. | – (Entwicklungsmodus reicht für dein eigenes Konto) |
| **Facebook-Seite** | Reels oder Videos werden mit Text direkt veröffentlicht. Statistiken funktionieren. | – (Entwicklungsmodus reicht) |
| **YouTube** | Upload mit Titel, Beschreibung und Tags. Statistiken funktionieren. | Videos landen zunächst als **privat**. Du gibst sie in YouTube Studio frei, oder du füllst das kostenlose API-Prüfformular aus. |

Weitere Grenzen:
- YouTube erlaubt etwa 6 Uploads pro Tag (Kontingent).
- TikTok und Meta begrenzen Posts pro Tag. Die Zentrale meldet das verständlich.
- Gepostet wird nur, solange das Programm läuft und der Laptop an ist.
  - Verpasste Zeitfenster holt die Zentrale bis 2 Stunden später nach.
  - Feste Termine holt sie bis 12 Stunden später nach.
- Statistiken gibt es nur für die eigenen Konten. Fremde Konten (Konkurrenz) sind über die offiziellen Schnittstellen nicht abrufbar.
- Facebook liefert über die Schnittstelle keine Aufrufe pro Beitrag. Dort zählen Reaktionen, Kommentare und geteilte Beiträge.
- Der Follower-Verlauf beginnt mit dem Tag, an dem du verbindest, weil die Plattformen keine Vergangenheit liefern.

---

## Technik

- Python 3.10+. Die einzige Abhängigkeit ist das offizielle `anthropic`-SDK. ffmpeg ist optional.
- Anmeldung per OAuth 2.0:
  - TikTok und YouTube mit PKCE
  - Meta mit langlebigen Seiten-Tokens
- Die Tokens werden automatisch erneuert und liegen mit Dateirechten 600 in `data/tokens/`.
- Uploads:
  - TikTok: Teil-Uploads
  - Instagram und Facebook-Reels: Resumable Upload über rupload.facebook.com
  - YouTube: Resumable Upload
- Die Oberfläche ist nur über `localhost` erreichbar und gegen Anfragen fremder Webseiten geschützt.
- Optionen:
  - `python -m agent --data PFAD` für einen anderen Datenordner
  - `--port` für einen anderen Port. Dann musst du die Redirect-URIs anpassen.
  - Die Meta-API-Version setzt du über die Umgebungsvariable `ZENTRALE_GRAPH_VERSION` (Standard `v27.0`).
- Tests: `python -m unittest`. Sie laufen mit einem nachgebauten Server für alle vier Plattformen, du brauchst kein echtes Konto.
