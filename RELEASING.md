# Releasing LumenTV

How to build a signed APK of LumenTV and publish it as a GitHub Release that the
in-app updater can find.

**Repo:** code and releases live in one **public** repo, `ribinroy/lumen-TV`: CI publishes each
signed APK as a GitHub Release here.
The app's updater reads `https://api.github.com/repos/ribinroy/lumen-TV/releases/latest`
unauthenticated — no token ever lives on the device. The repo name is a single constant:
`UPDATE_REPO` in [`app/build.gradle.kts`](app/build.gradle.kts).

---

## TL;DR

```bash
# push your commits, then tag vMAJOR.MINOR.PATCH and push the tag —
# CI derives the version from the tag, builds, signs and publishes.
git push
git tag -a v0.4.2 -m "LumenTV 0.4.2"
git push origin v0.4.2
```

Optional: also set `version.properties` to the same version (e.g. `0.4.2` / `402`) so local
builds report it — CI doesn't need it.

The release appears at `https://github.com/ribinroy/lumen-TV/releases` with the APK,
`lumentv-<version>.apk`, and its checksum, `lumentv-<version>.apk.sha256`. Installed LumenTV builds see it
shortly after their next start, or within about 6 hours (right away via Settings → About →
Check for updates). The tag must start with `v`: a tag like `0.7.6` builds no APK.

---

## Versioning

**Releases: the git tag is the source of truth.** CI derives both values from the tag,
which must be `vMAJOR.MINOR.PATCH` (minor/patch ≤ 99):

| Tag | `VERSION_NAME` | `VERSION_CODE` |
|---|---|---|
| `v0.4.2` | `0.4.2` | `402` (MAJOR·10000 + MINOR·100 + PATCH) |
| `v1.0.0` | `1.0.0` | `10000` |

- `VERSION_NAME` — human version; the updater compares it numerically (`0.10.0 > 0.9.0`).
- `VERSION_CODE` — must increase for every build installed over a previous one; deriving
  it from the tag guarantees that. (0.4.1 was published with code 4, before this scheme;
  every later tag yields a higher code.)

**Local builds** read [`version.properties`](version.properties) (keep it ≈ the latest tag,
e.g. `0.4.1` / `401`). Override precedence (highest first): Gradle property
`-PVERSION_NAME=…`, environment variable, `version.properties`, built-in fallback.

**Local builds are signed with the release key** when `app/keystore/signing.properties`
exists (debug *and* release), so `adb install -r` upgrades the release build installed on
the stick in place. Without the keystore, debug builds use the debug key and would need
an uninstall (wiping settings) to replace a release-signed install.

---

## The release keystore

Release APKs are signed with `app/keystore/lumen-release.jks`. Its passwords and alias
live **only** in the local, untracked `app/keystore/signing.properties`:

```properties
LUMEN_KEYSTORE=app/keystore/lumen-release.jks
LUMEN_KS_PASS=<store password>
LUMEN_KEY_ALIAS=<key alias>
LUMEN_KEY_PASS=<key password>
```

`app/keystore/` is git-ignored — never commit the keystore or that file, and never paste
the passwords into docs, issues or logs. Keep an offline backup of both: losing the
keystore means future releases can't update existing installs.

To generate a new keystore (only if you're deliberately rotating keys):

```bash
export LUMEN_PW="$(openssl rand -base64 33 | tr -d '/+=\n' | cut -c1-40)"
keytool -genkeypair -alias lumen -keyalg RSA -keysize 4096 -validity 10000 \
  -keystore app/keystore/lumen-release.jks -storetype PKCS12 \
  -storepass:env LUMEN_PW -keypass:env LUMEN_PW -dname "CN=LumenTV, OU=LumenTV, O=LumenTV"
# then write the values into app/keystore/signing.properties and update the GitHub secrets
```

### Signing lookup order (app/build.gradle.kts)

Gradle property → environment variable (what CI uses) → `app/keystore/signing.properties`.
If none provides an existing keystore, `assembleRelease` falls back to the **debug** key
(handy for local test builds). `assembleDebug` never needs the keystore.

### Local signed build

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17 ANDROID_HOME=~/Library/Android/sdk
./gradlew :app:assembleRelease        # picks up signing.properties automatically
# -> app/build/outputs/apk/release/app-release.apk  (R8-minified, ~3 MB)
```

---

## GitHub setup (once)

### Secrets in `ribinroy/lumen-TV`

Settings → Secrets and variables → Actions → New repository secret:

| Secret              | What it is                                                   |
| ------------------- | ------------------------------------------------------------ |
| `KEYSTORE_BASE64`   | the release keystore file, base64-encoded                    |
| `KEYSTORE_PASSWORD` | the keystore (store) password from `signing.properties`      |
| `KEY_ALIAS`         | the key alias from `signing.properties`                      |
| `KEY_PASSWORD`      | the key password from `signing.properties`                   |

With the `gh` CLI, reading values from the local file so they never hit your shell history:

```bash
gh secret set KEYSTORE_BASE64 < <(base64 -i app/keystore/lumen-release.jks)
gh secret set KEYSTORE_PASSWORD < <(grep '^LUMEN_KS_PASS=' app/keystore/signing.properties | cut -d= -f2-)
gh secret set KEY_ALIAS        < <(grep '^LUMEN_KEY_ALIAS=' app/keystore/signing.properties | cut -d= -f2-)
gh secret set KEY_PASSWORD     < <(grep '^LUMEN_KEY_PASS=' app/keystore/signing.properties | cut -d= -f2-)
```

The release job fails early with a clear error if a signing secret is missing.

### Older installs (≤ 0.6.2)

Those builds looked for updates in `ribinroy/lumen-TV-releases`, which no longer exists, so
they won't see new versions in-app. Install 0.6.3+ once by hand (Downloader / adb); from then
on the updater reads this repo.

---

## What CI does

**Pull requests and `main`** (`.github/workflows/ci.yml`): unit tests, `lintDebug` and a debug
build on every PR into `main` and on every push to `main` that changes code (version-bump and
docs-only pushes skip it).

**Releases** (`.github/workflows/release.yml`), on a pushed `v*` tag:

1. checks the signing secrets exist, checks out, sets up JDK 17, the Android SDK and Gradle
   with its dependency/build cache (all actions pinned to commit SHAs; Dependabot proposes
   updates weekly),
2. decodes the keystore, sets the version from the tag,
3. `./gradlew :app:assembleRelease` (R8 minify + resource shrinking),
4. renames the APK to `lumentv-<version>.apk`, writes its SHA-256 next to it, and creates the
   Release `v<version>` in this repo with the workflow's `GITHUB_TOKEN` (`contents: write`).

A push to `main` that changes code also builds a debug APK as a workflow artifact
(`lumentv-debug-apk`); version-bump (`version.properties`) and docs-only pushes skip it, and a
newer push cancels an older `main` build (tag builds are never cancelled).

**Tip:** pushing more than three tags in one `git push` starts no tag builds (GitHub skips
the events), which is handy when re-pushing old tags after a history rewrite.

**Updater contract:** the app takes the *first* `*.apk` asset of the latest non-draft,
non-prerelease release and compares the tag (`v0.3.0`) with its own version. Keep exactly
one APK per release (the `.sha256` file is not an `.apk`, so it doesn't count).

---

## Installing / updating on the TV

- **In-app:** Settings → About → *Check for updates* (or the small "Update available" chip
  under the clock). The first time, Android asks to allow **Install unknown apps** for
  LumenTV — the updater deep-links to that screen.
- **Downloader app:** enter
  `https://github.com/ribinroy/lumen-TV/releases/latest/download/lumentv-<version>.apk`.
- **adb:** `adb install -r lumentv-<version>.apk`.

> **Signing caveat:** Android only installs an update signed with the *same* key as the
> installed app. A stick running a debug-signed build (`assembleDebug`) can't take a
> release-signed update in place — the updater detects this and says so instead of
> failing silently. Switching a device to release builds needs one uninstall (which wipes
> LumenTV's settings: server setup, dock order, home-launcher choice); after that, all
> future updates install in place.
