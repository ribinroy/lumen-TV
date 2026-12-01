package com.ribin.lumentv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * What MainActivity shows instead of the dashboard when [CrashGuard] sees a crash loop: the
 * way to an app, to system Settings, back to the dashboard, and the last stack trace.
 *
 * Plain Android Views built in code on purpose: no Compose, no DataStore/UiPrefs, no
 * Plex/Jellyfin clients, no Coil, no XML or font resources, not even Launcher.kt (its file
 * class initialises Compose fonts). Whatever broke the dashboard can't be a dependency here.
 * [bare] is the variant used after this screen itself crashed once: the fixed buttons only,
 * no PackageManager queries or icon loading.
 */
internal object SafeModeScreen {
    private const val TAG = "LumenCrash"
    private const val BG = 0xFF05070D.toInt()       // the dashboard's SCREEN_BG
    private const val TEXT = 0xFFEEF1F6.toInt()
    private const val DIM = 0xFFAEB6C4.toInt()
    private const val ACCENT = 0xFFFFB35C.toInt()   // focus ring
    private const val COLUMNS = 3
    private const val TV_SETTINGS = "com.android.tv.settings"

    private class App(val label: String, val icon: Drawable?, val intent: Intent)

    fun show(activity: Activity, bare: Boolean, crashes: Int) {
        density = activity.resources.displayMetrics.density
        val root = Root(activity)
        val status = text(activity, "", 14f, ACCENT).apply { visibility = View.GONE }
        fun say(msg: String) { status.text = msg; status.visibility = View.VISIBLE }

        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // 5% overscan-safe margins on the 960x540dp canvas
            setPadding(dp(56), dp(34), dp(56), dp(34))
        }
        column.addView(text(activity, "LumenTV safe mode", 28f, TEXT, bold = true))
        column.addView(text(activity,
            (if (crashes > 0) "The home screen crashed $crashes times in a row, so this basic screen is shown instead. "
            else "The basic screen shown when the home screen keeps crashing. ") +
                "Your apps and settings are still here." +
                if (bare) " The app list is left out because it crashed as well; open apps from Settings › Apps." else "",
            15f, DIM), lp(MATCH_PARENT, WRAP_CONTENT, top = 6))

        val retry = tile(activity, "Try the normal home screen again", null) { CrashGuard.retryDashboard(activity) }
        val settings = tile(activity, "System settings", null) { if (!openSettings(activity)) say("Couldn't open system settings.") }
        val details = tile(activity, "Show crash details", null) { root.showDetails() }
        column.addView(row(activity, listOf(retry, settings, details)), lp(MATCH_PARENT, WRAP_CONTENT, top = 22))
        column.addView(status, lp(MATCH_PARENT, WRAP_CONTENT, top = 10))

        val apps = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        if (!bare) {
            column.addView(text(activity, "APPS", 13f, DIM, bold = true).apply { letterSpacing = 0.12f }, lp(MATCH_PARENT, WRAP_CONTENT, top = 26))
            val loading = text(activity, "Loading apps…", 15f, DIM)
            apps.addView(loading, lp(MATCH_PARENT, WRAP_CONTENT, top = 10))
            column.addView(apps, lp(MATCH_PARENT, WRAP_CONTENT))
            // labels and icons are slow binder calls: off the main thread, the buttons above work meanwhile
            Thread({
                val found = try { queryApps(activity) } catch (t: Throwable) { Log.w(TAG, "app list failed", t); null }
                activity.runOnUiThread {
                    if (activity.isDestroyed) return@runOnUiThread
                    try {
                        apps.removeAllViews()
                        if (found.isNullOrEmpty()) apps.addView(text(activity, if (found == null) "The app list couldn't be loaded. Apps can be opened from Settings › Apps." else "No apps found.", 15f, DIM), lp(MATCH_PARENT, WRAP_CONTENT, top = 10))
                        else found.chunked(COLUMNS).forEach { chunk ->
                            apps.addView(row(activity, chunk.map { app ->
                                tile(activity, app.label, app.icon) {
                                    try { activity.startActivity(app.intent) } catch (t: Throwable) { say("Couldn't open ${app.label}.") }
                                }
                            }), lp(MATCH_PARENT, WRAP_CONTENT, top = 10))
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "app list failed", t)
                    }
                }
            }, "safe-mode-apps").start()
        }
        column.addView(text(activity, "LumenTV ${BuildConfig.VERSION_NAME}", 12f, DIM).apply { alpha = 0.6f }, lp(MATCH_PARENT, WRAP_CONTENT, top = 22))

        root.home = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(column, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        root.detailsButton = details
        root.addView(root.home, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        activity.setContentView(root)
        retry.requestFocus()
        CrashGuard.testFallbackCrashIfArmed()
    }

    /**
     * Owns the keys the dashboard handles in Compose: Back does nothing on the list (HOME has
     * nowhere to go back to; the default would finish the activity) and closes the crash
     * details, where Up/Down scroll the trace.
     */
    private class Root(val activity: Activity) : FrameLayout(activity) {
        var home: View? = null
        var detailsButton: View? = null
        private var details: View? = null
        private var scroll: ScrollView? = null

        init {
            setBackgroundColor(BG)
            // takes focus itself if no child has it, so key events always pass through here
            isFocusable = true
            descendantFocusability = FOCUS_AFTER_DESCENDANTS
        }

        fun showDetails() {
            val trace = TextView(activity).apply {
                text = CrashGuard.lastCrashReport() ?: "No crash has been recorded."
                typeface = Typeface.MONOSPACE
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(TEXT)
                setLineSpacing(0f, 1.15f)
            }
            val s = ScrollView(activity).apply {
                isFocusable = true
                background = box(0x14FFFFFF, 0, 0)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(trace, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            val page = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(BG)
                setPadding(dp(56), dp(30), dp(56), dp(30))
                addView(text(activity, "Last crash", 24f, TEXT, bold = true))
                addView(text(activity, "Up / Down to scroll  ·  Back or OK to return", 14f, DIM), lp(MATCH_PARENT, WRAP_CONTENT, top = 4))
                addView(s, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(14) })
            }
            details = page; scroll = s
            home?.visibility = View.GONE
            addView(page, LayoutParams(MATCH_PARENT, MATCH_PARENT))
            s.requestFocus()
        }

        private fun closeDetails() {
            details?.let { removeView(it) }
            details = null; scroll = null
            home?.visibility = View.VISIBLE
            detailsButton?.requestFocus()
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            val down = event.action == KeyEvent.ACTION_DOWN
            val s = scroll
            when (event.keyCode) {
                KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> {
                    if (!down && details != null) closeDetails()
                    return true
                }
            }
            if (s == null) return super.dispatchKeyEvent(event)
            when (event.keyCode) { // the trace is open: it owns the remote
                KeyEvent.KEYCODE_DPAD_DOWN -> if (down) s.scrollBy(0, s.height / 3)
                KeyEvent.KEYCODE_DPAD_UP -> if (down) s.scrollBy(0, -s.height / 3)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> if (!down) closeDetails()
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> Unit
                else -> return super.dispatchKeyEvent(event)
            }
            return true
        }
    }

    /** Leanback entries first, then phone-style launcher entries, one per package, by name. */
    private fun queryApps(ctx: Context): List<App> {
        val pm = ctx.packageManager
        val seen = LinkedHashMap<String, App>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            for (ri in pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(cat), 0)) {
                val ai = ri.activityInfo ?: continue
                if (ai.packageName == ctx.packageName || seen.containsKey(ai.packageName)) continue
                val label = try { ri.loadLabel(pm).toString() } catch (t: Throwable) { ai.packageName }
                // Throwable: an OutOfMemoryError on one oversized icon must not cost the list
                val icon = try { ri.loadIcon(pm) } catch (t: Throwable) { null }
                seen[ai.packageName] = App(label, icon, Intent(Intent.ACTION_MAIN).addCategory(cat)
                    .setClassName(ai.packageName, ai.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            }
        }
        return seen.values.sortedBy { it.label.lowercase() }
    }

    private fun openSettings(ctx: Context): Boolean {
        val pm = ctx.packageManager
        val candidates = listOf(
            { Intent(Settings.ACTION_SETTINGS) },
            { pm.getLeanbackLaunchIntentForPackage(TV_SETTINGS) },
            { pm.getLaunchIntentForPackage(TV_SETTINGS) },
        )
        for (c in candidates) {
            try {
                ctx.startActivity((c() ?: continue).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (t: Throwable) {
                Log.w(TAG, "settings intent failed", t)
            }
        }
        return false
    }

    // ---- view helpers ------------------------------------------------------------------

    private var density = 1f // set by show(); the helpers below are called outside any View too

    private fun dp(v: Int) = (v * density + 0.5f).toInt()

    private fun text(ctx: Context, s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(ctx).apply {
        text = s
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun lp(w: Int, h: Int, top: Int = 0) = LinearLayout.LayoutParams(w, h).apply { topMargin = dp(top) }

    private fun box(fill: Int, stroke: Int, strokeDp: Int) = GradientDrawable().apply {
        cornerRadius = dp(10).toFloat()
        setColor(fill)
        if (strokeDp > 0) setStroke(dp(strokeDp), stroke)
    }

    /** A focusable button: dim glass at rest, bright fill + amber ring when the remote is on it. */
    private fun tile(ctx: Context, label: String, icon: Drawable?, onClick: () -> Unit) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(60)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        isFocusable = true
        isClickable = true
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), box(0x3DFFFFFF, ACCENT, 3))
            addState(intArrayOf(android.R.attr.state_pressed), box(0x3DFFFFFF, 0, 0))
            addState(intArrayOf(), box(0x14FFFFFF, 0, 0))
        }
        if (icon != null) addView(ImageView(ctx).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(14) })
        addView(text(ctx, label, 17f, TEXT).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        setOnClickListener {
            // a throwing button must not crash the one screen that is supposed to always work
            try { onClick() } catch (t: Throwable) { Log.w(TAG, "safe-mode action failed", t) }
        }
    }

    /** [COLUMNS] equal cells; a short last row is padded so its tiles keep their width. */
    private fun row(ctx: Context, tiles: List<View>) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        for (i in 0 until COLUMNS) {
            val cell = tiles.getOrNull(i) ?: View(ctx)
            addView(cell, LinearLayout.LayoutParams(0, if (i < tiles.size) MATCH_PARENT else 0, 1f).apply {
                if (i > 0) marginStart = dp(12)
            })
        }
    }
}
