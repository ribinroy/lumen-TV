// Security floor for the BUILD tools' own libraries (nothing here ships in the APK): AGP 9.5
// still pulls Bouncy Castle 1.80.2 and Guava 33.4.0, which have open advisories (Dependabot).
// Constraints only raise versions already on the build classpath; the three Bouncy Castle
// modules move together. Drop an entry once AGP brings that version or newer itself.
buildscript {
    dependencies {
        constraints {
            classpath("org.bouncycastle:bcprov-jdk18on:1.87") { because("advisories fixed in 1.85") }
            classpath("org.bouncycastle:bcpkix-jdk18on:1.87") { because("same version as bcprov") }
            classpath("org.bouncycastle:bcutil-jdk18on:1.87") { because("same version as bcprov") }
            classpath("com.google.guava:guava:33.8.0-jre") { because("advisory fixed in 33.7.2") }
            classpath("org.bitbucket.b_c:jose4j:0.9.7") { because("advisory fixed in 0.9.6") }
            classpath("org.jdom:jdom2:2.0.6.1") { because("advisory fixed in 2.0.6.1") }
        }
    }
}

plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 compiles Kotlin itself (built-in Kotlin); this only pins the Kotlin Gradle plugin
    // version it uses instead of AGP's older bundled default. Not applied in :app.
    // 2.4.21: has the build-cache advisory fix (2.4.20+) and stays below 2.4.30, the newest
    // Kotlin CodeQL (codeql.yml) can analyse. Raise together with CodeQL support.
    id("org.jetbrains.kotlin.android") version "2.4.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
