package com.ribin.lumentv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/**
 * The sleep timer in the header row, between the bell and the clock: a small moon, with the
 * time left beside it while a timer runs. OK steps through the presets and then off
 * ([SleepTimer.cycle]); holding OK turns it off. Left goes to the bell, Down to the now-playing
 * pill or the grid, Back to the grid. Only there while Power controls are on (Settings > Quick
 * controls): without that service a timer could not put the device to sleep.
 */
@Composable
internal fun HeaderSleep() {
    val s = HomeStatusUi
    if (!s.sleep) return
    val ctx = LocalContext.current
    val deadline by SleepTimer.deadline.collectAsState()
    // re-read the clock once a minute, and once a second in the last minute: the dashboard's
    // foreground is one cached layer, so the label should change only when its text does
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(deadline) {
        val at = deadline ?: return@LaunchedEffect
        while (true) {
            val left = at - SystemClock.elapsedRealtime()
            if (left <= 0) break
            delay(if (left > 60_000) (left - 1) % 60_000 + 50 else 1_000)
            tick++
        }
    }
    val left = remember(deadline, tick) { deadline?.let { (it - SystemClock.elapsedRealtime()).coerceAtLeast(0) } }
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val label = when {
        left == null -> if (focused) "Sleep timer" else null
        left >= 60_000 -> "${(left + 59_999) / 60_000} min"
        else -> "${left / 1000} s"
    }
    val fg = when {
        focused -> Color(0xFF0A0E16)
        left != null -> Color(0xD1EEF1F6)
        else -> Color(0x8CEEF1F6) // no timer: the moon stays quiet
    }
    Row(
        Modifier
            .focusRequester(s.sleepFocus)
            .onFocusChanged {
                if (it.isFocused != focused) { focused = it.isFocused; s.sleepFocused = it.isFocused; if (it.isFocused) s.onFocused() }
            }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                when {
                    isOkKey(ev.keyCode) -> okKey(ev, downAt, { downAt = it },
                        onClick = { SleepTimer.cycle(ctx) }, onLongPress = { SleepTimer.cancel(ctx) })
                    ev.action != KeyEvent.ACTION_DOWN -> false
                    // with the update chip in between, default focus search finds it
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> if (s.chipBetween) false else s.focusPill() || s.leave()
                    ev.keyCode == KeyEvent.KEYCODE_BACK -> { s.leave(); true }
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> s.focusBell() // no bell: default search (the weather strip)
                    ev.keyCode == KeyEvent.KEYCODE_DPAD_UP || ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> true
                    else -> false
                }
            }
            .focusable()
            .background(if (focused) Color.White.copy(0.92f) else Color.Transparent, RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(12.dp)) { drawMoon(fg) }
        if (label != null) {
            Spacer(Modifier.width(4.dp))
            Txt(label, fg, 10.5.sp, FontWeight.SemiBold, maxLines = 1,
                shadow = if (focused) null else Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 1f), 10f))
        }
    }
}

/** Crescent moon on a 16-unit grid (drawn, no asset): a disc with an offset disc cut out. */
private fun DrawScope.drawMoon(c: Color) {
    val u = size.width / 16f
    val disc = Path().apply { addOval(Rect(Offset(7.6f * u, 8.2f * u), 6.2f * u)) }
    val cut = Path().apply { addOval(Rect(Offset(10.6f * u, 5.6f * u), 5.2f * u)) }
    drawPath(Path.combine(PathOperation.Difference, disc, cut), c)
}
