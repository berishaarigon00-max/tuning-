# Hey Claude – Aktivierungswort für Android

Sag **„Hey Claude“**, und Claude öffnet sich. Das klappt auch bei ausgeschaltetem Bildschirm und gesperrtem Handy. Gebaut für das Galaxy S22, läuft ab Android 12.

- **Komplett offline:** Die Spracherkennung (Vosk) läuft auf dem Handy. Es wird kein Ton gesendet oder gespeichert.
- **Direkt in den Sprachchat:** Mehrere Startmethoden zum Ausprobieren, dazu optional ein automatischer Tipp auf den Sprachmodus-Knopf.
- Erkennt **„Hey Claude“, „Hi Claude“ und „Okay Claude“**.

## Installation

1. Kopiere `HeyClaude.apk` aufs Handy und tippe sie an.
2. Wenn Android fragt: „Unbekannte Apps installieren“ für die App erlauben, aus der du installierst (z. B. „Eigene Dateien“ oder „Chrome“).
3. Öffne **Hey Claude** und arbeite die Checkliste ab, bis alles grün ist:

| Punkt | Wofür |
|---|---|
| Mikrofon | damit die App „Hey Claude“ hört |
| Benachrichtigungen | damit die dauerhafte Benachrichtigung angezeigt werden kann (ohne sie beendet Android den Dienst) |
| Über anderen Apps anzeigen | damit Claude auch aus dem Hintergrund oder bei gesperrtem Bildschirm starten darf |
| Akku nicht einschränken | sonst beendet Samsung die App nach einiger Zeit |
| Claude-App gefunden | Claude muss installiert sein |
| Bedienungshilfe (optional) | tippt automatisch auf den Sprachmodus-Knopf in Claude |

4. Tippe auf **Einschalten**.

### Zusätzlich bei Samsung (wichtig)

Gehe zu **Einstellungen → Akku → Hintergrundnutzungslimits → Nie in Standby versetzte Apps** und füge dort **Hey Claude** hinzu. Sonst stoppt One UI die Erkennung nach einer Weile.

## Direkt im Sprachchat landen

Unter **„Wie soll Claude starten?“** gibt es mehrere Methoden. Tippe jeweils auf **„Testen“** und nimm die, bei der Claude direkt im Sprachchat startet:

- **Sprachassistent / Assistent / Sprachbefehl:** Claude wird so aufgerufen wie über die Seitentaste. Da Claude bei dir schon digitaler Assistent ist, ist das der wahrscheinlichste Weg direkt in den Sprachmodus.
- **Claude-App normal öffnen:** Fallback.

Wenn Claude trotzdem nur im normalen Chat aufgeht, schalte die **Bedienungshilfe** ein (Einstellungen → Bedienungshilfen → Installierte Apps → Hey Claude). Sie tippt nach „Hey Claude“ automatisch auf den Sprachmodus-Knopf. Dafür sucht sie nach dessen Beschriftung, die du in der App anpassen kannst (Standard: „Sprachmodus, Voice mode, Start voice, Sprache, Voice“). Die Bedienungshilfe beobachtet nur die Claude-App und ist nur 8 Sekunden nach dem Aktivierungswort aktiv.

## Tipps

- Sprich „Hey Claude“ **englisch** aus („Hej Klood“) und mach danach eine kurze Pause.
- Wenn es zu oft oder zu selten reagiert, stelle die **Empfindlichkeit** auf „Streng“ oder „Locker“.
- Nach dem Auslösen gibt die App das Mikrofon frei, damit Claude es nutzen kann (einstellbar, Standard 15 s).
- **Nach einem Neustart** des Handys erlaubt Android den Mikrofon-Dienst erst, wenn du die App einmal öffnest. Es erscheint eine Benachrichtigung „Hey Claude ist pausiert“: einmal antippen, fertig.
- In den **Schnelleinstellungen** (zweimal von oben wischen → Stift-Symbol) kannst du die Kachel „Hey Claude“ zum schnellen Ein- und Ausschalten hinzufügen.
- Akku: Die Erkennung braucht etwas Strom, weil das Mikrofon ständig mithört. Auf dem S22 sind das erfahrungsgemäß wenige Prozent pro Tag.

## Selbst bauen

```bash
cd hey-claude
echo "sdk.dir=/pfad/zum/android-sdk" > local.properties
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

Oder das Projekt in Android Studio öffnen und auf ▶ klicken.

### Aufbau

```
app/src/main/java/de/heyclaude/
  WakeWordService.kt   Vordergrund-Dienst: Mikrofon → Vosk → „Hey Claude“ erkannt → Claude öffnen
  WakeWord.kt          Auswertung der Erkennung (Grammatik + Konfidenz-Schwelle)
  LaunchActivity.kt    unsichtbar: Bildschirm an, entsperren, Claude starten
  ClaudeLauncher.kt    Startmethoden (VOICE_ASSIST, ASSIST, VOICE_COMMAND, App)
  VoiceButtonService.kt  optionale Bedienungshilfe: tippt den Sprachmodus-Knopf an
  MainActivity.kt      Einrichtung und Einstellungen
  SmallServices.kt     Neustart-Hinweis und Schnelleinstellungs-Kachel
```

Sprachmodell: Vosk *small en-us 0.15* (Apache 2.0), über Maven `com.alphacephei:vosk-model-en:0.3.38`.
