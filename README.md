# Baby, Mucke!

**🌐 Sprache / Language:** [English](README.md) · [Deutsch](README.de.md)

![Baby, Mucke!](icons/social-baby-mucke-en.png)

Baby, Mucke! plays internet radio on iPhone and Android. Tap a station to listen, see live titles when the station provides them, and look up a track from your listening history in Apple Music or Spotify. It is the mobile sibling of the desktop app [Mucke, Baby!](https://github.com/DanielMuellerIR/mucke_baby).

<p align="center"><img src="icons/screenshot-iphone-en.png" width="300" alt="Station list on the left, play history on the right, player bar at the bottom"></p>

## Features

- Tap a station to start playback. Background audio works with lock-screen and remote controls.
- Live titles come from the station’s ICY metadata, the title information sent alongside the audio. The reader uses the declared encoding when it recognizes it, then tries UTF-8, Windows-1251 or Shift-JIS heuristics, and finally Latin-1.
- **Play history** with start/end time per track and station, newest at the bottom; delete entries by age (older than 1 day / 3 days / 1 week / 1 month) or clear all.
- Open a search for the selected track on Apple Music or Spotify.
- **Manage stations** — add, edit, delete, plus JSON import / export; ships with a curated starter list.
- **Light and dark Black MIDI interface** — choose either appearance in Settings or follow the system appearance automatically.
- Playlist resolution for `.pls` / `.m3u` / `.asx` / `.xspf`.
- **UI in German and English** (follows the system language).

> Playback uses AVFoundation on iPhone and Media3 on Android. MP3, AAC, Ogg/Opus and Ogg/Vorbis were successfully tested on a physical iPhone. Ogg streams usually lack live titles on iPhone. Android can also display titles from Vorbis comments and timed ID3 metadata when the decoder exposes them.

## Android 8 and later

Download the signed APK from [GitHub Releases](https://github.com/DanielMuellerIR/baby_mucke/releases/latest) and open it on your device. If Android prompts you, allow your file manager to install apps and revoke that permission afterwards. Install updates over the existing app to keep your stations and history.

The app remembers your last station and waits for you to start playback. Switch between stations and history using the tabs when space is limited or the text size is large. Wider screens show both lists side by side. Tap the pencil to add, edit, import or export stations. Confirming an import replaces the list. Export your stations as JSON before uninstalling.

### Build and test for Android

Install a JDK (tested with 21) and the Android SDK Command-line Tools. Set `JAVA_HOME` and `ANDROID_HOME`. The Gradle wrapper downloads Gradle. Android Studio is optional.

```bash
sdkmanager "platforms;android-36" "build-tools;35.0.0" "platform-tools"
./build.sh --android
(cd android && ./gradlew testDebugUnitTest lintDebug)
(cd android && ./gradlew connectedDebugAndroidTest)  # emulator or device
```

The release build produces an unsigned APK. On a Mac with Swift, the following script signs and verifies it for free using [apksigner](https://developer.android.com/tools/apksigner). Choose an output file that does not exist yet.

```bash
scripts/sign-android.swift android/app/build/outputs/apk/release/app-release-unsigned.apk Baby-Mucke.apk
adb install -r Baby-Mucke.apk
```

Only for a **new, independent installation**, add `--create-key` before the two paths once. The private key resides in the local macOS login keychain under `Baby, Mucke! Android Signing`. Back up the keychain securely using encryption and use the same key for updates. Automatic access trusts the Swift interpreter, including other local Swift scripts. Debug builds have a separate application ID.

## Build and run on iPhone

Use macOS with Xcode 16 or later. The app runs on iOS 17 and later. Install an iOS Simulator runtime to run the app or tests in the simulator.

```bash
./build.sh                                            # unsigned Release build for iPhone hardware; last line = path to the .app
./build.sh --simulator                                # same for the iOS Simulator
./scripts/build-simulator.sh                          # Debug build for the iOS Simulator (no code signing)
./scripts/run-tests.sh                                # run the unit tests (auto-selects a simulator)
```

To install in a booted simulator, use the app path returned by the Release build:

```bash
./build.sh --simulator
xcrun simctl install booted build/DerivedData/Build/Products/Release-iphonesimulator/BabyMucke.app
xcrun simctl launch booted de.babymucke.BabyMucke
```

If you set `DERIVED_DATA`, use the path printed on the last line of the build instead.

To install on an iPhone, pair it with the Mac, enable Developer Mode and configure an Apple development team that can sign the app. Set `DEVELOPMENT_TEAM` in your environment or in the local `.env` file to override the team in the Xcode project.

```bash
./scripts/build-device.sh
```

The script selects the device automatically when exactly one is connected. With multiple devices, set `IOS_DEVICE` to the target’s name or UDID. The unsigned device build from `./build.sh` is for checking compilation.

## Data

[Privacy information](PRIVACY.md#privacy) · [Legal notice](https://dm0.de/impressum.html)

Android stores stations as JSON and history in a local SQLite database. On iPhone both live in JSON files inside the app sandbox.

```
.../Library/Application Support/BabyMucke/stations.json
.../Library/Application Support/BabyMucke/verlauf.json
```

On first launch the station list is seeded from the bundled `BabyMucke/Resources/seed-stations.json`.

Playback and playlist resolution connect to the selected station. HTTP-only stations transmit data without encryption. Android reads ICY titles from the audio stream. The iPhone app uses a separate connection to the resolved stream URL for live titles. A music search sends the selected track text to Apple Music or Spotify when you open the link. Stations and history are stored locally.

## Third-party components and license

Android uses Kotlin, Jetpack Compose, AndroidX Media3 and OkHttp. The iPhone app uses SwiftUI and AVFoundation. The app uses system fonts and bundles the app’s icon, Black MIDI background and starter list of station names and stream URLs. Audio is streamed from broadcasters.

The project is licensed under [MIT](LICENSE). The [Android dependency list](android/THIRD_PARTY.md) covers libraries, versions and licenses.

[Change history](CHANGELOG.md)
