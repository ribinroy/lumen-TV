package com.ribin.lumentv

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay

/**
 * Frame source for the background animations (ambient glow, weather). They drift slowly, so
 * ~25 fps is plenty, and they hold still while the user is moving focus — the card / nav
 * animations then get the whole (weak) GPU of the stick. Saves a constant chunk of CPU too.
 */
internal object AmbientClock {
    private const val FRAME_MS = 40L  // ~25 fps
    private const val HOLD_MS = 700L  // pause this long after each D-pad move

    /** Suspends until the next background frame; returns its frame time (ns). */
    suspend fun awaitFrame(): Long {
        while (true) {
            delay(FRAME_MS)
            if (SystemClock.uptimeMillis() - NavInput.lastUserMoveAt >= HOLD_MS) return withFrameNanos { it }
        }
    }

    /** Seconds between two frame times, capped so a pause never makes things jump. */
    fun dt(prev: Long, now: Long): Float = if (prev == 0L) 0f else ((now - prev) / 1_000_000_000f).coerceAtMost(0.1f)
}

/** Running background time in seconds (stands still while paused). Read it in draw lambdas. */
@Composable
internal fun rememberAmbientTime(): State<Float> {
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        var prev = 0L
        while (true) {
            val t = AmbientClock.awaitFrame()
            time.floatValue += AmbientClock.dt(prev, t)
            prev = t
        }
    }
    return time
}

/** 0..1..0 triangle wave with the given half-period (like a reversing linear tween). */
internal fun tri(time: Float, halfPeriod: Float): Float {
    val x = (time / halfPeriod) % 2f
    return if (x > 1f) 2f - x else x
}

/** 0..1 sawtooth with the given period (like a restarting linear tween). */
internal fun saw(time: Float, period: Float): Float = (time / period) % 1f
