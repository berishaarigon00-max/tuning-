# Glas – Launcher im iPhone-Stil für Android

Ein eigenständiger Home-Bildschirm für Android 12+ (getestet gebaut für das Galaxy S22). Er übernimmt das Bedienprinzip des iPhone-Home-Bildschirms. Er nutzt keine Apple-Grafiken, -Symbole oder -Namen und ist nicht mit Apple verbunden.

## Installieren & einrichten

1. `Glas.apk` aufs Handy laden, antippen, Installation erlauben.
2. Die App **Glas Einstellungen** öffnen.
3. **Als Standard-Launcher festlegen** tippen und Glas wählen. Danach führt die Home-Taste zu Glas.
4. Die übrigen Punkte nacheinander erlauben:

| Berechtigung | Wofür |
|---|---|
| Benachrichtigungszugriff | Rote Zähler an App-Symbolen, Musiksteuerung im Kontrollzentrum |
| Systemeinstellungen ändern | Helligkeit und Rotationssperre im Kontrollzentrum |
| „Nicht stören“ | Mond-Taste im Kontrollzentrum |
| Kalender | Termine in der Heute-Ansicht |
| Standort (ungefähr) | Wetter in der Heute-Ansicht (Open-Meteo, kostenlos, ohne Konto) |
| Kontakte | Kontakte in der Suche |
| Bluetooth | Bluetooth-Status im Kontrollzentrum |

Zurück zum Samsung-Launcher: Einstellungen → Apps → Standard-Apps → Startseite → One UI Home.

## Funktionen

- **Home-Seiten:**
  - 4×6- oder 5×6-Raster, alle App-Symbole in einheitlicher abgerundeter Form mit Glaskante
  - Dock aus Glas, Seitenpunkte
  - Das Hintergrundbild verschiebt sich beim Blättern leicht
- **Lang drücken:**
  - Kontextmenü mit Schnellaktionen der App (z. B. „Neue Nachricht“), App-Info, Entfernen
  - Der Hintergrund wird dabei unscharf
- **Bearbeiten (Wackel-Modus):**
  - Symbole ziehen; die anderen rücken live zur Seite
  - Am Rand wechselt die Seite; ganz rechts entsteht eine neue Seite
  - Symbol auf Symbol ziehen ergibt einen Ordner, Minus entfernt
  - „Fertig“ beendet den Modus
- **Ordner:** öffnen sich groß über unscharfem Hintergrund; Name antippen zum Umbenennen.
- **App-Mediathek** (ganz links blättern):
  - Kategorien automatisch, dazu „Vorschläge“ und „Zuletzt hinzugefügt“
  - Suche mit alphabetischer Liste
- **Heute-Ansicht** (nach rechts blättern):
  - Uhr, Wetter, Akku, Kalender, App-Vorschläge
  - Beliebige Android-Widgets hinzufügen (z. B. Samsung Wetter, Google)
- **Suche** (Mitte nach unten wischen oder „Suchen“-Pille tippen):
  - Apps, Kontakte, Einstellungen, Rechner („12*7“), Web- und Play-Store-Suche
- **Kontrollzentrum** (oben rechts nach unten wischen):
  - Flugmodus, Mobile Daten, WLAN, Bluetooth, Musik
  - Rotationssperre, Nicht stören, Helligkeit, Lautstärke
  - Taschenlampe, Timer, Rechner, Kamera, Wecker u. a.
- **Mitteilungen** (oben links nach unten wischen) öffnen die Samsung-Benachrichtigungsleiste.

## Grenzen von Android

- Statusleiste, Sperrbildschirm und die echte Mitteilungszentrale bleiben von Samsung. Kein Launcher darf sie ersetzen.
- WLAN, Bluetooth, Flugmodus und Mobile Daten darf eine normale App seit Android 10 nicht selbst umschalten. Die Tasten öffnen das passende System-Fenster.
- Die Schnellaktionen beim langen Drücken gibt es nur, wenn Glas Standard-Launcher ist.

## Selbst bauen

```
./gradlew assembleRelease        # → app/build/outputs/apk/release/app-release.apk
./gradlew testReleaseUnitTest    # Tests für Seiten-/Ordner-Logik
```

## Neu in Version 1.1

- **Ordner erstellen repariert:** Entscheidend ist jetzt die Mitte des gezogenen Symbols (nicht mehr der Finger). Ein Symbol etwa 0,3 s über ein anderes halten, dann entsteht ein Ordner und er öffnet sich direkt. Das klappt auch im vollen Dock.
- **Kontrollzentrum neu:** Flüssigglas-Stil mit runden Schaltern, einer Fokus-Kapsel und hohen Reglern für Helligkeit und Lautstärke.
  - Oben links „+“ zum Anpassen (Steuerelemente entfernen oder hinzufügen), oben rechts das Ein/Aus-Menü.
  - Über 20 Steuerelemente zur Auswahl.
- **Mitteilungsfeld:** große Uhr, Musikkarte und Mitteilungen pro App gestapelt.
  - Antippen klappt eine Gruppe auf, seitlich wischen löscht.
  - Direkt antworten über Aktionen wie „Antworten“; „Alle löschen“ räumt alles weg.
- **Einstellungen neu:** gruppierte Listen mit großen Titeln, farbigen Symbolen, Suche und Unterseiten.
  - Unterseiten: Mitteilungen, Kontrollzentrum, Home-Bildschirm, Bedienungshilfen, Datenschutz, Allgemein.
  - Passt sich an den hellen bzw. dunklen Modus an.
- **Glas-Bedienungshilfe (optional):** Damit öffnen sich Mitteilungen (oben links) und Kontrollzentrum (oben rechts) aus jeder App. Sie macht außerdem Sperren, Bildschirmfoto und das Ein/Aus-Menü möglich.
  - Hinweis für Apps, die nicht aus dem Play Store kommen: App-Info → ⋮ → „Eingeschränkte Einstellungen zulassen“.

## Neu in Version 1.3

- **Glas-Sperrbildschirm** (Einstellungen → Sperrbildschirm), braucht die Glas-Bedienungshilfe.
  - Große Uhr, Datum, Akku-Ring, nächster Wecker und Mitteilungen.
  - Taschenlampe und Kamera unten, zum Auslösen lang drücken.
  - Nach oben wischen öffnet. Liegt über dem Samsung-Sperrbildschirm, PIN und Fingerabdruck bleiben beim System.
  - Erscheint nicht während Telefonaten.
- **Home-Balken** (Einstellungen → Navigationsleiste): ein schmaler Balken statt der Tasten. Die Gesten kommen von Samsung („Wischgesten“, „Gestenhinweis“ aus).
- **Darstellung**: Symbol-Stile Standard, Dunkel, Klar und Getönt sowie ein Glas-Regler von klar bis getönt.
- **Kontrollzentrum** mit senkrechten Seiten: Favoriten, Musik und Verbindungen.

## Neu in Version 1.4

- **Sperrbildschirm anpassen:** lang auf den Sperrbildschirm drücken (vorher wird entsperrt) oder Einstellungen → Sperrbildschirm.
  - In der Galerie mehrere Sperrbildschirme anlegen, zum Wechseln antippen, zum Löschen lang drücken.
  - Typen: **Foto**, **Fotoshuffle** (bis 50 Fotos), **Farbverlauf** und **Android-Hintergrund**.
  - Fotoshuffle wechselt beim Einschalten, beim Tippen, stündlich oder täglich.
  - Uhr antippen: 6 Schriften und 8 Farben, darunter eine durchscheinende Glas-Uhr.
  - Bei „Fertig“: als **Hintergrundpaar** (Sperr- und Startbildschirm) oder nur für den Sperrbildschirm festlegen.

## Neu in Version 1.5

- **Mitteilungen im Stapel:** Auf dem Sperrbildschirm und im Mitteilungsfeld liegen jetzt alle Mitteilungen in **einem** Stapel. Oben liegt die neueste. Tippen fächert den Stapel auf, „Weniger anzeigen“ legt ihn wieder zusammen. Ein Wisch zur Seite auf dem Stapel entfernt nur die oberste Mitteilung.
- **Uhr bleibt stehen:** Datum, Uhr und Widgets sind fest. Beim Scrollen bewegt sich nur die Liste der Mitteilungen, oben blendet sie weich aus.
- **Anzeigen als:** Unter Einstellungen → Mitteilungen gibt es drei Möglichkeiten:
  - **Anzahl**: nur „5 Mitteilungen“
  - **Stapel**: Standard
  - **Liste**: alle einzeln

## Neu in Version 1.6

- **Kopfhörer-Fenster:** Beim Verbinden von Bluetooth-Kopfhörern fährt unten ein Fenster mit Name und Akkustand hoch.
  - Bei Ohrhörern mit Case wird links, rechts und das Case einzeln angezeigt, auf Wunsch schon beim Öffnen des Cases.
  - Die Heute-Ansicht zeigt den Akku verbundener Kopfhörer neben dem Telefon-Akku.
  - Einstellungen → Kopfhörer: „Geräte in der Nähe“ erlauben, außerdem muss die Glas-Bedienungshilfe an sein.
- **Ordner blättern seitwärts:** 3 × 3 Apps pro Seite, nach links und rechts wischen, mit Seitenpunkten darunter.
- **Symbole:** Apps mit älteren runden oder eckigen Symbolen füllen jetzt die ganze Form statt klein auf einem weißen Quadrat zu sitzen. Durchsichtige Hintergrund-Ebenen bekommen einen weißen Grund.
- **Alphabetisch sortieren:** Einstellungen → Home-Bildschirm → Sortieren.
  - Entweder alle Apps und Ordner von A bis Z über alle Seiten, oder nur den Inhalt der Ordner.
  - Das Dock bleibt unverändert.

## Neu in Version 1.7

- **Symbole ohne Hintergrund:** Im Stil „Standard“ zeigen App-Symbole nur noch das farbige Motiv, ohne Fläche dahinter.
  - Motive, die nur weiß sind, übernehmen die Farbe der App.
  - Die alte Darstellung lässt sich unter Darstellung & Glas → „Hintergrund-Fläche“ wieder einschalten.

## Neu in Version 1.8

- **Dunkel, Klar & Getönt ohne weiße Flächen:** Manche Apps bringen eine eigene weiße Fläche im Symbol mit, zum Beispiel Play Store oder Maps. Diese Fläche wird jetzt entfernt, sodass nur das farbige Motiv auf dem dunklen Grund steht. Das gilt auch für den Standard-Stil ohne Hintergrund-Fläche.

## Neu in Version 1.9

- **Symbol-Paket für Theme Park:** Darstellung & Glas → „Symbol-Paket erstellen“.
  - Glas baut daraus die App „Glas Symbole“ mit allen deinen Symbolen im gewählten Stil und installiert sie. Dafür muss einmal „Unbekannte Apps installieren“ für Glas erlaubt werden.
  - Danach in Good Lock → Theme Park → Symbol das Paket „Glas Symbole“ wählen. Dann sehen die Symbole auch in Samsungs Einstellungen, im Teilen-Menü und in der Liste der offenen Apps so aus.
  - Das Paket funktioniert auch mit anderen Launchern, die Symbol-Pakete unterstützen.
  - Nach einem Stilwechsel oder neuen Apps einfach neu erstellen. Das Paket wird dann aktualisiert.

## Neu in Version 2.0

- **Glas-Hintergründe:** 7 eigene Motive (Blüte, Wellen, Polarlicht, Dünen, Prisma, Ringe, Nebel), jeweils hell und dunkel. Sie wechseln automatisch mit dem Dunkelmodus und lassen sich für Home, Sperrbildschirm oder beide setzen (Einstellungen → Hintergrund).
- **Dynamic Island:** eine schwarze Pille an der Kamera-Aussparung. Sie zeigt Anrufe mit Dauer, Timer, Musik mit Cover und Pegel, Downloads mit Fortschrittsring, kurze Hinweise (Laden %, Lautlos/Vibration) und aktive Navigation. Lang drücken klappt sie auf (Steuerung bzw. Aktionen wie „Auflegen“), Tippen öffnet die App, Wischen nach oben schließt sie.
- **Live-Aktivitäten auf dem Sperrbildschirm:** laufende Timer, Anrufe und Fortschritte als eigene Karte mit tickender Zeit.
- **Standby:** Das Handy quer hinstellen, während es lädt und gesperrt ist → große Uhr, Widgets (Akku, Wecker) oder Hintergrund zum Durchwischen. Nachts (22–6 Uhr) schaltet es auf gedimmtes Rot.

### 2.0.1
- Dynamic Island: die kleine Pille wird jetzt angezeigt (vorher blieb das Fenster unsichtbar klein) und ist standardmäßig immer an.
- Standby startet auch bei ausgeschaltetem Bildschirm und mit dem Glas-Sperrbildschirm; „Jetzt ausprobieren“ schließt nicht mehr sofort, wenn man das Handy hochkant hält.
- Einstellungsseiten zeigen, wenn die Bedienungshilfe aus oder von Android gesperrt ist, mit Schritt-für-Schritt-Knöpfen.
