package com.ribin.lumentv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.view.KeyEvent
import coil.compose.AsyncImage
import coil.request.ImageRequest

/**
 * UI-side state of the top-right status tray (notification bell and sleep-timer chip in the
 * header row, now-playing pill under the clock). The dashboard hooks in at three separate places, so what they share
 * lives here instead of being threaded through MainActivity.
 */
internal object HomeStatusUi {
    val bellFocus = FocusRequester()
    val pillFocus = FocusRequester()
    val sleepFocus = FocusRequester()
    // what is on screen now: follows NotificationHub + the Settings toggles, one step behind,
    // so focus can be moved off an element before it goes away (see HomeStatus)
    var np by mutableStateOf<NowPlaying?>(null)
    var notes by mutableStateOf<List<SystemNote>>(emptyList())
    /** The sleep-timer chip is on screen (Power controls are on), see SleepChip.kt. */
    var sleep by mutableStateOf(false)
    var panelOpen by mutableStateOf(false)
    var bellFocused = false
    var sleepFocused = false
    var pillFocused = false
    /** The update chip sits between the clock row and the pill: let focus search find it. */
    var chipBetween = false
    var onFocused: () -> Unit = {}
    /** Back to the grid (the card the user came from). False when there is no card to go to. */
    var leave: () -> Boolean = { false }

    fun focusBell() = notes.isNotEmpty() && runCatching { bellFocus.requestFocus() }.isSuccess
    fun focusPill() = np != null && runCatching { pillFocus.requestFocus() }.isSuccess
    fun focusSleep() = sleep && runCatching { sleepFocus.requestFocus() }.isSuccess
    /** Step off the tray: the other tray element if there is one, else the grid. */
    fun leaveFrom(bell: Boolean) = (if (bell) focusPill() else focusBell()) || leave()
}

/**
 * Up from the weather strip enters the status tray (the strip itself swallows Up, so this sits
 * on its parent as a preview handler). Does nothing while the tray is empty.
 */
internal fun Modifier.upToStatusTray(): Modifier = onPreviewKeyEvent { e ->
    val ev = e.nativeKeyEvent
    ev.keyCode == KeyEvent.KEYCODE_DPAD_UP && ev.action == KeyEvent.ACTION_DOWN &&
        (HomeStatusUi.focusPill() || HomeStatusUi.focusSleep() || HomeStatusUi.focusBell())
}

internal fun isOkKey(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER ||
    code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER

/**
 * OK handling for the tray, same contract as the dashboard's cards: short press -> [onClick],
 * held >= 450 ms -> [onLongPress]. [downAt] < 0 means the DOWN didn't land here, so its UP is
 * ignored (no stray click from the press that opened / closed something).
 */
internal fun okKey(ev: KeyEvent, downAt: Long, setDownAt: (Long) -> Unit, onClick: () -> Unit, onLongPress: () -> Unit): Boolean {
    if (!isOkKey(ev.keyCode)) return false
    val now = android.os.SystemClock.uptimeMillis()
    when (ev.action) {
        KeyEvent.ACTION_DOWN -> when {
            ev.repeatCount == 0 -> setDownAt(now)
            downAt >= 0 && (ev.isLongPress || now - downAt >= 450L) -> { setDownAt(-1L); onLongPress() }
        }
        KeyEvent.ACTION_UP -> if (downAt >= 0) {
            setDownAt(-1L)
            if (now - downAt >= 450L) onLongPress() else onClick()
        }
    }
    return true
}

/**
 * The floating half of the status tray: the now-playing pill and, when opened from the bell,
 * the notifications panel. Both are overlays in the dashboard's root Box, so nothing in the
 * layout moves when they come and go. Shows nothing without notification access.
 */
@Composable
internal fun BoxScope.HomeStatus(
    ui: UiSettings, belowChip: Boolean, cardFocus: FocusRequester, firstPoster: FocusRequester, onFocused: () -> Unit,
) {
    val s = HomeStatusUi
    val hubNp by NotificationHub.nowPlaying.collectAsState()
    val hubNotes by NotificationHub.notifications.collectAsState()
    SideEffect {
        s.onFocused = onFocused
        s.chipBetween = belowChip
        s.leave = { runCatching { cardFocus.requestFocus() }.isSuccess || runCatching { firstPoster.requestFocus() }.isSuccess }
    }
    val np = hubNp.takeIf { ui.showNowPlaying }
    val notes = if (ui.showNotifications) hubNotes else emptyList()
    val power by PowerControl.connected.collectAsState()
    LaunchedEffect(np, notes, power) {
        // an element about to disappear hands its focus on first: removing a focused node
        // would leave the remote with nothing selected
        if (np == null && s.pillFocused) { s.pillFocused = false; if (!(power && s.focusSleep()) && !(notes.isNotEmpty() && s.focusBell())) s.leave() }
        if (notes.isEmpty() && s.bellFocused) { s.bellFocused = false; if (!(power && s.focusSleep()) && !(np != null && s.focusPill())) s.leave() }
        if (!power && s.sleepFocused) { s.sleepFocused = false; if (!(np != null && s.focusPill()) && !(notes.isNotEmpty() && s.focusBell())) s.leave() }
        s.np = np
        s.notes = notes
        s.sleep = power
    }
    s.np?.let {
        NowPlayingPill(it, Modifier.align(Alignment.TopEnd).padding(end = 36.dp, top = if (belowChip) 78.dp else 50.dp))
    }
    if (s.panelOpen) NotificationsPanel(s.notes, onClose = {
        s.panelOpen = false
        if (!s.focusBell() && !s.focusPill()) s.leave()
    })
}

/**
 * Compact glass pill under the clock: artwork (or the app's icon), title, "artist · app" and the
 * play/pause action. OK toggles playback, holding OK opens the app; Up goes to the bell,
 * Down / Back return to the grid. Static on purpose (no equaliser animation): the dashboard's
 * foreground is one cached layer and should only redraw when something really changes.
 */
@Composable
private fun NowPlayingPill(np: NowPlaying, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = HomeStatusUi
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val fa by animateFloatAsState(if (focused) 1f else 0f, tween(140), label = "npFocus")
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, spring(dampingRatio = 0.75f, stiffness = 900f), label = "npScale")
    val shape = RoundedCornerShape(12.dp)
    Column(modifier.widthIn(max = 204.dp), horizontalAlignment = Alignment.End) {
        Row(
            Modifier
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .focusRequester(s.pillFocus)
                .onFocusChanged {
                    if (it.isFocused != focused) { focused = it.isFocused; s.pillFocused = it.isFocused; if (it.isFocused) s.onFocused() }
                }
                .onKeyEvent { e ->
                    val ev = e.nativeKeyEvent
                    when {
                        isOkKey(ev.keyCode) -> okKey(ev, downAt, { downAt = it },
                            onClick = { NotificationHub.togglePlayPause() }, onLongPress = { NotificationHub.openPlayingApp(ctx) })
                        ev.action != KeyEvent.ACTION_DOWN -> false
                        ev.keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> s.leave() // no cards: default focus search
                        ev.keyCode == KeyEvent.KEYCODE_BACK -> { s.leave(); true }
                        ev.keyCode == KeyEvent.KEYCODE_DPAD_UP -> if (s.chipBetween) false else { s.focusSleep() || s.focusBell(); true }
                        ev.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> true // nothing to the right
                        else -> false // Left: default search (the weather strip)
                    }
                }
                .focusable()
                .clip(shape)
                .background(Color(0xE6161A23))
                .border(if (focused) 1.5.dp else 0.5.dp, Color.White.copy(alpha = 0.16f + 0.79f * fa), shape)
                .padding(start = 5.dp, top = 5.dp, bottom = 5.dp, end = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(28.dp).clip(RoundedCornerShape(7.dp)).background(Color(0xFF232936))) {
                when {
                    np.art != null -> Image(np.art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else -> {
                        // no bitmap from the session: the app's icon, covered by the art URI if it loads
                        val icon by produceState(AppIcons.peek(np.pkg), np.pkg) { value = AppIcons.badge(ctx, np.pkg) }
                        icon?.let { Image(it, null, Modifier.fillMaxSize()) }
                        if (np.artUri != null) {
                            // decoded at thumbnail size, never the full image
                            val request = remember(np.artUri) { ImageRequest.Builder(ctx).data(np.artUri).size(NotificationHub.ART_PX).build() }
                            AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
            Spacer(Modifier.width(9.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Txt(np.title, Color.White, 11.sp, FontWeight.SemiBold, maxLines = 1)
                Txt(listOfNotNull(np.subtitle, np.app).joinToString(" · "), Color(0xFF9AA3B2), 8.5.sp, FontWeight.Medium, maxLines = 1)
            }
            Spacer(Modifier.width(11.dp))
            // the action OK performs: pause bars while playing, a play triangle while paused
            Canvas(Modifier.size(10.dp)) {
                val c = Color.White.copy(alpha = 0.7f + 0.3f * fa)
                if (np.playing) {
                    val w = size.width * 0.3f; val r = CornerRadius(w * 0.3f)
                    drawRoundRect(c, Offset(size.width * 0.12f, 0f), Size(w, size.height), r)
                    drawRoundRect(c, Offset(size.width * 0.58f, 0f), Size(w, size.height), r)
                } else drawPath(
                    Path().apply { moveTo(size.width * 0.14f, 0f); lineTo(size.width, size.height / 2); lineTo(size.width * 0.14f, size.height); close() }, c,
                )
            }
        }
        // what the remote does here, only while focused
        if (fa > 0.01f) Txt(
            "OK ${if (np.playing) "pause" else "play"}  ·  hold to open ${np.app}",
            Color(0xFFB4BCCA), 8.sp, FontWeight.Medium,
            Modifier.padding(top = 6.dp, end = 2.dp).graphicsLayer { alpha = fa },
            shadow = Shadow(Color.Black.copy(alpha = 0.85f), Offset(0f, 1f), 8f), maxLines = 1,
        )
    }
}
