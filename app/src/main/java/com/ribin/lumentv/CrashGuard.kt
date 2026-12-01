package com.ribin.lumentv

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Keeps the launcher from stranding the user. LumenTV is the only HOME app on its devices and
 * Android relaunches a crashed HOME at once, so a crash in the dashboard's first frame is a
 * loop that locks the device out.
 *
 * - [install] (from [LumenApp]) hooks the process-wide uncaught-exception handler: every
 *   crash, on any thread or in any coroutine, bumps a counter and saves its stack trace
 *   synchronously (SharedPreferences `commit()` + a small file: the process is dying, so no
 *   DataStore and nothing async), then chains to Android's own handler so it dies as usual.
 * - [intercept] (first thing in MainActivity.onCreate, before `setContent`) shows
 *   [SafeModeScreen] instead of the dashboard once [LOOP_CRASHES] crashes are on the counter.
 * - The counter is "crashes in a row with less than [STABLE_MS] of working dashboard between
 *   them": [StableWatch] clears it once the dashboard has been in the foreground that long.
 *   No clocks are compared across processes (the stick has no RTC, its wall clock jumps when
 *   NTP lands after boot), only foreground time measured inside one.
 *
 * Deliberately framework-only (no Compose, DataStore, coroutines, OkHttp, Coil): whatever is
 * crashing, this must not be it.
 */
internal object CrashGuard {
    /**
     * Crashes in a row that mean "loop". Two: the first can be a one-off, a second before the
     * dashboard managed [STABLE_MS] on screen is a pattern, and each extra round costs the
     * user another cold start (seconds on the 940 MB projector) of a home that won't stay up.
     * A false alarm is cheap: safe mode's first button goes straight back.
     */
    const val LOOP_CRASHES = 2

    /**
     * Foreground time (summed over resumes and processes) after which the dashboard counts as
     * working and the counter clears. A minute covers cold start, the first server/weather
     * responses (and their network timeouts) and the first poster decodes, which is where a
     * deterministic startup crash happens; a home that stays up longer than that leaves time
     * to reach an app or Settings, so it isn't stranding anyone.
     */
    const val STABLE_MS = 60_000L

    private const val TAG = "LumenCrash"
    private const val PREFS = "crash_guard"
    private const val K_COUNT = "count"             // dashboard crashes in a row
    private const val K_FG_MS = "fg_ms"             // dashboard foreground time since the last one
    private const val K_APK = "apk"                 // install the crashes belong to
    private const val K_FALLBACK = "fallback_count" // crashes of the safe-mode screen itself
    private const val K_TEST = "test_left"
    private const val K_TEST_BG = "test_bg"
    private const val K_TEST_FALLBACK = "test_fallback_left"
    private const val MAX_TRACE_CHARS = 48_000

    // adb test hooks, debug builds only (see testArm)
    private const val X_CRASH = "crash_test"
    private const val X_CRASH_BG = "crash_test_bg"
    private const val X_CRASH_FALLBACK = "crash_test_fallback"
    private const val X_SAFE = "safe_mode"

    private var prefs: SharedPreferences? = null
    private var dir: File? = null
    private val recording = AtomicBoolean(false)

    /** True while [SafeModeScreen] is what MainActivity shows: its crashes are counted apart. */
    @Volatile private var safeMode = false

    fun install(app: Application) {
        try {
            // opened here so the file is parsed before a crash (or MainActivity) needs it
            prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            dir = File(app.filesDir, "crash")
            val apk = app.applicationInfo.sourceDir
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, e ->
                try { record(thread, e, apk) } catch (_: Throwable) { }
                // Android's handler logs, reports to the system and kills the process
                if (previous != null) previous.uncaughtException(thread, e)
                else { Process.killProcess(Process.myPid()); exitProcess(10) }
            }
            app.registerActivityLifecycleCallbacks(StableWatch)
        } catch (t: Throwable) {
            Log.w(TAG, "crash guard not installed", t)
        }
    }

    /** Runs on the crashing thread while the process dies: counter first, the trace is a bonus. */
    private fun record(thread: Thread, e: Throwable, apk: String?) {
        if (!recording.compareAndSet(false, true)) return // two threads dying at once: count one
        val p = prefs ?: return
        val inFallback = safeMode
        val count = p.getInt(K_COUNT, 0) + if (inFallback) 0 else 1
        if (inFallback) p.edit().putInt(K_FALLBACK, p.getInt(K_FALLBACK, 0) + 1).commit()
        else p.edit().putInt(K_COUNT, count).putLong(K_FG_MS, 0L).putString(K_APK, apk).commit()
        try {
            val sw = StringWriter()
            sw.append(DateFormat.getDateTimeInstance().format(Date()))
                .append("  ·  LumenTV ").append(BuildConfig.VERSION_NAME)
                .append(" (").append(BuildConfig.VERSION_CODE.toString()).append(")\n")
                .append(if (inFallback) "In the safe-mode screen" else "Crash $count in a row")
                .append("  ·  thread ").append(thread.name)
                .append("  ·  ").append(((SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()) / 1000).toString())
                .append(" s after process start\n\n")
            e.printStackTrace(PrintWriter(sw, true))
            val text = sw.toString().let { if (it.length > MAX_TRACE_CHARS) it.take(MAX_TRACE_CHARS) + "\n… (cut)" else it }
            val d = dir ?: return
            d.mkdirs()
            // a crash of the fallback must not overwrite the crash that led to it
            File(d, if (inFallback) FALLBACK_TRACE else LAST_TRACE).writeText(text)
        } catch (_: Throwable) { }
    }

    private const val LAST_TRACE = "last.txt"
    private const val FALLBACK_TRACE = "fallback.txt"

    /**
     * MainActivity.onCreate, before `setContent`. True = the safe-mode screen is now the
     * activity's content and the dashboard must not be composed.
     *
     * A branch inside MainActivity, not a second activity: HOME always resolves to
     * MainActivity (singleTask), so the decision has to be made here on every launch anyway,
     * and a redirect would add a second task/back-stack state to get wrong on the way.
     */
    fun intercept(activity: Activity): Boolean {
        val p = prefs ?: return false
        safeMode = false
        try {
            val forced = testArm(activity.intent, p)
            var count = p.getInt(K_COUNT, 0)
            // a different APK than the one that crashed (adb install / updater): clean slate
            if (count > 0 && p.getString(K_APK, null) != activity.applicationInfo.sourceDir) { reset(p); count = 0 }
            if (count >= LOOP_CRASHES || forced) {
                val fallbackCrashes = p.getInt(K_FALLBACK, 0)
                // Safe mode crashed too: once -> its bare variant (no app list); twice -> it is
                // no better than the dashboard, so alternate back rather than loop in here.
                if (fallbackCrashes >= 2) reset(p)
                else if (showSafeMode(activity, p, bare = fallbackCrashes >= 1, count)) return true
            }
        } catch (t: Throwable) {
            Log.w(TAG, "safe-mode check failed, showing the dashboard", t)
        }
        safeMode = false
        testCrashIfArmed(p)
        return false
    }

    private fun showSafeMode(activity: Activity, p: SharedPreferences, bare: Boolean, count: Int): Boolean {
        for (b in if (bare) listOf(true) else listOf(false, true)) {
            try {
                safeMode = true
                SafeModeScreen.show(activity, b, count)
                Log.w(TAG, "safe mode (bare=$b) after $count crashes")
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "safe-mode screen (bare=$b) failed to build", t)
            }
        }
        // even the bare screen won't build: count it like a crash of it and let the dashboard try
        p.edit().putInt(K_FALLBACK, p.getInt(K_FALLBACK, 0) + 1).commit()
        return false
    }

    /** MainActivity.onNewIntent: as Home it is usually running already, so adb's test intent lands here. */
    fun onNewIntent(activity: Activity, intent: Intent?) {
        if (!BuildConfig.DEMO_MODE || intent == null) return
        try {
            if (TEST_EXTRAS.none { intent.hasExtra(it) }) return
        } catch (_: Throwable) { return }
        activity.intent = intent
        activity.recreate() // back through onCreate -> intercept, which reads and strips the extras
    }

    /** "Try the normal home screen again": forget the crashes and rebuild the activity. */
    fun retryDashboard(activity: Activity) {
        prefs?.let { reset(it) }
        activity.recreate()
    }

    private fun reset(p: SharedPreferences) {
        p.edit().remove(K_COUNT).remove(K_FG_MS).remove(K_APK).remove(K_FALLBACK).commit()
    }

    /** What the safe-mode screen shows as "crash details" (null = nothing recorded). */
    fun lastCrashReport(): String? {
        val d = dir ?: return null
        fun read(name: String) = try { File(d, name).takeIf { it.isFile }?.readText() } catch (_: Throwable) { null }
        val last = read(LAST_TRACE)
        val fallback = if ((prefs?.getInt(K_FALLBACK, 0) ?: 0) > 0) read(FALLBACK_TRACE) else null
        return listOfNotNull(last, fallback?.let { "──── the safe-mode screen then crashed too ────\n$it" })
            .joinToString("\n\n").ifEmpty { null }
    }

    // ---- test hooks ------------------------------------------------------------------
    // DEBUG BUILDS ONLY, like DemoMode: release compiles BuildConfig.DEMO_MODE = false, so
    // none of this exists there. MainActivity is exported (it is HOME), so in a release build
    // an intent extra that crashes it would let any installed app push the launcher into
    // safe mode; hence no runtime switch, the hook is compiled out instead.
    //
    //   adb shell am start -n com.ribin.lumentv/.MainActivity --ei crash_test 2
    //       throw in MainActivity.onCreate on the next 2 starts (max 5) -> safe mode
    //       add `--ez crash_test_bg true` to throw on a background thread instead
    //   ... --ei crash_test 2 --ei crash_test_fallback 1
    //       then also crash the safe-mode screen once (-> bare screen); 2 = twice (-> dashboard)
    //   ... --ez safe_mode true
    //       just show the safe-mode screen once, no crash
    private val TEST_EXTRAS = listOf(X_CRASH, X_CRASH_BG, X_CRASH_FALLBACK, X_SAFE)

    /** Stores the requested test crashes (they must survive the process dying). True = show safe mode now. */
    private fun testArm(intent: Intent?, p: SharedPreferences): Boolean {
        if (!BuildConfig.DEMO_MODE || intent == null) return false
        val crashes = intent.getIntExtra(X_CRASH, 0).coerceIn(0, 5)
        val fallback = intent.getIntExtra(X_CRASH_FALLBACK, 0).coerceIn(0, 2)
        val forced = intent.getBooleanExtra(X_SAFE, false)
        if (crashes > 0 || fallback > 0) {
            p.edit().putInt(K_TEST, crashes).putBoolean(K_TEST_BG, intent.getBooleanExtra(X_CRASH_BG, false))
                .putInt(K_TEST_FALLBACK, fallback).commit()
        }
        // recreate() reuses the intent: strip the extras or every rebuild would re-arm
        TEST_EXTRAS.forEach { intent.removeExtra(it) }
        return forced
    }

    private fun testCrashIfArmed(p: SharedPreferences) {
        if (!BuildConfig.DEMO_MODE) return
        val left = p.getInt(K_TEST, 0)
        if (left <= 0) return
        p.edit().putInt(K_TEST, left - 1).commit()
        val e = IllegalStateException("CrashGuard test crash (${left - 1} more to go)")
        if (p.getBoolean(K_TEST_BG, false)) Thread({ throw e }, "crash-test").start() else throw e
    }

    /** Called by the safe-mode screen once it is up: the armed test crash of the fallback itself. */
    fun testFallbackCrashIfArmed() {
        if (!BuildConfig.DEMO_MODE) return
        val p = prefs ?: return
        val left = p.getInt(K_TEST_FALLBACK, 0)
        if (left <= 0) return
        p.edit().putInt(K_TEST_FALLBACK, left - 1).commit()
        // posted: thrown from the screen's own build it would be caught by showSafeMode
        Handler(Looper.getMainLooper()).post { throw IllegalStateException("CrashGuard test crash in safe mode") }
    }

    /**
     * Clears the counter after [STABLE_MS] of dashboard in the foreground. Does nothing at all
     * unless a crash is on the counter. The time is summed and persisted across pauses, so
     * "press Home, open an app within seconds" (and the process being killed in between, as
     * the projector does) still adds up and one old crash can't linger for weeks.
     */
    private object StableWatch : Application.ActivityLifecycleCallbacks {
        private val main = Handler(Looper.getMainLooper())
        private var resumedAt = 0L
        private val clear = Runnable {
            resumedAt = 0L
            prefs?.edit()?.remove(K_COUNT)?.remove(K_FG_MS)?.remove(K_APK)?.apply()
            Log.i(TAG, "dashboard stable, crash counter cleared")
        }

        override fun onActivityResumed(a: Activity) {
            val p = prefs ?: return
            if (a !is MainActivity || safeMode || p.getInt(K_COUNT, 0) == 0) return
            resumedAt = SystemClock.elapsedRealtime()
            main.removeCallbacks(clear)
            main.postDelayed(clear, (STABLE_MS - p.getLong(K_FG_MS, 0L)).coerceAtLeast(0L))
        }

        override fun onActivityPaused(a: Activity) {
            if (a !is MainActivity || resumedAt == 0L) return
            main.removeCallbacks(clear)
            val p = prefs ?: return
            p.edit().putLong(K_FG_MS, p.getLong(K_FG_MS, 0L) + SystemClock.elapsedRealtime() - resumedAt).apply()
            resumedAt = 0L
        }

        override fun onActivityCreated(a: Activity, b: Bundle?) {}
        override fun onActivityStarted(a: Activity) {}
        override fun onActivityStopped(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
        override fun onActivityDestroyed(a: Activity) {}
    }
}
