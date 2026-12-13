# Werkstatt-Idle – Android-App

Das Spiel aus `../werkstatt-idle` (Ordner `dist/app`) läuft in einer WebView, Käufe über Google Play Billing 8.

Bauen:
1. `cd ../werkstatt-idle && node tools/build.js`
2. `gradle assembleRelease bundleRelease` (Gradle 8.14, Android SDK 36)
   – braucht `keystore.properties` + `upload.jks` (nicht im Git, sicher aufbewahren!)

Ergebnis: `app/build/outputs/bundle/release/app-release.aab` (für Google Play) und `.../apk/release/app-release.apk`.

Produkte in der Play Console (Monetarisieren → In-App-Produkte), IDs genau so:
| Produkt-ID | Preis | Art |
|---|---|---|
| diamonds_100 | 0,99 € | verbrauchbar |
| diamonds_550 | 4,99 € | verbrauchbar |
| diamonds_1200 | 9,99 € | verbrauchbar |
| diamonds_2500 | 19,99 € | verbrauchbar |
| starter_pack | 2,99 € | einmalig |

Für jede neue Version `versionCode` in `app/build.gradle.kts` um 1 erhöhen.
