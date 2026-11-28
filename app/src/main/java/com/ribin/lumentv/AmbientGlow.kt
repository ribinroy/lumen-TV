package com.ribin.lumentv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Three big soft blobs that slowly drift and breathe, tinted by [target].
 * Color changes cross-fade over ~5.5s so focus moves feel gentle. Driven by [AmbientClock]
 * (~25 fps, paused while the user navigates) and read only in the draw phase, so it never
 * recomposes per frame.
 */
@Composable
fun AmbientGlow(target: Color, modifier: Modifier = Modifier) {
    val time by rememberAmbientTime()
    // colour cross-fade on the ambient clock: from -> target over FADE seconds
    val fade = remember { ColorFade(target) }
    fade.retarget(target) { time }

    Canvas(modifier.fillMaxSize()) {
        val t = time
        val amb = fade.at(t)
        val p1 = tri(t, 17f); val p2 = tri(t, 23f); val p3 = tri(t, 29f)
        val c1 = amb
        val c2 = lerp(amb, Color(0xFF78B4FF), 0.32f)
        val c3 = lerp(amb, Color.Black, 0.22f)
        val w = size.width; val h = size.height
        fun blob(cx: Float, cy: Float, r: Float, color: Color, a: Float) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(color.copy(alpha = a), Color.Transparent),
                    center = Offset(cx, cy), radius = r,
                ),
                radius = r, center = Offset(cx, cy),
            )
        }
        blob(w * (0.04f + 0.34f * p1), h * (-0.05f + 0.30f * p1), 720f * (1f + 0.18f * p1), c1, 0.34f)
        blob(w * (0.96f - 0.32f * p2), h * (0.12f + 0.30f * p2), 620f * (1.08f - 0.18f * p2), c2, 0.30f)
        blob(w * (0.42f + 0.30f * p3), h * (1.06f - 0.34f * p3), 560f * (1f + 0.20f * p3), c3, 0.26f)
    }
}

/** A colour that eases from its last value to a new target over [FADE_S] ambient seconds. */
private class ColorFade(initial: Color) {
    private var from = initial
    private var to = initial
    private var start = 0f

    fun retarget(target: Color, now: () -> Float) {
        if (target == to) return
        val t = now()
        from = at(t)
        to = target
        start = t
    }

    fun at(time: Float): Color {
        val p = ((time - start) / FADE_S).coerceIn(0f, 1f)
        val e = p * p * (3f - 2f * p) // smoothstep
        return lerp(from, to, e)
    }

    companion object { const val FADE_S = 5.5f }
}
