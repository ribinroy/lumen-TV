package com.ribin.lumentv

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

/**
 * The quiet indicator in the header row, left of the clock: a small bell and the number of
 * notifications worth showing. Renders nothing (and takes no room) when there are none.
 * OK opens the panel; Right goes to the sleep chip, Down to the now-playing pill or the grid,
 * Back to the grid.
 */
@Composable
internal fun HeaderBell() {
    val s = HomeStatusUi
    val count = s.notes.size
    if (count == 0) return
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val open = { s.panelOpen = true }
    val fg = if (focused) Color(0xFF0A0E16) else Color(0xD1EEF1F6)
    Row(
        Modifier
            .focusRequester(s.bellFocus)
            .onFocusChanged {
                if (it.isFocused != focused) { focused = it.isFocused; s.bellFocused = it.isFocused; if (it.isFocused) s.onFocused() }
            }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isOkKey(ev.keyCode) -> okKey(ev, downAt, { downAt = it }, open, open)
                    ev.action != KeyEvent.ACTION_DOWN -> false
                    // with the update chip in between, default focus search finds it
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> if (s.chipBetween) false else s.leaveFrom(bell = true)
                    ev.keyCode == KeyEvent.KEYCODE_BACK -> { s.leave(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> { s.focusSleep(); true } // the sleep chip, if shown
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_UP -> true
                    else -> false // Left: default search (the weather strip)
                }
            }
            .focusable()
            .background(if (focused) Color.White.copy(0.92f) else Color.Transparent, RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(12.dp)) { drawBell(fg) }
        Spacer(Modifier.width(4.dp))
        Txt(if (count > 9) "9+" else "$count", fg, 10.5.sp, FontWeight.SemiBold, maxLines = 1,
            shadow = if (focused) null else Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 1f), 10f))
    }
}

/** Solid bell glyph on a 16-unit grid (drawn, no asset). */
private fun DrawScope.drawBell(c: Color) {
    val u = size.width / 16f
    drawPath(
        Path().apply {
            moveTo(4f * u, 11f * u); lineTo(4f * u, 7.4f * u)
            cubicTo(4f * u, 1.6f * u, 12f * u, 1.6f * u, 12f * u, 7.4f * u)
            lineTo(12f * u, 11f * u); lineTo(13.6f * u, 12.8f * u); lineTo(2.4f * u, 12.8f * u); close()
        },
        c,
    )
    drawCircle(c, 1.35f * u, Offset(8f * u, 14.6f * u))
}

private const val CLEAR_ALL = "\u0000clear" // row key of "Clear all" (can't collide with a notification key)

/**
 * The list behind the bell: a dark glass sheet under the header, newest first. Focus is
 * trapped by hand (as in the card menu), so it can't fall through to the grid behind.
 * OK opens a notification, holding OK dismisses it, the last row clears all, Back closes.
 */
@Composable
internal fun BoxScope.NotificationsPanel(notes: List<SystemNote>, onClose: () -> Unit) {
    val keys = remember(notes) { notes.map { it.key } + if (notes.any { it.clearable }) listOf(CLEAR_ALL) else emptyList() }
    val reqs = remember { HashMap<String, FocusRequester>() }
    fun req(k: String) = reqs.getOrPut(k) { FocusRequester() }
    var focusedKey by remember { mutableStateOf<String?>(null) }
    val lastIndex = remember { intArrayOf(0) } // where focus was, to land nearby when its row goes away
    LaunchedEffect(keys) {
        reqs.keys.retainAll(keys.toSet())
        if (notes.isEmpty()) { onClose(); return@LaunchedEffect }
        // first open, or the focused row was dismissed: take the row now in its place
        if (focusedKey == null || focusedKey !in keys) runCatching { req(keys[lastIndex[0].coerceIn(0, keys.lastIndex)]).requestFocus() }
    }
    val move: (String, Int) -> Unit = { k, d -> keys.getOrNull(keys.indexOf(k) + d)?.let { runCatching { req(it).requestFocus() } } }
    val onRowFocus: (String, Boolean) -> Unit = { k, f ->
        if (f) { focusedKey = k; lastIndex[0] = keys.indexOf(k).coerceAtLeast(0) } else if (focusedKey == k) focusedKey = null
    }
    // registered after the dashboard's HOME handler, so it wins while the panel is open
    BackHandler(enabled = true, onBack = onClose)
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(180)) }
    val now = remember(notes) { System.currentTimeMillis() } // ages as of opening / last change; no ticking

    Box(Modifier.matchParentSize().graphicsLayer { alpha = appear.value }.background(Color(0xB805070D)))
    Column(
        Modifier
            .align(Alignment.TopEnd)
            .padding(top = 48.dp, end = 30.dp)
            .width(330.dp)
            .graphicsLayer {
                alpha = appear.value
                translationY = (1f - appear.value) * -8.dp.toPx()
            }
            .background(Brush.verticalGradient(listOf(Color(0xFF1A2130), Color(0xFF11161F))), RoundedCornerShape(18.dp))
            .border(1.dp, Color.White.copy(0.14f), RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 14.dp),
    ) {
        Row(Modifier.padding(start = 10.dp, end = 10.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Txt("Notifications", Color.White, 15.sp, FontWeight.ExtraBold, Modifier.weight(1f), maxLines = 1)
            Txt("${notes.size}", Color(0xFF9AA3B2), 11.sp, FontWeight.SemiBold, maxLines = 1)
        }
        Column(
            Modifier.heightIn(max = 372.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            notes.forEach { note ->
                androidx.compose.runtime.key(note.key) {
                    NoteRow(
                        note, now, Modifier.focusRequester(req(note.key)),
                        onFocus = { onRowFocus(note.key, it) },
                        onMove = { move(note.key, it) },
                        onOpen = { if (NotificationHub.open(note)) onClose() },
                        onDismiss = { NotificationHub.dismiss(note) },
                        onBack = onClose,
                    )
                }
            }
            if (CLEAR_ALL in keys) PanelRow(
                Modifier.focusRequester(req(CLEAR_ALL)).height(36.dp),
                onFocus = { onRowFocus(CLEAR_ALL, it) }, onMove = { move(CLEAR_ALL, it) },
                onClick = { NotificationHub.dismissAll() }, onLongPress = {}, onBack = onClose,
            ) { focused ->
                Txt("Clear all", if (focused) Color(0xFF0A0E16) else Color(0xFFFF9C9C), 12.sp, FontWeight.SemiBold,
                    Modifier.align(Alignment.CenterStart), maxLines = 1)
            }
        }
        Txt("OK open   ·   Hold OK dismiss   ·   Back close", Color(0xFF6F7887), 8.5.sp, FontWeight.Medium,
            Modifier.padding(start = 10.dp, top = 10.dp), maxLines = 1)
    }
}

@Composable
private fun NoteRow(
    note: SystemNote, now: Long, modifier: Modifier,
    onFocus: (Boolean) -> Unit, onMove: (Int) -> Unit, onOpen: () -> Unit, onDismiss: () -> Unit, onBack: () -> Unit,
) {
    val ctx = LocalContext.current
    PanelRow(modifier, onFocus, onMove, onClick = onOpen, onLongPress = onDismiss, onBack = onBack) { focused ->
        val dim = if (focused) Color(0xFF4A5261) else Color(0xFF9AA3B2)
        Row {
            val icon by produceState(AppIcons.peek(note.pkg), note.pkg) { value = AppIcons.badge(ctx, note.pkg) }
            Box(Modifier.padding(top = 1.dp).size(20.dp).clip(RoundedCornerShape(5.dp))) {
                icon?.let { Image(it, null, Modifier.fillMaxSize()) }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Txt(note.app, dim, 8.5.sp, FontWeight.SemiBold, Modifier.weight(1f), maxLines = 1)
                    Txt(age(now, note.postTime), dim, 8.5.sp, FontWeight.Medium, maxLines = 1)
                }
                Spacer(Modifier.height(2.dp))
                Txt(note.title, if (focused) Color(0xFF0A0E16) else Color(0xFFE6EAF2), 12.sp, FontWeight.SemiBold, maxLines = 1)
                if (note.text.isNotEmpty()) Txt(note.text, dim, 10.sp, FontWeight.Medium, Modifier.padding(top = 1.dp), maxLines = 2)
            }
        }
    }
}

/** One focusable row of the panel: white when focused, every direction handled here. */
@Composable
private fun PanelRow(
    modifier: Modifier, onFocus: (Boolean) -> Unit, onMove: (Int) -> Unit,
    onClick: () -> Unit, onLongPress: () -> Unit, onBack: () -> Unit,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val bg by animateFloatAsState(if (focused) 1f else 0f, tween(110), label = "noteRow")
    val shape = RoundedCornerShape(11.dp)
    Box(
        modifier
            .fillMaxWidth()
            .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; onFocus(it.isFocused) } }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isOkKey(ev.keyCode) -> okKey(ev, downAt, { downAt = it }, onClick, onLongPress)
                    ev.action != KeyEvent.ACTION_DOWN -> false
                    ev.keyCode == KeyEvent.KEYCODE_BACK -> { onBack(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_UP -> { onMove(-1); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> { onMove(1); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
            .focusable()
            .clip(shape)
            .background(Color.White.copy(alpha = 0.92f * bg), shape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) { content(focused) }
}

private fun age(now: Long, then: Long): String {
    val min = (now - then) / 60_000L
    return when {
        min < 1 -> "now"
        min < 60 -> "$min min"
        min < 24 * 60 -> "${min / 60} h"
        else -> "${min / (24 * 60)} d"
    }
}

// ---- Settings: the "Notification access" row ----

/** What the Settings row shows and does; built by [rememberNotificationAccess]. */
internal class NotificationAccess(val subtitle: String, val onClick: () -> Unit)

private fun listenerSettingsIntent() =
    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

/**
 * State for the Settings row. Granted is re-read on every resume (back from the system screen)
 * and whenever the listener (dis)connects, e.g. right after the adb grant. OK opens the system
 * "Notification access" screen where the device has one; Android TV builds often don't, and
 * then the row spells out the adb command instead.
 */
@Composable
internal fun rememberNotificationAccess(): NotificationAccess {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val connected by NotificationHub.connected.collectAsState()
    var granted by remember { mutableStateOf(NotificationHub.accessGranted(ctx)) }
    LaunchedEffect(lifecycleOwner, connected) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) { granted = NotificationHub.accessGranted(ctx) }
    }
    var hasScreen by remember { mutableStateOf(listenerSettingsIntent().resolveActivity(ctx.packageManager) != null) }
    // Android 10 and older never bind listeners on low-RAM devices, whatever is granted
    val blocked = remember { Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q && isLowRam(ctx) }
    val subtitle = when {
        granted -> "On: Home can show what's playing and system notifications"
        blocked -> "Not available: this Android version blocks it on low-memory devices"
        hasScreen -> "Off: press OK, then allow LumenTV in the system screen"
        else -> "Off: run once from a computer:  adb shell cmd notification allow_listener ${NotificationHub.componentShort(ctx)}"
    }
    return NotificationAccess(subtitle) {
        // if the screen turns out not to open after all, fall back to the adb text
        if (hasScreen && runCatching { ctx.startActivity(listenerSettingsIntent()) }.isFailure) hasScreen = false
    }
}

private fun isLowRam(ctx: Context) =
    (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
