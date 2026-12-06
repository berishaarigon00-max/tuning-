# Social-Zentrale – Android-App

Die komplette Social-Zentrale läuft direkt auf dem Handy, ein Laptop ist nicht nötig. Die Oberfläche ist dieselbe wie am Laptop. Im Hintergrund läuft derselbe Python-Teil (`../social-zentrale/agent`), er ist mit Chaquopy in die App eingebaut.

## Installieren

1. `SocialZentrale.apk` aufs Handy laden und antippen.
2. Wenn Android fragt: Installation aus dieser Quelle erlauben.
3. App öffnen.
   - **Benachrichtigungen** erlauben.
   - Bei „Automatisch posten“ auf **Weiter** tippen und „Nicht eingeschränkt“ bzw. „Zulassen“ wählen. Sonst schläft die App, wenn der Bildschirm aus ist.

## Unterschiede zur Laptop-Version

| | Handy |
|---|---|
| Texte | Selbst schreiben, oder beim Beitrag **Claude-App fragen** tippen. Bild und fertige Anfrage gehen an deine Claude-App (0 €, über dein Abo). Die Antwort dort kopieren, zurück in die Zentrale, **Text einfügen** tippen. |
| Bilder | Instagram und Facebook bekommen echte Bildbeiträge. TikTok und YouTube bekommen ein 6-Sekunden-Video, das der Video-Encoder des Handys erstellt (kein ffmpeg nötig). |
| Teilen | In der Galerie Bild oder Video → Teilen → Social-Zentrale. Die Datei landet direkt in der Warteschlange. |
| Anmeldung | „Verbinden“ öffnet TikTok, Facebook oder Google im Browser. Danach auf **Zurück zur App** tippen. |
| Automatisch posten | Ein Dienst mit Dauer-Benachrichtigung hält die App aktiv. Ein Wecker prüft etwa alle 10 Minuten, ob etwas fällig ist. Nach einem Neustart des Handys läuft die App von selbst weiter. |
| Claude-API, Ideen, KI-Analyse | In der App nicht verfügbar. Die Statistiken selbst funktionieren. |

Die Entwickler-Apps bei TikTok, Meta und Google bleiben dieselben, mit der Redirect-URI `http://localhost:8766/callback/`. Zugangsdaten und Anmeldung gibst du in der App einmal neu ein, denn die Daten liegen getrennt vom Laptop.

## Selbst bauen

Voraussetzungen:
- Android-SDK
- JDK 17 oder neuer
- Python 3.13

```
./gradlew assembleRelease   # → app/build/outputs/apk/release/app-release.apk
```

Die APK ist mit dem Debug-Schlüssel signiert. Das reicht zum Installieren, für den Play Store bräuchte es einen eigenen Schlüssel. Sie läuft auf Android 10 und neuer mit arm64, zum Beispiel auf dem Galaxy S22.
