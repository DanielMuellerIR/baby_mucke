#!/usr/bin/env bash
# build.sh — Release-Build der mobilen App „Baby, Mucke!" ohne Signatur.
#
# Aufruf:
#   ./build.sh               # Release fuer iPhone-Hardware (arm64)
#   ./build.sh --simulator   # Release fuer den iOS-Simulator
#   ./build.sh --android     # Android-Release-APK
#
# Die letzte stdout-Zeile nennt den Pfad zur App oder APK. iOS legt das
# xcodebuild-Protokoll in build/build.log ab. Zur Installation auf einem
# iPhone scripts/build-device.sh verwenden. Android benoetigt vor der
# Installation eine Signatur, siehe README.de.md.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

if [[ $# == 1 && "$1" == --android ]]; then
    cd android
    ./gradlew :app:assembleRelease
    printf '%s\n' "$PWD/app/build/outputs/apk/release/app-release-unsigned.apk"
    exit 0
fi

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
            sed -n '2,12p' "$0" | sed 's/^# \{0,1\}//'
            exit 0
            ;;
        *)
            echo "FEHLER: Unbekannte Option: $arg (erlaubt: --simulator oder --android)" >&2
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
