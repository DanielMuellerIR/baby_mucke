# Baby, Mucke!

**🌐 Sprache / Language:** [English](README.md) · [Deutsch](README.de.md)

![Baby, Mucke!](icons/social-baby-mucke.png)

Baby, Mucke! spielt Internetradio auf dem iPhone und auf Android-Geräten. Tippe auf einen Sender, um ihn zu hören. Liefert er Live-Titel, kannst du sie im Verlauf wiederfinden und bei Apple Music oder Spotify suchen. Die Desktop-App heißt [Mucke, Baby!](https://github.com/DanielMuellerIR/mucke_baby).

<p align="center"><img src="icons/screenshot-iphone-de.png" width="300" alt="Senderliste links, Verlauf rechts, Playerleiste unten"></p>

## Funktionen

- Tippe zum Abspielen auf einen Sender. Die Wiedergabe läuft im Hintergrund und lässt sich über den Sperrbildschirm oder die Fernbedienung steuern.
- Live-Titel stammen aus den ICY-Metadaten, die der Sender zusammen mit dem Audio liefert. Die App versucht zuerst die deklarierte Zeichenkodierung, dann UTF-8, Windows-1251 oder Shift-JIS nach Heuristik und zuletzt Latin-1.
- **Verlauf** mit Start-/Endzeit je Titel und Sender, neueste Einträge unten; Einträge nach Alter löschen (älter als 1 Tag / 3 Tage / 1 Woche / 1 Monat) oder alles.
- Öffne eine Suche nach dem ausgewählten Titel bei Apple Music oder Spotify.
- **Sender verwalten** — anlegen, bearbeiten, löschen, plus JSON-Import / -Export; eine kuratierte Startliste ist enthalten.
- **Helle und dunkle Black-MIDI-Oberfläche** — in den Einstellungen fest wählbar oder automatisch passend zur Systemdarstellung.
- Playlist-Auflösung für `.pls` / `.m3u` / `.asx` / `.xspf`.
- **Oberfläche auf Deutsch und Englisch** (folgt der Systemsprache).

> Auf dem iPhone nutzt die App Apples AVFoundation. Android spielt mit Media3. Auf einem echten iPhone wurden MP3, AAC, Ogg/Opus und Ogg/Vorbis erfolgreich getestet. Auf dem iPhone fehlen bei Ogg-Streams meist die Live-Titel. Android kann zusätzlich Titel aus Vorbis-Kommentaren und zeitgesteuerten ID3-Daten anzeigen, wenn der Decoder sie liefert.

## Android ab Version 8

Lade die signierte APK aus den [GitHub-Releases](https://github.com/DanielMuellerIR/baby_mucke/releases/latest) und öffne sie auf dem Gerät. Wenn Android nachfragt, erlaube der verwendeten Dateien-App die Installation und entziehe ihr die Erlaubnis danach wieder. Installiere Updates über die bestehende App, damit Sender und Verlauf erhalten bleiben.

Die App merkt sich den letzten Sender und wartet beim Start auf deine Wiedergabeaktion. Bei wenig Platz oder großer Schrift wechselst du oben zwischen Sendern und Verlauf. Auf breiteren Displays siehst du beide nebeneinander. Über den Stift kannst du Sender bearbeiten, anlegen und als JSON übertragen. Ein bestätigter Import ersetzt die Liste. Exportiere sie vor einer Deinstallation.

### Android bauen und testen

Du brauchst ein JDK (getestet mit 21), die Android SDK Command-line Tools und die Variablen `JAVA_HOME` und `ANDROID_HOME`. Der Gradle Wrapper lädt Gradle. Android Studio ist optional.

```bash
sdkmanager "platforms;android-36" "build-tools;35.0.0" "platform-tools"
./build.sh --android
(cd android && ./gradlew testDebugUnitTest lintDebug)
(cd android && ./gradlew connectedDebugAndroidTest)  # Emulator oder Gerät
```

Der Release-Build liefert eine unsignierte APK. Auf einem Mac mit Swift signiert und prüft das folgende Skript sie kostenlos mit [apksigner](https://developer.android.com/tools/apksigner). Es erwartet eine neue Ausgabedatei.

```bash
scripts/sign-android.swift android/app/build/outputs/apk/release/app-release-unsigned.apk Baby-Mucke.apk
adb install -r Baby-Mucke.apk
```

Nur für eine **neue, unabhängige Installation** einmalig `--create-key` vor die beiden Pfade setzen. Der private Schlüssel liegt im lokalen macOS-Anmeldeschlüsselbund unter `Baby, Mucke! Android Signing`. Für Updates denselben Schlüssel verwenden und den Schlüsselbund verschlüsselt sichern. Bei automatischer Freigabe gilt das Vertrauen für den Swift-Interpreter, also auch für andere lokale Swift-Skripte. Debug-Builds haben eine eigene App-ID.

## iPhone bauen und starten

Zum Bauen brauchst du macOS mit Xcode 16 oder neuer. Die App läuft ab iOS 17. Für den Simulator und die Tests installiere eine iOS-Simulator-Runtime.

```bash
./build.sh                                            # Release-Build für iPhone-Hardware, unsigniert; letzte Zeile = Pfad zur .app
./build.sh --simulator                                # dasselbe für den iOS-Simulator
./scripts/build-simulator.sh                          # Debug-Build für den iOS-Simulator (ohne Code-Signing)
./scripts/run-tests.sh                                # Unit-Tests im iOS-Simulator (wählt Simulator automatisch)
```

In einem laufenden Simulator kannst du die App aus dem Release-Build installieren:

```bash
./build.sh --simulator
xcrun simctl install booted build/DerivedData/Build/Products/Release-iphonesimulator/BabyMucke.app
xcrun simctl launch booted de.babymucke.BabyMucke
```

Wenn du `DERIVED_DATA` gesetzt hast, verwende den Pfad in der letzten Ausgabezeile des Builds.

Zum Installieren auf einem iPhone kopple es mit dem Mac, aktiviere den Entwicklermodus und richte ein Apple-Entwicklerteam ein, das die App signieren kann. Mit `DEVELOPMENT_TEAM` in der Umgebung oder der lokalen Datei `.env` kannst du das Team aus dem Xcode-Projekt überschreiben.

```bash
./scripts/build-device.sh
```

Das Skript wählt das Gerät automatisch, wenn genau eines verbunden ist. Bei mehreren Geräten gibst du den Namen oder die UDID mit `IOS_DEVICE` an. Der unsignierte Geräte-Build aus `./build.sh` prüft die Kompilierung.

## Daten

[Datenschutzhinweise](PRIVACY.md#datenschutz) · [Impressum](https://dm0.de/impressum.html)

Android speichert Sender als JSON und den Verlauf in einer lokalen SQLite-Datenbank. Auf dem iPhone liegen beide als JSON in der App-Sandbox.

```
.../Library/Application Support/BabyMucke/stations.json
.../Library/Application Support/BabyMucke/verlauf.json
```

Beim ersten Start wird die Senderliste aus der gebündelten `BabyMucke/Resources/seed-stations.json` befüllt.

Die App verbindet sich für die Wiedergabe und die Playlist-Auflösung mit dem gewählten Sender. Reine HTTP-Sender übertragen unverschlüsselt. Android liest ICY-Titel direkt aus dem Audiostream. Das iPhone öffnet dafür eine zweite Verbindung zur aufgelösten Stream-Adresse. Beim Öffnen eines Musiklinks erhält Apple Music oder Spotify den ausgewählten Titel als Suchbegriff. Sender und Verlauf bleiben lokal gespeichert.

## Fremdbestandteile und Lizenz

Unter Android kommen Kotlin, Jetpack Compose, AndroidX Media3 und OkHttp zum Einsatz, auf dem iPhone SwiftUI und AVFoundation. Die Oberfläche verwendet Systemschriften. Die App enthält das eigene Symbol, den Black-MIDI-Hintergrund und die Startliste mit Sendernamen und Stream-Adressen. Die Audiodaten kommen als Streams von den Sendern.

Für das Projekt gilt die [MIT-Lizenz](LICENSE). Die [Android-Paketliste](android/THIRD_PARTY.md) nennt Bibliotheken, Versionen und Lizenzen.

[Änderungen](CHANGELOG.md)
