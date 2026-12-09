# Social-Duo: Datenbrücke & Postplaner

Zwei kostenlose Android-Apps für **Instagram, TikTok und Threads**. Sie ersetzen Windsor.ai und Metricool. Beide laufen auf dem Handy und brauchen keinen Server und kein Abo.

| App | Ersetzt | Was sie macht |
|---|---|---|
| **Datenbrücke** (blau) | Windsor.ai | Holt automatisch alle 3–24 Stunden deine Zahlen: Follower, Reichweite, Aufrufe, Interaktionen, Beiträge und Zielgruppe. Den Verlauf speichert sie auf dem Handy. Alles geht automatisch in eine **Google-Tabelle**, die Datenquelle für deine **Looker-Studio-Berichte**. Dazu gibt es Dashboards in der App, CSV für Excel und einen PDF-Bericht. |
| **Postplaner** (orange) | Metricool | Beiträge planen: Bild, Karussell, Reel/Video, Story oder nur Text, für mehrere Plattformen auf einmal. Die App **postet automatisch** zur geplanten Zeit. Dazu: Kalender, **beste Postzeiten** als Heatmap, Hashtag-Gruppen, erster Kommentar, eigener Threads-Text, Hashtag- und Format-Auswertung, **Kommentare beantworten** (Instagram & Threads) und „Teilen → Postplaner“ aus der Galerie. |

Beide Apps teilen sich die Konten: Du verbindest einmal, und die andere App übernimmt die Anmeldung automatisch.

## Kosten

| | Kosten |
|---|---|
| Apps | 0 € |
| Instagram-API (mit Instagram-Anmeldung), Threads-API | 0 €, Entwickler-App bei Meta |
| TikTok Login Kit + Content Posting API | 0 €, Entwickler-App bei TikTok |
| Google-Brücke (Apps Script + Google Sheets + Drive) | 0 €, dein Google-Konto |
| Looker Studio | 0 € |

## Einrichten (einmalig)

1. `Datenbruecke.apk` und `Postplaner.apk` installieren.
2. **Konten** → bei jeder Plattform **Einrichten**. Dort steht Schritt für Schritt, wo du die kostenlose Entwickler-App anlegst und welche Weiterleitungs-Adresse du einträgst. Dann **Verbinden**.
   - Instagram braucht ein Profi-Konto (Creator).
   - Abkürzung für Instagram: Token im Meta-Portal mit „Token generieren“ erzeugen und in der App einfügen.
3. **Export → Google-Brücke einrichten**:
   - Skript kopieren.
   - Auf script.google.com einfügen.
   - Als Web-App bereitstellen: „Ausführen als: Ich“, „Zugriff: Jeder“.
   - Die /exec-Adresse in der App einfügen.
4. **Looker Studio**: In der Datenbrücke unter Export → Anleitung (oder „Bericht direkt anlegen“).
5. **Postplaner**:
   - Unter Konten „Pünktlich posten“ erlauben.
   - Samsung: Akku → Hintergrundnutzungslimits → beide Apps bei „Nie im Standby“ eintragen.

## Gut zu wissen (Grenzen der kostenlosen Schnittstellen)

- **Instagram & Threads** laden Bilder nur von einer öffentlichen Adresse. Die Brücke legt die Datei kurz in deinen Drive-Ordner „Brücke-Medien“ und löscht sie danach wieder. Ohne Brücke nimmt die App Litterbox, einen anonymen Dienst, der Dateien nach 1 Stunde löscht. Instagram-Videos werden direkt hochgeladen.
- **TikTok**:
  - Solange TikTok deine Entwickler-App nicht geprüft hat, sind direkt gepostete Videos nur für dich sichtbar. Alternative: Modus „Als Entwurf“. Dann landet das Video in der TikTok-App, und du tippst dort auf Posten.
  - Bilder werden zu einem Diashow-Video.
  - TikTok gibt keine Tageswerte, keine Zielgruppe und keine Kommentare heraus.
- **Instagram/Threads**: Zielgruppe erst ab 100 Followern. Höchstens 100 per API gepostete Beiträge pro Tag (Instagram), Threads-Text höchstens 500 Zeichen.
- **Automatisch posten** macht das Handy selbst. Es muss zur geplanten Zeit an und online sein, darf aber gesperrt sein.

## Bauen & Testen

```
./gradlew testReleaseUnitTest assembleRelease
```
APKs liegen in `datenbruecke/build/outputs/apk/release/` und `postplaner/build/outputs/apk/release/`. Beide sind gleich signiert, damit sie die Konten teilen dürfen.

- Die Tests spielen die Plattformen nach (`core/src/test`).
- Die Bildschirmfotos landen in `shots/`.
