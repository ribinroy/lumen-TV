# Releasing LumenTV

How to build a signed, shareable APK of LumenTV and cut an automatic GitHub
Release on every version tag.

---

## TL;DR

```bash
# 1. bump the version
$EDITOR version.properties            # VERSION_NAME=0.2.0 / VERSION_CODE=2

# 2. tag and push — CI builds + publishes the signed APK
git commit -am "Release 0.2.0"
git tag v0.2.0
git push && git push --tags
```

The GitHub Actions workflow builds a **signed** `app-release.apk` and attaches it
to a new GitHub Release for the tag. Requires the repo secrets (below) and a
GitHub remote (below) to be set up once.

---

## Versioning

The single source of truth is [`version.properties`](version.properties) at the
repo root:

```properties
VERSION_NAME=0.2.0
VERSION_CODE=2
```

- `VERSION_NAME` — human version (shown to users).
- `VERSION_CODE` — integer that **must increase** for every build you install
  over a previous one on the same device.

Override precedence (highest first), handy for CI / one-offs:

1. Gradle property: `./gradlew ... -PVERSION_NAME=0.2.1 -PVERSION_CODE=3`
   (or `ORG_GRADLE_PROJECT_VERSION_NAME=...`)
2. Environment variable: `VERSION_NAME=0.2.1 ./gradlew ...`
3. `version.properties`
4. Built-in fallback (`0.1.0` / `1`)

CI sets `VERSION_NAME` from the pushed git tag (strips the leading `v`), so
`v0.2.0` → version name `0.2.0`. Keep `VERSION_CODE` bumped in
`version.properties` before tagging.

---

## The release keystore

A release APK must be signed. The keystore lives at
`app/keystore/lumen-release.jks` and is **git-ignored** — it is never committed.

It was generated with (passwords are all `lumentv`, alias `lumen`):

```bash
keytool -genkeypair \
  -alias lumen \
  -keyalg RSA -keysize 2048 -validity 10000 \
  -keystore app/keystore/lumen-release.jks \
  -storepass lumentv -keypass lumentv \
  -dname "CN=LumenTV, OU=LumenTV, O=LumenTV, L=, ST=, C="
```

> The passwords are intentionally simple (`lumentv`) for this personal project.
> Keep the `.jks` file safe — if you lose it you can't ship updates that install
> over an existing LumenTV install (signatures won't match); you'd have to
> uninstall first.

### Base64 the keystore for the GitHub secret

```bash
base64 -i app/keystore/lumen-release.jks | pbcopy
```

Paste the clipboard contents into the `KEYSTORE_BASE64` repo secret.

---

## Building a signed release APK locally

Signing is **opt-in**: it only activates when `LUMEN_KEYSTORE` points at an
existing keystore. Without it, `assembleRelease` falls back to the debug key and
`assembleDebug` is completely unaffected.

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
export ANDROID_HOME=~/Library/Android/sdk

LUMEN_KEYSTORE=$PWD/app/keystore/lumen-release.jks \
LUMEN_KS_PASS=lumentv \
LUMEN_KEY_ALIAS=lumen \
LUMEN_KEY_PASS=lumentv \
./gradlew :app:assembleRelease
```

Output: `app/build/outputs/apk/release/app-release.apk`

(These can also be passed as Gradle properties, e.g. `-PLUMEN_KEYSTORE=...`.)

### Debug build (unchanged, no keystore needed)

```bash
./gradlew :app:assembleDebug
# -> app/build/outputs/apk/debug/app-debug.apk
```

---

## GitHub repo secrets

Set these under **Settings → Secrets and variables → Actions → New repository
secret**:

| Secret              | Value                                                        |
| ------------------- | ----------------------------------------------------------- |
| `KEYSTORE_BASE64`   | base64 of `lumen-release.jks` (see above)                   |
| `KEYSTORE_PASSWORD` | the keystore/store password (`lumentv`)                     |
| `KEY_ALIAS`         | the key alias (`lumen`)                                      |
| `KEY_PASSWORD`      | the key password (`lumentv`)                                |

Via the `gh` CLI (once the remote is set):

```bash
gh secret set KEYSTORE_BASE64 < <(base64 -i app/keystore/lumen-release.jks)
gh secret set KEYSTORE_PASSWORD -b lumentv
gh secret set KEY_ALIAS -b lumen
gh secret set KEY_PASSWORD -b lumentv
```

---

## First-time: connect the repo to GitHub

The repo currently has **no GitHub remote**. CI only runs once it's pushed to
GitHub with the secrets set.

```bash
# create an empty repo on github.com first (or: gh repo create ... --source . --private --push)
git remote add origin git@github.com:<you>/waipu-tv-dashboard.git
git push -u origin main
```

Then add the four secrets above. After that, pushing a `v*` tag triggers the
signed release build.

---

## Cutting a release (full flow)

1. Bump `VERSION_NAME` / `VERSION_CODE` in `version.properties`.
2. Commit: `git commit -am "Release 0.2.0"`.
3. Tag: `git tag v0.2.0`.
4. Push: `git push && git push --tags`.
5. GitHub Actions (`.github/workflows/release.yml`):
   - checks out, sets up JDK 17 + Android SDK,
   - decodes the keystore from `KEYSTORE_BASE64`,
   - sets the version from the tag,
   - runs `./gradlew :app:assembleRelease`,
   - creates a GitHub Release for the tag and uploads `app-release.apk`.
6. Grab the APK URL from the Release page to share.

Every push to `main` also builds a debug APK as a downloadable workflow
artifact (`lumentv-debug-apk`) for convenience — no Release is created.

---

## Installing the APK on an Android TV / waipu.tv stick

### Option A — Downloader app (no PC needed)

1. Install **Downloader** by AFTVnews from the Play Store / app store on the TV.
2. In Downloader, enter the APK URL from the GitHub Release
   (e.g. `https://github.com/<you>/waipu-tv-dashboard/releases/download/v0.2.0/app-release.apk`).
3. Downloader fetches it and prompts to install (allow "install unknown apps"
   for Downloader when asked).

> GitHub release download URLs redirect; Downloader follows redirects fine.

### Option B — adb

```bash
adb connect <stick-ip>:5555
adb install -r app/build/outputs/apk/release/app-release.apk
# -r reinstalls over an existing install (version code must be >= current)
```

---

## Enabling minification later (optional)

Release builds currently use `isMinifyEnabled = false` for reliability. To shrink
the APK later, flip it to `true` in `app/build.gradle.kts` and verify Plex /
Jellyfin JSON parsing and image loading still work. Keep rules for
kotlinx.serialization, OkHttp and Coil are already staged in
[`app/proguard-rules.pro`](app/proguard-rules.pro).
