package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Optional "open at startup" app (Settings > Device): launched once after the device boots,
 * e.g. straight into live TV. A new boot is one whose Settings.Global.BOOT_COUNT differs from
 * the count we stored; a launcher process that merely restarts (crash, update, low memory)
 * sees the same count and does nothing. Any key during the short "Opening X…" window cancels.
 */
internal object BootLaunch {
    private const val CANCEL_WINDOW_MS = 5000L

    /** Label of the app about to open while the cancel window runs, else null. */
    var pending by mutableStateOf<String?>(null)
        private set
    private var checked = false // once per process: an activity recreate must not ask again
    private var swallow = -1    // the key that cancelled: its repeats and UP are eaten too

    fun cancel() { pending = null }

    /** From MainActivity.dispatchKeyEvent: true = the event was used to cancel the launch. */
    fun onKey(ev: KeyEvent): Boolean {
        if (pending != null) {
            // volume / mute keep working and don't cancel
            if (ev.keyCode == KeyEvent.KEYCODE_VOLUME_UP || ev.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
                ev.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE) return false
            if (ev.action == KeyEvent.ACTION_DOWN) { pending = null; swallow = ev.keyCode }
            return true
        }
        if (swallow != -1 && ev.keyCode == swallow) {
            // a fresh press of the same key (its UP got lost): hand it back to the UI
            if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount == 0) { swallow = -1; return false }
            if (ev.action == KeyEvent.ACTION_UP) swallow = -1
            return true
        }
        return false
    }

    /**
     * The package to open for this boot, or null. The boot is marked as handled BEFORE anything
     * is launched, so an app that crashes or bounces back to Home can't be reopened in a loop.
     * No readable boot count (shouldn't happen on API 24+) = never auto-launch.
     */
    private suspend fun claim(ctx: Context): String? {
        if (checked) return null
        checked = true
        val boot = runCatching { Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT) }.getOrNull() ?: return null
        if (boot == UiPrefs.lastBootCount(ctx)) return null
        UiPrefs.setLastBootCount(ctx, boot)
        return UiPrefs.read(ctx).startupApp.ifBlank { null }
    }

    suspend fun run(ctx: Context, lifecycle: Lifecycle) {
        if (com.ribin.lumentv.demo.DemoMode.active) return
        val (label, intent) = withContext(Dispatchers.IO) {
            val pkg = claim(ctx) ?: return@withContext null
            val pm = ctx.packageManager
            // uninstalled / disabled since it was chosen: nothing to open, Home just stays
            val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg) ?: return@withContext null
            val name = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            name to launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return
        // the window only counts while Home is really in front (wait out a boot-time setup screen)
        while (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) delay(100)
        pending = label
        val go = try {
            val end = android.os.SystemClock.uptimeMillis() + CANCEL_WINDOW_MS
            while (pending != null && android.os.SystemClock.uptimeMillis() < end) {
                // something else came to the front (the user opened an app some other way): drop it
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) pending = null
                delay(100)
            }
            pending != null
        } finally {
            pending = null // also when the dashboard goes away mid-window: never leave keys swallowed
        }
        if (go) runCatching { ctx.startActivity(intent) }
    }
}

/** Starts the once-per-boot check; call once from the dashboard. */
@Composable
internal fun BootLaunchEffect() {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { BootLaunch.run(ctx, owner.lifecycle) }
}

/** Quiet "Opening X…" hint while the cancel window runs. */
@Composable
internal fun BoxScope.BootLaunchHint() {
    val label = BootLaunch.pending ?: return
    val shape = RoundedCornerShape(9.dp)
    Box(
        Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp)
            .background(Color(0xE6161A23), shape)
            .border(0.5.dp, Color.White.copy(0.16f), shape)
            .padding(horizontal = 14.dp, vertical = 7.dp),
    ) {
        Txt("Opening $label…   ·   press any key to cancel", Color(0xFFBFD0EA), 12.sp, FontWeight.Medium, maxLines = 1)
    }
}
