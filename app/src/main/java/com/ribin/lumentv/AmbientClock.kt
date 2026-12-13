package com.ribin.lumentv

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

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

/**
 * One sweep position (-1..2, every 1.1 s) shared by all poster loading shimmers, so a screen
 * of loading cards runs one animation instead of one each. Ticks on [AmbientClock] while any
 * shimmer is on screen ([users]), driven by [ShimmerClockDriver].
 */
internal object ShimmerClock {
    val x = mutableFloatStateOf(-1f)
    val users = mutableIntStateOf(0)
}

/** Runs [ShimmerClock]; put it once in the dashboard. Idle (suspended) while no shimmer shows. */
@Composable
internal fun ShimmerClockDriver() {
    LaunchedEffect(Unit) {
        snapshotFlow { ShimmerClock.users.intValue > 0 }.collectLatest { active ->
            if (!active) return@collectLatest
            var prev = 0L
            var time = 0f
            while (true) {
                val t = AmbientClock.awaitFrame()
                time += AmbientClock.dt(prev, t)
                prev = t
                ShimmerClock.x.floatValue = -1f + 3f * saw(time, 1.1f)
            }
        }
    }
}

/** 0..1..0 triangle wave with the given half-period (like a reversing linear tween). */
internal fun tri(time: Float, halfPeriod: Float): Float {
    val x = (time / halfPeriod) % 2f
    return if (x > 1f) 2f - x else x
}

/** 0..1 sawtooth with the given period (like a restarting linear tween). */
internal fun saw(time: Float, period: Float): Float = (time / period) % 1f
