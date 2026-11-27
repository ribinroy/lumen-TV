# ProGuard / R8 rules for LumenTV.
#
# NOTE: release builds currently set `isMinifyEnabled = false`, so these rules
# are inert right now. They are kept here so that enabling minification later is
# a one-line change in app/build.gradle.kts. If you flip minify on, verify the
# Plex/Jellyfin JSON parsing and image loading still work, since reflection-based
# libraries need keep rules.

# --- kotlinx.serialization ---------------------------------------------------
# Keep @Serializable classes and their generated serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclasseswithmembers class * {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.ribin.lumentv.**$$serializer { *; }
-keepclassmembers class com.ribin.lumentv.** {
    *** Companion;
}
-keep class com.ribin.lumentv.** { *; }

# --- OkHttp ------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# --- Coil --------------------------------------------------------------------
-dontwarn coil.**

# --- Kotlin coroutines -------------------------------------------------------
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
