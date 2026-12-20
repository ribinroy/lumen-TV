import java.util.Properties

plugins {
    id("com.android.application") // with AGP 9's built-in Kotlin: no kotlin-android plugin
    id("org.jetbrains.kotlin.plugin.compose")
}

// ---------------------------------------------------------------------------
// Versioning
// ---------------------------------------------------------------------------
// Version is sourced from /version.properties, overridable (in priority order)
// by a Gradle property (-PVERSION_NAME / ORG_GRADLE_PROJECT_VERSION_NAME) or an
// environment variable. CI sets VERSION_NAME from the pushed git tag.
val versionProps = Properties().apply {
    val f = rootProject.file("version.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun versionValue(key: String, fallback: String): String =
    (project.findProperty(key) as String?)       // -Pkey=... or ORG_GRADLE_PROJECT_key
        ?: System.getenv(key)                    // plain env var
        ?: versionProps.getProperty(key)         // version.properties
        ?: fallback

val appVersionName: String = versionValue("VERSION_NAME", "0.1.0")
val appVersionCode: Int = versionValue("VERSION_CODE", "1").toInt()

// ---------------------------------------------------------------------------
// Release signing (opt-in)
// ---------------------------------------------------------------------------
// Only wired up when a keystore is available, so a bare `assembleRelease` and every
// `assembleDebug` keep working without it. Accepted keys, looked up in order:
// Gradle property, env var (CI), then the local untracked app/keystore/signing.properties
// (gitignored — never commit it):
//   LUMEN_KEYSTORE   - path to the .jks/.keystore file (relative = repo root)
//   LUMEN_KS_PASS    - keystore (store) password
//   LUMEN_KEY_ALIAS  - key alias
//   LUMEN_KEY_PASS   - key password
val localSigning = Properties().apply {
    val f = rootProject.file("app/keystore/signing.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

fun signingValue(key: String): String? =
    (project.findProperty(key) as String?) ?: System.getenv(key) ?: localSigning.getProperty(key)

val releaseKeystoreFile: File? = signingValue("LUMEN_KEYSTORE")?.let { path ->
    File(path).let { if (it.isAbsolute) it else rootProject.file(path) }
}
val hasReleaseSigning: Boolean = releaseKeystoreFile?.exists() == true

android {
    namespace = "com.ribin.lumentv"
    // 37.1: what Compose BOM 2026.12 requires (a minor API level, hence AGP 9's block form).
    // Compile-time only: targetSdk (runtime behaviour) stays 34.
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.ribin.lumentv"
        minSdk = 28
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        // Public repo the in-app updater checks for releases (owner/repo): this repo — CI
        // publishes signed APKs as its GitHub Releases (see RELEASING.md).
        buildConfigField("String", "UPDATE_REPO", "\"ribinroy/lumen-TV\"")
        // Debug demo mode (fictional Continue Watching for README screenshots); never in release.
        buildConfigField("boolean", "DEMO_MODE", "false")
    }

    signingConfigs {
        // Created only when signing material is present; otherwise release falls
        // back to debug signing (below) so the APK is still installable.
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = signingValue("LUMEN_KS_PASS")
                keyAlias = signingValue("LUMEN_KEY_ALIAS")
                keyPassword = signingValue("LUMEN_KEY_PASS")
            }
        }
    }

    buildTypes {
        getByName("release") {
            // R8 code shrinking + resource shrinking for release only (keep rules in
            // proguard-rules.pro). Debug stays unminified for fast incremental builds.
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            buildConfigField("boolean", "DEMO_MODE", "false")
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                // No release keystore provided: sign with the debug key so the
                // APK still installs (handy for local test builds / PR artifacts).
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        getByName("debug") {
            isMinifyEnabled = false
            // `am start -S -n com.ribin.lumentv/.MainActivity --ez demo true` (see demo/DemoMode)
            buildConfigField("boolean", "DEMO_MODE", "true")
            // Non-debuggable lets ART AOT-compile it (speed-profile + the bundled Compose
            // baseline profiles) instead of JIT-only interpreted debug mode — cold start
            // drops by seconds. Flip back to true temporarily to attach a debugger / run-as.
            isDebuggable = false
            // The stick now runs the RELEASE-signed build. Sign local debug builds with the
            // same release key (when the local keystore is present) so `adb install -r` of a
            // dev build upgrades it in place — a debug-key build would force an uninstall and
            // wipe the user's Plex sign-in. CI's debug job has no keystore, so it keeps the
            // debug key (those artifacts aren't installed over the stick).
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        // JVM unit tests cover pure code only; any stray android.* stub returns defaults.
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.20.0")
    implementation("androidx.activity:activity-compose:1.9.2")
    // Installs the Compose/AndroidX baseline profiles on first run so ART AOT-compiles
    // the hot startup paths (needs a non-debuggable build to take effect).
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.palette:palette-ktx:1.1.0")
    implementation("androidx.datastore:datastore-preferences:1.3.0")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    // JsonElement tree API only (HomeLink / LinkModel): no @Serializable classes, so no plugin
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    // QR codes for the About links (encoder only; R8 keeps just what's used).
    implementation("com.google.zxing:core:3.5.4")

    testImplementation("junit:junit:4.13.2")
}

// Kotlin compiler options (AGP 9 removed android.kotlinOptions)
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// The lint tool runs on its own classpath (androidLintTool), not the build script's, so the
// root build.gradle.kts floor doesn't reach it. Same floor here; lint never ships in the APK.
dependencies {
    constraints {
        listOf(
            "org.bouncycastle:bcprov-jdk18on:1.87",
            "org.bouncycastle:bcpkix-jdk18on:1.87",
            "org.bouncycastle:bcutil-jdk18on:1.87",
            "com.google.guava:guava:33.8.0-jre",
            "org.apache.httpcomponents:httpclient:4.5.14",
            "org.apache.commons:commons-lang3:3.22.0",
        ).forEach { add("androidLintTool", it) { because("security advisories in older versions") } }
    }
}
