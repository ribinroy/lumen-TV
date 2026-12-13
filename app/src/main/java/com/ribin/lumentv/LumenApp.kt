package com.ribin.lumentv

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory

/**
 * Application: gives Coil the app's shared OkHttp client, so poster loads share the
 * connection pool and go through the same cleartext guard (S4) as the API calls.
 */
class LumenApp : Application(), ImageLoaderFactory {
    /** Before content providers and any activity: the crash recorder / crash-loop guard. */
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(base)
        PrefsBackup.init(this) // before anything can open a settings store
        CrashGuard.install(this)
    }

    override fun onCreate() {
        super.onCreate()
        // existing installs have no settings backup yet: take one from the current files
        Thread({
            runCatching {
                kotlinx.coroutines.runBlocking { UiPrefs.ensureBackup(this@LumenApp); SettingsStore.ensureBackup(this@LumenApp) }
            }
        }, "prefs-backup").start()
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .okHttpClient { Http.client }
        // posters already on disk show even when the server sends no-cache headers, so the
        // cached Home (MediaCache) still has its artwork with no network
        .respectCacheHeaders(false)
        // debug demo mode: generated artwork (release: compiled out)
        .apply { if (BuildConfig.DEMO_MODE) components { add(com.ribin.lumentv.demo.DemoArt.Factory(this@LumenApp)) } }
        .build()
}
