# TikTok-Agent mit Claude

Eine kostenlose App, die auf deinem Laptop läuft und deine TikToks automatisch postet:

1. Du ziehst deine Videos in die App.
2. **Claude** schaut sich Standbilder aus jedem Video an und schreibt die Beschreibung und die Hashtags passend zu deinem Kanal.
3. Du prüfst den Text und klickst „Freigeben“. Mit der Voll-Automatik postet die App auch ohne Freigabe.
4. Zu deinen Uhrzeiten lädt der Agent das nächste Video über die **offizielle TikTok-Schnittstelle** hoch.

Dazu gibt es einen Ideen-Generator: Claude schlägt dir Videos vor, inklusive Hook, Ablauf und fertigem Text.

Die App selbst ist kostenlos und quelloffen. Deine Daten und Zugangsdaten bleiben in deinem Laptop im Ordner `data/`.

---

## Was kostet das?

| | Kosten |
|---|---|
| Diese App | 0 € |
| TikTok-Entwicklerkonto + App | 0 € |
| Claude-API (die Texte) | etwa 0,1–3 Cent pro Video, je nach Modell. 5 € Guthaben reichen für Hunderte Posts. |

Die Claude-API ist ein eigenes Konto auf platform.claude.com. Dein Claude-Abo (Pro/Max) gilt dafür nicht.

---

## Einrichtung (einmalig, ca. 15 Minuten)

### 1. Programm starten

- **Windows:** [Python](https://www.python.org/downloads/) installieren und dabei „Add Python to PATH“ anhaken. Dann `start_windows.bat` doppelklicken.
- **Mac/Linux:** im Terminal `./start.sh` ausführen.

Der Browser öffnet sich mit `http://localhost:8766`.

**Empfohlen: ffmpeg installieren.** Ohne ffmpeg kennt Claude nur den Dateinamen und deine Notiz. Mit ffmpeg sieht Claude Standbilder aus dem Video und schreibt passendere Texte.
- Windows: `winget install ffmpeg`
- Mac: `brew install ffmpeg`
- Linux: `sudo apt install ffmpeg`

### 2. Claude verbinden

1. Auf [platform.claude.com](https://platform.claude.com) anmelden und etwas Guthaben aufladen.
2. Wähle einen der beiden Wege:
   - **Einfachster Weg:** einmal im Terminal `ant auth login` ausführen. Das öffnet eine Browser-Anmeldung, du brauchst dann keinen Schlüssel.
   - **Oder:** unter „API Keys“ einen Schlüssel erstellen und in der App unter *Einstellungen → 1* einfügen.

### 3. TikTok-App anlegen (kostenlos)

TikTok erlaubt automatisches Posten nur über eine registrierte Entwickler-App. Die legst du dir selbst an:

1. Auf [developers.tiktok.com](https://developers.tiktok.com) mit deinem TikTok-Konto anmelden und unter **Manage apps** auf **Connect an app** klicken.
2. App-Name, Icon und Beschreibung ausfüllen. Bei Kategorie und Plattform **Desktop** wählen.
3. Unter **Add products** diese beiden hinzufügen:
   - **Login Kit**. Als Redirect-URI (Desktop) genau `http://localhost:8766/callback/` eintragen.
   - **Content Posting API**. Für den Modus „Direkt veröffentlichen“ zusätzlich *Direct Post* aktivieren.
4. Unter **Scopes** diese Berechtigungen anhaken: `user.info.basic`, `video.upload` und für Direkt-Posten `video.publish`.
5. Unter **Sandbox** eine Sandbox anlegen und dein TikTok-Konto als *Target user* hinzufügen. Dann funktioniert alles sofort, ohne auf die Prüfung durch TikTok zu warten.
6. **Client Key** und **Client Secret** kopieren und in der App unter *Einstellungen → 2* eintragen. Dann auf **Mit TikTok verbinden** klicken und im Browser zustimmen.

### 4. Kanal und Zeitplan

Unter *Einstellungen → 3 und 4* trägst du ein:
- Nische, Zielgruppe und Tonfall
- feste Hashtags
- Uhrzeiten und Wochentage
- maximale Anzahl Posts pro Tag

Danach auf **Alles speichern** klicken.

---

## Die zwei Posting-Modi und was TikTok erlaubt

| Modus | Was passiert | Ohne TikTok-Prüfung |
|---|---|---|
| **Entwurf** (Standard) | Das Video landet in deiner TikTok-App, du bekommst eine Benachrichtigung. Dort fügst du den kopierten Text ein und tippst auf „Posten“. Das dauert etwa 10 Sekunden. | ✅ funktioniert |
| **Direkt veröffentlichen** | Das Video geht vollautomatisch mit Text online. | ⚠️ nur als „Nur ich“ (privat) und nur bei privatem Konto |

Für **vollautomatische öffentliche Posts** muss TikTok deine App prüfen („Audit“). Das beantragst du im Entwicklerportal unter *Content Posting API → Direct Post → Apply for audit*. Danach den Modus auf „Direkt veröffentlichen“ stellen und TikTok neu verbinden.

Wichtig:
- Nach einem **Moduswechsel** musst du TikTok neu verbinden, weil der Modus eine andere Berechtigung braucht.
- TikTok begrenzt die Zahl der Posts pro Tag und Konto. Die App meldet das verständlich.

---

## Bedienung

- **Warteschlange:** Videos hochladen, optional mit einer Notiz für Claude (z. B. „Rezept: Pasta in 10 Minuten“). Text prüfen oder ändern, dann **Freigeben**. Außerdem gibt es **Jetzt posten**, **Neu schreiben lassen** und **Text kopieren**.
- **Video-Ideen:** Claude schlägt dir passende Videos vor.
- **Protokoll:** Hier siehst du, was der Agent wann gemacht hat.

Der Agent arbeitet, solange das Programm läuft und der Laptop an ist. Verpasste Termine holt er bis zu 2 Stunden später nach.

---

## Technik

- Python 3.10+. Die einzige Abhängigkeit ist das offizielle `anthropic`-SDK. ffmpeg ist optional.
- Die TikTok-Anmeldung läuft über OAuth 2.0 mit PKCE. Tokens werden automatisch erneuert.
- Der Upload nutzt die Content Posting API mit Teil-Uploads bis 4 GB.
- Claude erzeugt strukturierte JSON-Ausgabe. Das Modell ist wählbar (Opus, Sonnet oder Haiku).
- Die Oberfläche ist nur über `localhost` erreichbar und gegen Anfragen fremder Webseiten geschützt.
- Ein anderer Datenordner geht mit `python -m agent --data PFAD` und ein anderer Port mit `--port`. Wenn du den Port änderst, musst du die Redirect-URI anpassen.
- Tests: `python -m unittest` (mit nachgebautem TikTok-Server, kein echtes Konto nötig).
