<p align="center">
  <a href="README.md">简体中文</a> | <a href="README.en.md">English</a>
</p>

# KamiSpeed

Open-source no-root Android game speeder supporting **0.1x – 50.0x** real-time speed control and **0x Pause** on Android 11 – 16.

<p align="center">
  <img src="assets/screenshot-v1.0.png" width="320" alt="KamiSpeed screenshot">
</p>

## Features

- **No-Root Isolated Container**: Games run inside an isolated `:guest` sandbox process without modifying the system, compatible with major channel login SDKs.
- **0.1x – 50.0x Speed & 0x Pause**: Continuous time axis without backwards jumps, with Native / Native+Java / Native+H5 modes and automatic ABI alignment for phones and emulators.
- **Per-Game Profiles & Save Backups**: Saves default speed, auto-enable, engine mode, and basic spoofing per game, plus one-tap ZIP backup and restore for sandbox data.
- **Upgraded Floating Overlay**: Segmented slider, quick pause, customizable preset chips, anti-touch lock, auto-fading edge ball, volume-key shortcuts, and persistent position/state memory.
- **Modern Material 3 UI**: Light/dark/accent themes, English & Simplified Chinese, first-run permission checklist with OEM keep-alive tips, and engine diagnostics.

## Download

- **Homepage**: [https://mimikami.github.io/KamiSpeed/](https://mimikami.github.io/KamiSpeed/)
- **Releases**: [GitHub Releases](https://github.com/Mimikami/KamiSpeed/releases)

## Quick Start

1. Install the APK and grant overlay, notification, and battery optimization permissions via the checklist card.
2. Tap "+ Add" to add games to the hub, and optionally tap the gear icon to configure per-game defaults.
3. Tap "Launch" to start the game. The floating panel opens expanded on first run and remembers its position and collapsed/expanded state.
4. Adjust speed live using the slider, preset chips, pause button, or volume keys.

## Build

Requirements: JDK 17, Android SDK (API 35), NDK 27, CMake 3.22.1.

```bash
./gradlew :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`.

## License

[GPL-3.0](LICENSE) — you must retain the copyright and author attribution when using, modifying or distributing the source; derivative works must be released under the same license. Copyright © 2026 Mimikami.
