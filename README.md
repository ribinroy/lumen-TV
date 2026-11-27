# LumenTV

**A premium, Apple-TV-style home screen for Android TV.** A dark-glass, cinematic launcher built
for the waipu.tv stick: your Plex and Jellyfin Continue Watching up front, your apps in a glass dock,
and live weather in the background.

![Home](docs/screenshots/home.jpg)

## Highlights

- **Continue Watching** from Plex and Jellyfin in one carousel — landscape cards, focus zoom, ambient colour from the focused poster, and a calm navigation chime.
- **Open in LumenPlay**: cards resume the exact title in [LumenPlay](https://github.com/ribinroy/lumen-play-releases)
  (or the Plex / Jellyfin app, if you prefer).
- **Easy link**: servers you signed in to in LumenPlay are picked up automatically — no second setup.
- **Glass app dock** with hide / reorder, and Settings built into the dock.
- **Clock, greeting and live weather** (Open-Meteo) with animated rain, snow and sun.
- **Sleep timer** that powers off the device and TV after idle time.
- In-app **updater** (Settings → About).

## Screenshots

| | |
|---|---|
| ![Settings](docs/screenshots/settings-link.jpg) Connected via LumenPlay · open titles in LumenPlay | ![About](docs/screenshots/about.jpg) About — updates and credits |

## Install

Download the latest `lumentv-<version>.apk` from
[ribinroy/lumen-TV-releases](https://github.com/ribinroy/lumen-TV-releases/releases), install it
(`adb install lumentv-<version>.apk`) and choose LumenTV as the home app when Android asks.

## Privacy & security

- Server tokens are encrypted with the Android Keystore and sent only as headers, never in URLs or logs.
- Plain HTTP only to servers on your local network.
- The LumenPlay link only trusts a LumenPlay build signed with the pinned release certificate.

## Building

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:assembleDebug
```

Kotlin · Jetpack Compose for TV · OkHttp · Coil. `mock/` holds the original HTML design mock.

## Credits

Designed and built by **Ribin Roy** — [ribinroy.com](https://ribinroy.com) · [github.com/ribinroy](https://github.com/ribinroy).
