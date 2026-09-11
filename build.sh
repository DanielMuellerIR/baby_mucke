#!/usr/bin/env bash
# build.sh — Release-Build der iOS-App „Baby, Mucke!" ohne Signatur.
#
# Einheitlicher Einstieg wie in allen eigenen Projekten (Regel vom 2026-09-11:
# build.sh liegt an der Repo-Wurzel). install.sh und release.sh fehlen hier
# absichtlich: Das ist eine iOS-App. Sie laesst sich nicht nach /Applications
# installieren und nicht als notarisiertes DMG verteilen. Aufs iPhone kommt sie
# per Sideload ueber scripts/build-device.sh, in den Simulator ueber
# scripts/build-simulator.sh.
#
# Aufruf:
#   ./build.sh               # Release fuer iPhone-Hardware (arm64), unsigniert
#   ./build.sh --simulator   # Release fuer den iOS-Simulator
#
# Was das Skript tut: xcodebuild mit Konfiguration Release, Code-Signing
# abgeschaltet (CODE_SIGNING_ALLOWED=NO). Dadurch braucht der Build weder
# Zertifikat noch Team noch Bereitstellungsprofil und laeuft auf jedem Mac mit
# Xcode. Das fertige Bundle ist folglich NICHT signiert und startet so auf
# keinem iPhone — es belegt nur, dass der Release-Stand kompiliert.
#
# Ausgabe: Das vollstaendige xcodebuild-Protokoll landet in build/build.log.
# Auf stdout steht als LETZTE Zeile der Pfad zum fertigen .app-Bundle, damit
# andere Skripte ihn mit `./build.sh | tail -1` abgreifen koennen.
# Exit 0 = gebaut; sonst der Exit-Code von xcodebuild.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"
# DEVELOPER_DIR nur fuer diesen Prozess setzen; die xcode-select-Einstellung
# des Macs bleibt unangetastet (wie in scripts/build-simulator.sh).
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"

DESTINATION='generic/platform=iOS'
PLATFORM_SUFFIX="iphoneos"
for arg in "$@"; do
    case "$arg" in
        --simulator)
            DESTINATION='generic/platform=iOS Simulator'
            PLATFORM_SUFFIX="iphonesimulator"
            ;;
        -h|--help)
            sed -n '2,24p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "FEHLER: Unbekannte Option: $arg (erlaubt: --simulator)" >&2
            exit 2
            ;;
    esac
done

DERIVED_DATA="${DERIVED_DATA:-$ROOT_DIR/build/DerivedData}"
LOG="${BUILD_LOG:-$ROOT_DIR/build/build.log}"
mkdir -p "$(dirname "$LOG")"

echo "==> Release-Build ($DESTINATION, unsigniert); Protokoll: $LOG"
# xcodebuild in ein Protokoll schreiben statt auf den Bildschirm: So bleibt
# stdout kurz, und die letzte Zeile ist verlaesslich der Ergebnispfad.
# Der Exit-Code wird von Hand gesichert, weil `set -e` sonst vor der
# Fehlerausgabe abbraeche.
set +e
xcodebuild build \
    -project "$ROOT_DIR/BabyMucke.xcodeproj" \
    -scheme BabyMucke \
    -configuration Release \
    -destination "$DESTINATION" \
    -derivedDataPath "$DERIVED_DATA" \
    CODE_SIGNING_ALLOWED=NO \
    >"$LOG" 2>&1
STATUS=$?
set -e

if [ "$STATUS" -ne 0 ]; then
    echo "FEHLER: xcodebuild endete mit Exit $STATUS. Fehlerzeilen:" >&2
    grep -E "error:|\*\* BUILD" "$LOG" | tail -30 >&2 || tail -30 "$LOG" >&2
    echo "Vollstaendiges Protokoll: $LOG" >&2
    exit "$STATUS"
fi

APP="$DERIVED_DATA/Build/Products/Release-$PLATFORM_SUFFIX/BabyMucke.app"
if [ ! -d "$APP" ]; then
    echo "FEHLER: xcodebuild meldete Erfolg, aber das Bundle fehlt: $APP" >&2
    exit 1
fi

VERSION="$(/usr/libexec/PlistBuddy -c 'Print :CFBundleShortVersionString' "$APP/Info.plist")"
echo "BUILD OK: Baby, Mucke! $VERSION (Release, $PLATFORM_SUFFIX, unsigniert)"
echo "$APP"
