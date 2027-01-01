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
- **0.7.0 adds:** weather cache with a stale mark; Settings › Wi-Fi (status + scan in-app, join/forget hand off to system); crash-loop safe mode (`CrashGuard`, plain-View `SafeModeScreen`); long-press app menu on dock icons (replaces direct long-press edit mode: menu › Move); Home-on-Home reset; "Open at startup" app (Settings › Device); now-playing pill + notification bell (`LumenNotificationListener`, needs notification access); Settings › Quick controls (Bluetooth, sound, sleep timer, power).
- **0.7.1 adds:** sleep-timer chip on Home (moon left of the clock, only while Power controls are on; `SleepChip.kt`); both DataStores reset a corrupt file instead of crash-looping (`corruptionHandler`).
- **0.7.2 adds:** Home offline: Left from the weather strip / empty page reaches the dock (empty page has a Try again / Open Settings button); last complete Home cached on disk (`MediaCache.kt`) and kept when a server fails (`HomeLoad.failed`); live network callback reloads media + weather the moment the connection improves (media retry 10 s doubling to 5 min); "Wi-Fi not connected" / "Connecting…" / "No internet" label by the Wi-Fi icon.
- **0.7.3 adds:** Jellyfin / Emby card images carry the server's image tag in the URL (`&tag=`), so a picture changed on the server replaces the cached one.
- **0.7.4 adds:** settings survive an unreadable file: both DataStores mirror every change to a backup (`PrefsBackup.kt`, AtomicFile) and restore from it instead of resetting; weather cache / last geo / last update check moved to `lumen_ui_cache` so `lumen_ui_prefs` is only written on user changes; an empty Home from LumenPlay falls back to fetching the servers directly (`HomeLink` logs what LumenPlay sent).
- **0.7.5 adds:** codebase review fixes: CI (Gradle cache, concurrency, PR checks `ci.yml`: tests + lint + debug build, CodeQL, dependency graph, Dependabot; SHA-256 next to the release APK); data (LumenPlay hide keys from real progress, LumenPlay call back-off, serialized settings backup, partial failures mark a load failed, no tokens in `MediaCache`, updater fixes, weather uses saved location); UI (focus fixes, load generations, cached gradients / shared shimmer clock, ambient colour read in draw). Lint passes (RestrictedApi on `dispatchKeyEvent` suppressed as a false positive).
- **0.7.7 adds:** update prompt on Home (`UpdatePrompt.kt`, bottom-right: Install now / Later); checks 8 s after every start, then every 6 h, instead of once a day. Later is remembered per version; the chip under the clock stays. Release tags must start with `v`, or no APK is built and the updater sees nothing.
- **0.7.8:** no code changes; released to try the update prompt from 0.7.7 on the stick.
- **Not yet:** higher-res app icon; real-remote verification of long-press dock edit mode; Palette color extracted from network posters.
- Debug buildType is **non-debuggable** (faster cold start via AOT/profiles; same debug key, so `install -r` still upgrades in place). Flip `isDebuggable` back temporarily to attach a debugger. Startup markers: `adb logcat -s LumenStartup`.
- Release: R8 minify + shrinkResources (~3 MB). Signing from env (CI) or untracked `app/keystore/signing.properties`. CI publishes `lumentv-<ver>.apk` as a Release in this public repo `ribinroy/lumen-TV`; the in-app updater (Settings → About) reads `lumen-TV`. A debug-signed stick can't take release-signed updates in place.
- Build: `JAVA_HOME=/opt/homebrew/opt/openjdk@17 ANDROID_HOME=~/Library/Android/sdk ./gradlew :app:assembleDebug`; install `adb -s <stick-ip>:5555 install -r -g ...`.

## TODO

Open decisions (Ribin to decide):
- [ ] **Power controls accessibility service:** keep or remove. `PowerControlService` is the only way a non-system app can sleep the device / open the power menu; it reads nothing and is off until switched on, but some apps detect enabled accessibility services. Removing it drops Sleep now and the sleep timer (`PowerControl.kt`, its two res files, the `<service>` block, `PowerGroup()`, and the home sleep chip: `SleepChip.kt`, `HeaderSleep()`, the `sleep*` bits of `HomeStatusUi`).
- [ ] **Notification access:** grant it or not. Until granted the now-playing pill and bell stay hidden. Settings › Display › "Notification access", or `adb shell cmd notification allow_listener com.ribin.lumentv/.LumenNotificationListener`.
- [ ] **In-app Wi-Fi join:** needs `targetSdk` 28 (app-wide behaviour change; forget would still only work for networks LumenTV added). Currently 34 with hand-off to the system network screen.
- [ ] **Weather cache:** add a maximum age? Today a days-old cache still shows, with the stale mark.
- [ ] **Stale weather "now" block:** it is taken from the cached forecast for the current hour, not the originally fetched reading. Keep or revert (last `copy(...)` in `asStale`).

To verify on the stick (built and installed, not exercised):
- [ ] Stale weather mark after a wake with a cache older than 30 min.
- [ ] Open at startup after a real reboot (5 s cancel window).
- [ ] Sleep timer, Sleep now and the power menu, with Power controls on (does it sleep the TV over CEC?).
- [ ] Now-playing pill and notification bell once access is granted; focus path into and out of the tray.
- [ ] Home sleep chip (moon left of the clock, only with Power controls on): cycle, hold-to-cancel and focus path work over adb key events (Power controls enabled on the stick 2026-12-04); not yet tried with the physical remote, and no timer has been left to run out from Home.
- [ ] Long-press app menu, Wi-Fi list scrolling and Quick controls with the physical remote (only adb key events so far).
- [ ] Bluetooth row showed the remote "B18F" as "Not connected": asleep, or is the LE connection check wrong on API 30?
- [ ] Update prompt: appears after a start with a newer release out, OK downloads and installs, Later / Back close it and focus returns to the cards.
- [ ] Release (R8) build on a device; only the debug build has run on the stick.

Known rough edges:
- [ ] A crash loop makes Android clear the default Home ("Select a Home app" appears over safe mode). Restore with `cmd package set-home-activity com.ribin.lumentv/.MainActivity` after crash tests.
- [ ] `--ez safe_mode true` (debug preview hook) showed the normal intro on its first try, safe mode on the second.
- [ ] Weather strip: if the hourly strip is focused when a >24 h cache is trimmed to nothing, focus is not moved back to the grid.
- [ ] `SideNav`'s `onEnterEdit` parameter is now unused.
- [ ] Nothing has been tried on the projector (it was off).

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
