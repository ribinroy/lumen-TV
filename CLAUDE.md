# LumenTV — Premium Android TV Dashboard/Launcher

A clean, Apple-TV-style custom launcher for Ribin's **waipu.tv stick**, replacing the
Projectivity launcher. Shows a featured hero, a Continue Watching poster rail from
Plex/Jellyfin, and a bottom app dock.

## Status
- **Phase:** Design / mock iteration (NOT yet in development)
- Mock is in `mock/dashboard.html` → rendered to `mock/dashboard.png` via headless Chrome.
- User reviewing mock; more tweaks pending before dev starts.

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
