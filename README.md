# LumenTV

**A calm, cinematic home screen for Android TV.** Everything you're watching on Plex, Jellyfin
and Emby in one masonry, what's new on your servers up front, the weather at a glance, and your
apps in a quiet dock that wakes up when you reach for it.

![LumenTV demo](docs/demo/lumentv-demo.webp)

<sub>27-second tour, shown in demo mode (made-up titles and artwork). With music: [lumentv-demo.mp4](docs/demo/lumentv-demo.mp4).</sub>

## Highlights

- **One masonry for everything you're watching**: Continue Watching from Plex and Jellyfin (and Emby via LumenPlay), the same title on several servers shown once. The first title spans two columns; focus zooms, and the room glows in the artwork's colour.
- **New on your servers**: titles added in the last two weeks lead Home with a *New* tag.
- **LumenPlay inside**: with [LumenPlay](https://github.com/ribinroy/lumenPlay) installed, Home shows LumenPlay's own lists and its resume points, titles open straight in it, and servers signed in there are picked up here. No LumenPlay yet? *Settings → Media → Get LumenPlay* installs it.
- **Weather at a glance**: now, feels-like and the next 24 hours across the top, with gentle animated rain, snow, sun or stars behind.
- **A quiet dock**: your apps in a greyscale side bar that magnifies, macOS-Dock style, when you move into it. Hide and reorder in Settings.
- **Made for the remote**: two-pane Settings, Plex PIN and Jellyfin Quick Connect sign-in, switch a server off or remove it, screensaver and sleep timers.
- **Light on the device**: background animation pauses while you navigate, and the screen redraws only what changes. In-app **updater** under *Settings → About*.

## Install

### On a TV (no computer, no USB debugging)
1. On the Android TV / Google TV device, install **Downloader** (by AFTVnews) from the Play Store.
2. Allow it to install apps: **Settings → Apps → Security & restrictions** (on some devices
   **Device Preferences → Security**) → **Unknown sources** → turn on **Downloader**.
3. Open Downloader and enter the APK link from the
   [latest release](https://github.com/ribinroy/lumen-TV/releases/latest) (`lumentv-<version>.apk`).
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

Kotlin · Jetpack Compose for TV · OkHttp · Coil.

## Credits

Designed and built by **Ribin Roy** — [ribinroy.com](https://ribinroy.com) · [github.com/ribinroy](https://github.com/ribinroy).
