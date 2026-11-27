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

### On a TV (no computer, no USB debugging)
1. On the Android TV / Google TV device, install **Downloader** (by AFTVnews) from the Play Store.
2. Allow it to install apps: **Settings → Apps → Security & restrictions** (on some devices
   **Device Preferences → Security**) → **Unknown sources** → turn on **Downloader**.
3. Open Downloader and enter the APK link from the
   [latest release](https://github.com/ribinroy/lumen-TV-releases/releases/latest) (`lumentv-<version>.apk`).
   Tip: make a short link (e.g. bit.ly) first — much easier to type with a remote.
4. Install, then open LumenTV.
5. Press **Home** and choose **LumenTV** as the home app. If LumenPlay is installed and signed in,
   LumenTV picks up its servers automatically — no second setup.

> **Google TV note:** Google TV devices (e.g. Chromecast with Google TV) don't let you switch the
> launcher without adb. LumenTV still runs there as a normal app.

**Other ways**
- **Send Files to TV** (Play Store) on your phone and the TV: send the APK over Wi-Fi, open it on the TV.
- **USB stick**: copy the APK, plug it into the TV device and open it with a file manager
  (e.g. File Commander, X-plore).
- **From a computer**: `adb install lumentv-<version>.apk`.

**Updates** install from inside the app: **Settings → About → Check for updates**.

Requires Android TV 9+.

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
