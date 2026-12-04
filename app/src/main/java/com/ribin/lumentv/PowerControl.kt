package com.ribin.lumentv

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val TAG = "PowerControl"

/**
 * The only door a non-system app has to "sleep now" and the system power menu:
 * PowerManager.goToSleep needs DEVICE_POWER and reboot needs REBOOT (both signature), but an
 * accessibility service may call performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN), which the
 * system turns into goToSleep, and GLOBAL_ACTION_POWER_DIALOG, which shows the power menu.
 * It asks for no event types and no window content, so it never sees what is on screen.
 * Off until the user turns it on in Settings > Quick controls (see [PowerControl.enable]).
 */
class PowerControlService : AccessibilityService() {
    // the device went to sleep some other way: a timer left over must not fire after wake-up
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = SleepTimer.cancel(c)
    }
    private var registered = false

    override fun onServiceConnected() {
        PowerControl.attach(this)
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_EXPORTED)
        registered = true
        // the system re-binds us after a process death: pick a running timer back up
        SleepTimer.restore(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean { drop(); return super.onUnbind(intent) }
    override fun onDestroy() { drop(); super.onDestroy() }

    private fun drop() {
        PowerControl.detach(this)
        if (registered) { registered = false; runCatching { unregisterReceiver(screenOff) } }
    }
}

/** Turning the service on/off and the two global actions it exists for. */
internal object PowerControl {
    private var service: PowerControlService? = null
    private val _connected = MutableStateFlow(false)
    /** True while the system has the service bound, i.e. the actions below can work. */
    val connected: StateFlow<Boolean> = _connected

    fun attach(s: PowerControlService) { service = s; _connected.value = true }
    fun detach(s: PowerControlService) { if (service === s) { service = null; _connected.value = false } }

    fun canWriteSecure(context: Context): Boolean =
        context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /**
     * Enable our accessibility service without the system UI by adding it to the secure
     * setting the accessibility manager watches (needs WRITE_SECURE_SETTINGS, the adb grant
     * the standby timeout already uses). Returns false when the write is refused; the bind
     * itself is asynchronous, watch [connected].
     */
    fun enable(context: Context): Boolean = try {
        val cr = context.contentResolver
        val me = ComponentName(context, PowerControlService::class.java)
        val others = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').filter { it.isNotBlank() && ComponentName.unflattenFromString(it) != me }
        // listed but not bound (left over from a crash): take it out first so re-adding is a change
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, others.joinToString(":"))
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (others + me.flattenToString()).joinToString(":"))
        Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        true
    } catch (e: SecurityException) {
        Log.w(TAG, "enabling the power-control service was denied", e)
        false
    }

    /** disableSelf() needs no permission, so "off" always works. */
    fun disable(context: Context) {
        SleepTimer.cancel(context)
        runCatching { service?.disableSelf() }
    }

    /** Device (and, with HDMI-CEC, the TV) to standby. False = service off or action refused. */
    fun sleepNow(): Boolean =
        runCatching { service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) }.getOrNull() == true

    /** The system's own power menu (restart / power off, whatever the device offers). */
    fun powerMenu(): Boolean =
        runCatching { service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG) }.getOrNull() == true
}

/**
 * "Sleep in N minutes": a wall-clock deadline that ends in [PowerControl.sleepNow]. It never
 * touches the system's idle timeouts, so there is no user setting to put back afterwards.
 * The deadline is kept in prefs (elapsedRealtime + boot count), which makes it survive a
 * process death; a reboot or the device going to sleep on its own ends it.
 */
internal object SleepTimer {
    private const val PREFS = "quick_controls"
    private const val K_DEADLINE = "sleep_deadline_elapsed"
    private const val K_BOOT = "sleep_boot_count"
    private const val LATE_MS = 60_000L // found this long after the deadline: still honour it
    /** The lengths on offer, in minutes (Settings row and the home chip). */
    val PRESETS = listOf(15, 30, 60, 90)

    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private val _deadline = MutableStateFlow<Long?>(null)
    /** When the device will sleep, on the SystemClock.elapsedRealtime() clock; null = no timer. */
    val deadline: StateFlow<Long?> = _deadline

    private val tick = Runnable { onTick() }
    private val warn = Runnable {
        app?.let { Toast.makeText(it, "Sleep timer: going to sleep in 1 minute", Toast.LENGTH_LONG).show() }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun bootCount(c: Context): Int =
        runCatching { Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT) }.getOrDefault(-1)

    fun start(context: Context, minutes: Int) {
        val c = context.applicationContext.also { app = it }
        val at = SystemClock.elapsedRealtime() + minutes * 60_000L
        prefs(c).edit().putLong(K_DEADLINE, at).putInt(K_BOOT, bootCount(c)).apply()
        _deadline.value = at
        arm()
    }

    fun cancel(context: Context) {
        val c = context.applicationContext.also { app = it }
        handler.removeCallbacks(tick); handler.removeCallbacks(warn)
        if (_deadline.value != null || prefs(c).contains(K_DEADLINE)) prefs(c).edit().remove(K_DEADLINE).remove(K_BOOT).apply()
        _deadline.value = null
    }

    /**
     * One-button control (the home chip's OK): the next preset longer than what is left, and
     * past the longest one, off. So from nothing it steps 15 -> 30 -> 60 -> 90 -> off.
     */
    fun cycle(context: Context) {
        val leftMin = _deadline.value?.let { ((it - SystemClock.elapsedRealtime()).coerceAtLeast(0) + 59_999) / 60_000 } ?: 0
        val next = PRESETS.firstOrNull { it > leftMin }
        if (next != null) start(context, next) else cancel(context)
    }

    /** Re-adopt a timer set before this process started (no-op when one is already running). */
    fun restore(context: Context) {
        val c = context.applicationContext.also { app = it }
        if (_deadline.value != null) return
        val p = prefs(c)
        val at = p.getLong(K_DEADLINE, -1L)
        if (at < 0) return
        val left = at - SystemClock.elapsedRealtime()
        // elapsedRealtime restarts at boot, so a deadline from an earlier boot means nothing now
        if (p.getInt(K_BOOT, -1) != bootCount(c) || left < -LATE_MS || left > 24 * 3_600_000L) { cancel(c); return }
        _deadline.value = at
        arm()
    }

    private fun arm() {
        handler.removeCallbacks(tick); handler.removeCallbacks(warn)
        val left = (_deadline.value ?: return) - SystemClock.elapsedRealtime()
        handler.postDelayed(tick, left.coerceAtLeast(0))
        if (left > 90_000) handler.postDelayed(warn, left - 60_000)
    }

    private fun onTick() {
        val c = app ?: return
        val left = (_deadline.value ?: return) - SystemClock.elapsedRealtime()
        if (left > 250) { arm(); return } // the handler clock can run ahead of elapsedRealtime
        cancel(c)
        if (!PowerControl.sleepNow()) {
            Log.w(TAG, "sleep timer ended but the power-control service is off")
            Toast.makeText(c, "Sleep timer ended, but power controls are turned off", Toast.LENGTH_LONG).show()
        }
    }
}
