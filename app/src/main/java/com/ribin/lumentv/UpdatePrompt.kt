package com.ribin.lumentv

import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The remote must have been still this long before the prompt may take focus. */
internal const val PROMPT_IDLE_MS = 3_000L

/** OK is ignored this long after the prompt appears: that press was meant for what was behind it. */
private const val PROMPT_ARM_MS = 600L

/**
 * "A new version is available" card in the bottom-right corner of Home. It takes focus, so OK
 * installs right away; Later / Back close it. Focus is trapped by hand, as in the card menu.
 */
@Composable
internal fun BoxScope.UpdatePrompt(version: String, onFocused: () -> Unit, onInstall: () -> Unit, onLater: () -> Unit) {
    val install = remember { FocusRequester() }
    val later = remember { FocusRequester() }
    val shownAt = remember { SystemClock.uptimeMillis() }
    val armed: (() -> Unit) -> Unit = { if (SystemClock.uptimeMillis() - shownAt >= PROMPT_ARM_MS) it() }
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        runCatching { install.requestFocus() }
        appear.animateTo(1f, tween(220))
    }
    // registered after the dashboard's HOME handler, so it wins while the prompt is open
    BackHandler(enabled = true, onBack = onLater)

    Column(
        Modifier
            .align(Alignment.BottomEnd)
            .padding(end = 30.dp, bottom = 26.dp)
            .width(290.dp)
            .graphicsLayer {
                alpha = appear.value
                translationY = (1f - appear.value) * 12.dp.toPx()
            }
            .background(Brush.verticalGradient(listOf(Color(0xFF1A2130), Color(0xFF11161F))), RoundedCornerShape(18.dp))
            .border(1.dp, Color.White.copy(0.14f), RoundedCornerShape(18.dp))
            .padding(16.dp),
    ) {
        Txt("LumenTV $version is available", Color.White, 14.sp, FontWeight.ExtraBold, maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Txt("You have ${Updater.currentVersion}. Home restarts after the update.", Color(0xFF9AA3B2), 10.5.sp, FontWeight.Medium, maxLines = 2)
        Spacer(Modifier.height(13.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PromptButton("Install now", Modifier.focusRequester(install), onFocused, { armed(onInstall) }, onRight = { later.requestFocus() })
            PromptButton("Later", Modifier.focusRequester(later), onFocused, { armed(onLater) }, onLeft = { install.requestFocus() })
        }
    }
}

@Composable
private fun PromptButton(
    text: String, modifier: Modifier, onFocused: () -> Unit, onClick: () -> Unit,
    onLeft: () -> Unit = {}, onRight: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    var downAt by remember { mutableStateOf(-1L) }
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .onFocusChanged { if (it.isFocused && !focused) onFocused(); focused = it.isFocused }
            .onKeyEvent { e ->
                val ev = e.nativeKeyEvent
                val down = ev.action == KeyEvent.ACTION_DOWN
                when (ev.keyCode) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) onLeft(); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) onRight(); true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> true
                    else -> handleSelectKey(ev, downAt, { downAt = it }, onClick, onClick)
                }
            }
            .focusable()
            .background(if (focused) Color.White.copy(0.92f) else Color.White.copy(0.08f), shape)
            .border(1.dp, Color.White.copy(if (focused) 0f else 0.16f), shape)
            .padding(horizontal = 15.dp, vertical = 7.dp),
    ) {
        Txt(text, if (focused) Color(0xFF0A0E16) else Color(0xFFCFE0FF), 11.5.sp, FontWeight.SemiBold, maxLines = 1)
    }
}
