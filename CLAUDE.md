# LumenTV — Premium Android TV Dashboard/Launcher

A clean, Apple-TV-style custom launcher for Ribin's **waipu.tv stick**, replacing the
Projectivity launcher. Shows a featured hero, a Continue Watching poster rail from
Plex/Jellyfin, and a bottom app dock.

## Status
- **Phase:** Built & running on the stick (Compose-for-TV app under `app/`).
- Dashboard: hero + Continue Watching rail + glass app dock + weather bg + ambient glow, all live on device.
- Integrated: Plex/Jellyfin clients + in-app Setup, SettingsActivity (toggles + app hide/reorder via UiPrefs), real `loadContinueWatching`, clickable launching, press-and-hold dock edit mode, empty-state "Connect a server" card, Back-as-no-op, system 12/24h clock, WiFi status, poster shimmer.
- Weather picked: droplets-on-glass rain, softened snow, dim clean sunburst sun. Real weather via Open-Meteo.
- `DEMO_WEATHER`/`SUN_VARIANT` consts in code for testing.
- **Default launcher:** LumenTV IS now the default HOME (`cmd package set-home-activity com.ribin.lumentv/.MainActivity`); Projectivy (`com.spocky.projengmenu`) uninstalled. Fallbacks remain: `de.exaring.waipu`, `com.android.tv.settings`.
- **Not yet:** higher-res app icon; real-remote verification of long-press dock edit mode; Palette color extracted from network posters.
- Debug buildType is **non-debuggable** (faster cold start via AOT/profiles; same debug key, so `install -r` still upgrades in place). Flip `isDebuggable` back temporarily to attach a debugger. Startup markers: `adb logcat -s LumenStartup`.
- Release: R8 minify + shrinkResources (~3 MB). Signing from env (CI) or untracked `app/keystore/signing.properties`. CI publishes `lumentv-<ver>.apk` as a Release in this public repo `ribinroy/lumen-TV` (and, during the transition, `lumen-TV-releases`, which builds ≤0.6.2 read); the in-app updater (Settings → About) reads `lumen-TV`. A debug-signed stick can't take release-signed updates in place.
- Build: `JAVA_HOME=/opt/homebrew/opt/openjdk@17 ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:assembleDebug`; install `adb -s <stick-ip>:5555 install -r -g ...`.

## Design decisions (locked)
- **Name:** LumenTV · **package:** `com.ribin.lumentv`
- **Aesthetic:** Apple-TV-clean — near-black, cinematic, minimal text, titles surface on focus
- **Layout:** left featured title · right vertical Continue Watching poster rail (gold focus ring) · bottom glass app dock (apps grouped, all-apps + settings split off) · logo top-left, clock top-right
- **Brand mark:** Ribin's logo (R/arrow) from https://ribinroy.com/favicon.png (32×32, white glyph; want higher-res later)
- **Content:** Continue Watching only (Recently Added dropped for simplicity)
- **Backends:** Plex + Jellyfin, via in-app setup screen (no hardcoded creds)
- **Install mode:** Default LEANBACK launcher (replaces Projectivity as Home)

## Target device (waipu.tv stick)
- **Model:** waipu tv stick · SEI Robotics · codename `SEI700WP`
- **Android:** 11 (API 30) · ~2 GB RAM · ADB serial `<stick-serial>`
- **ADB:** network only, `adb connect <stick-ip>:5555` (USB debugging enabled, host authorized & persisted). No "Wireless debugging" menu — classic ADB-over-TCP on 5555.
- Note: `<other-device>` (<other-device-ip>) is a *different* device (wireless ADB) — not the stick.

## Toolchain (this Mac, no sudo)
- **JDK:** `brew install openjdk@17` → `JAVA_HOME=/opt/homebrew/opt/openjdk@17`
- **Android SDK:** `~/Library/Android/sdk`, cmdline-tools at `cmdline-tools/latest/`
- **adb:** installed via `brew install --cask android-platform-tools`
- **Still TODO for dev:** accept SDK licenses + install `platform-tools`, `platforms;android-34`, `build-tools;34.0.0`
- **Render mock:** headless Google Chrome `--screenshot`, window 1920×1080

## Planned build order
1. Finish SDK setup (licenses + packages)
2. Scaffold Gradle + Compose-for-TV project, LEANBACK manifest
3. Skeleton APK → install to stick → verify it runs as Home
4. UI from mock (hero, poster rail, focus nav)
5. App selector via PackageManager (LEANBACK_LAUNCHER intent)
6. Plex + Jellyfin clients + in-app setup + Continue Watching + poster art
7. Polish + set as default launcher

## Conventions
- Commits co-authored; keep mock PNG in sync with HTML (re-render after edits).
