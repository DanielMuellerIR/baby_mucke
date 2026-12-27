# Baby, Mucke!

**🌐 Sprache / Language:** [English](README.md) · [Deutsch](README.de.md)

![Baby, Mucke!](icons/social-baby-mucke-en.png)

Baby, Mucke! plays internet radio on the iPhone. Tap a station to listen, see live titles when the station provides them, and look up a track from your listening history in Apple Music or Spotify. It is the iPhone sibling of the desktop app [Mucke, Baby!](https://github.com/DanielMuellerIR/mucke_baby).

<p align="center"><img src="icons/screenshot-iphone-en.png" width="300" alt="Station list on the left, play history on the right, player bar at the bottom"></p>

## Features

- Tap a station to start playback. Background audio works with lock-screen and remote controls.
- Live titles come from the station’s ICY metadata, the title information sent alongside the audio. The reader uses the declared encoding when it recognizes it, then tries UTF-8, Windows-1251 or Shift-JIS heuristics, and finally Latin-1.
- **Play history** with start/end time per track and station, newest at the bottom; delete entries by age (older than 1 day / 3 days / 1 week / 1 month) or clear all.
- Open a search for the selected track on Apple Music or Spotify.
- **Manage stations** — add, edit, delete, plus JSON import / export; ships with a curated starter list.
- **Light and dark Black MIDI interface** — choose either appearance in Settings or follow the iPhone system appearance automatically.
- Playlist resolution for `.pls` / `.m3u` / `.asx` / `.xspf`.
- **UI in German and English** (follows the system language).

> Playback uses Apple's AVFoundation. MP3, AAC, Ogg/Opus and Ogg/Vorbis were successfully tested on a physical iPhone. Ogg streams currently lack live titles because they do not provide ICY metadata blocks.

## Build and run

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

The script selects the device automatically when exactly one is connected. With multiple devices, set `IOS_DEVICE` to the target’s name or UDID. Without a unique target it builds the signed app and prints a manual install command. Use the unsigned device build from `./build.sh` to check compilation.

## Data

Stations and history live in editable JSON inside the app sandbox:

```
.../Library/Application Support/BabyMucke/stations.json
.../Library/Application Support/BabyMucke/verlauf.json
```

On first launch the station list is seeded from the bundled `BabyMucke/Resources/seed-stations.json`.

Playback and playlist resolution connect to the selected station. The app reads live titles over a separate connection to the resolved stream URL. A music search sends the selected track text to Apple Music or Spotify when you open the link. Stations and history are stored locally.

## Third-party components and license

Playback uses Apple’s AVFoundation. The app uses system fonts and bundles the app’s icon, Black MIDI background and starter list of station names and stream URLs. Audio is streamed from broadcasters.

The project is licensed under [MIT](LICENSE).

[Change history](CHANGELOG.md)
