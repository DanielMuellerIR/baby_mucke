# Baby, Mucke!

**🌐 Sprache / Language:** [English](README.md) · [Deutsch](README.de.md)

![Baby, Mucke!](icons/social-baby-mucke.png)

Ein nativer iPhone-Internetradio-Player (SwiftUI + AVPlayer): Sender antippen und sofort hören, den laufenden Titel sehen, einen Verlauf führen und Songs mit einem Tipp bei Apple Music oder Spotify finden. Baby, Mucke! ist der iPhone-Ableger der macOS-App [Mucke, Baby!](https://github.com/DanielMuellerIR/mucke_baby).

<p align="center"><img src="icons/screenshot-iphone-de.png" width="300" alt="Senderliste links, Verlauf rechts, Playerleiste unten"></p>

## Funktionen

- **Sender antippen startet sofort.** Hintergrund-Audio mit Sperrbildschirm- und Fernbedienungs-Steuerung.
- **Live-Titel** (Interpret / Titel) über einen eingebauten ICY-Metadaten-Leser, mit korrekter Dekodierung von Nicht-UTF-8-Sendern (UTF-8 → Windows-1251 / Shift-JIS → Latin-1).
- **Verlauf** mit Start-/Endzeit je Titel und Sender, neueste Einträge unten; Einträge nach Alter löschen (älter als 1 Tag / 3 Tage / 1 Woche / 1 Monat) oder alles.
- **Ein-Tipp-Suche** für den ausgewählten Titel bei Apple Music / Spotify.
- **Sender verwalten** — anlegen, bearbeiten, löschen, plus JSON-Import / -Export; eine kuratierte Startliste ist enthalten.
- **Helle und dunkle Black-MIDI-Oberfläche** — in den Einstellungen fest wählbar oder automatisch passend zur iPhone-Systemdarstellung.
- Playlist-Auflösung für `.pls` / `.m3u` / `.asx` / `.xspf`.
- **Oberfläche auf Deutsch und Englisch** (folgt der Systemsprache).

> Die Wiedergabe nutzt Apples AVFoundation. Auf einem echten iPhone wurden MP3, AAC, Ogg/Opus und Ogg/Vorbis erfolgreich getestet. Bei Ogg-Streams fehlt derzeit der Live-Titel, weil dieser nicht als ICY-Metadatenblock geliefert wird.

## Bauen & starten (Kommandozeile / headless-tauglich)

Der gesamte Ablauf ist skriptbar — praktisch für Automatisierung und KI-Agenten. Benötigt macOS mit installiertem Xcode.

```bash
./build.sh                                            # Release-Build für iPhone-Hardware, unsigniert; letzte Zeile = Pfad zur .app
./build.sh --simulator                                # dasselbe für den iOS-Simulator
./scripts/build-simulator.sh                          # Debug-Build für den iOS-Simulator (ohne Code-Signing)
./scripts/run-tests.sh                                # Unit-Tests im iOS-Simulator (wählt Simulator automatisch)
```

`build.sh` ist der einheitliche Einstieg aller eigenen Projekte. Ein `install.sh` und ein `release.sh` gibt es hier bewusst nicht: Als iOS-App lässt sich Baby, Mucke! weder nach `/Applications` installieren noch als notarisiertes DMG verteilen; aufs iPhone kommt sie über `scripts/build-device.sh`.

In einem laufenden Simulator installieren und starten:

```bash
xcrun simctl install booted "$(find ~/Library/Developer/Xcode/DerivedData -name BabyMucke.app -path '*Debug-iphonesimulator*' | head -1)"
xcrun simctl launch booted de.babymucke.BabyMucke
```

Auf einem echten iPhone (signiert). Die Apple-Team-ID ist im Xcode-Projekt hinterlegt:

```bash
./scripts/build-device.sh                             # baut, signiert und installiert per `xcrun devicectl`
```

Das Geräte-Skript erkennt das angeschlossene iPhone automatisch (oder `IOS_DEVICE="<Name|UDID>"` setzen). Der erste Lauf benötigt ein gekoppeltes/vertrautes Gerät und aktivierten Entwicklermodus.

## Daten

Sender und Verlauf liegen als editierbares JSON in der App-Sandbox:

```
.../Library/Application Support/BabyMucke/stations.json
.../Library/Application Support/BabyMucke/verlauf.json
```

Beim ersten Start wird die Senderliste aus der gebündelten `BabyMucke/Resources/seed-stations.json` befüllt.

## Fremdbestandteile & Lizenz

- **Keine Fremdbibliotheken** eingebettet — die Wiedergabe nutzt Apples **AVFoundation**.
- Die mitgelieferte **Senderliste** enthält nur öffentlich bekannte Stream-Adressen (reine Sachinformation, kein urheberrechtlich geschützter Inhalt); die Streams selbst gehören den jeweiligen Sendern.
- Das App-Icon wurde lokal erzeugt; die Oberfläche nutzt Systemschriften (nicht mitgeliefert).

**Lizenz:** [MIT](LICENSE).

## Voraussetzungen

iOS **17+**. Build mit Xcode 16+ auf macOS (der Simulator-Build funktioniert auch mit den Command Line Tools).

---

*Status: privates Projekt. iPhone-Ableger der macOS-App [Mucke, Baby!](https://github.com/DanielMuellerIR/mucke_baby).*
