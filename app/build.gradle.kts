import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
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
// Only wired up when a keystore path is provided via Gradle property or env var,
// so a bare `assembleRelease` and every `assembleDebug` keep working without it.
// Accepted keys (Gradle property first, then env var):
//   LUMEN_KEYSTORE   - path to the .jks/.keystore file
//   LUMEN_KS_PASS    - keystore (store) password
//   LUMEN_KEY_ALIAS  - key alias
//   LUMEN_KEY_PASS   - key password
fun signingValue(key: String): String? =
    (project.findProperty(key) as String?) ?: System.getenv(key)

val releaseKeystorePath: String? = signingValue("LUMEN_KEYSTORE")
val hasReleaseSigning: Boolean = releaseKeystorePath?.let { file(it).exists() } == true

android {
    namespace = "com.ribin.lumentv"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.ribin.lumentv"
        minSdk = 28
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
    }

    signingConfigs {
        // Created only when signing material is present; otherwise release falls
        // back to debug signing (below) so the APK is still installable.
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseKeystorePath!!)
                storePassword = signingValue("LUMEN_KS_PASS")
                keyAlias = signingValue("LUMEN_KEY_ALIAS")
                keyPassword = signingValue("LUMEN_KEY_PASS")
            }
        }
    }

    buildTypes {
        getByName("release") {
            // Keep minification off for now (reliability first). Can be enabled
            // later with proguard keep rules — see RELEASING.md / proguard-rules.pro.
            isMinifyEnabled = false
            isDebuggable = false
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
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.09.03")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.tv:tv-material:1.0.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
