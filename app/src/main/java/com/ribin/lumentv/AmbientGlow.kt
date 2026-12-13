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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp

/**
 * Three big soft blobs that slowly drift and breathe, tinted by [target].
 * Color changes cross-fade over ~5.5s so focus moves feel gentle. Driven by [AmbientClock]
 * (~25 fps, paused while the user navigates). Both the clock and [target] are read only in the
 * draw phase, so neither a frame nor a focus move recomposes anything: a new colour just
 * redraws this (own) layer.
 */
@Composable
fun AmbientGlow(target: () -> Color, modifier: Modifier = Modifier) {
    val time by rememberAmbientTime()
    // colour cross-fade on the ambient clock: from -> target over FADE seconds (retargeted in
    // draw, where the time is read, not during composition)
    val fade = remember { ColorFade() }
    // one fixed gradient per blob, rebuilt only when its colour changes (i.e. during a fade);
    // position and size come from translate/scale, the blob's alpha from the draw call
    val blobs = remember { List(3) { BlobBrush() } }

    Canvas(modifier.fillMaxSize()) {
        val t = time
        val amb = fade.at(t, target())
        val p1 = tri(t, 17f); val p2 = tri(t, 23f); val p3 = tri(t, 29f)
        val c1 = amb
        val c2 = lerp(amb, Color(0xFF78B4FF), 0.32f)
        val c3 = lerp(amb, Color.Black, 0.22f)
        val w = size.width; val h = size.height
        fun blob(b: BlobBrush, cx: Float, cy: Float, r: Float, color: Color, a: Float) {
            val s = r / BlobBrush.R
            translate(cx, cy) {
                scale(s, s, pivot = Offset.Zero) {
                    drawCircle(b.of(color), radius = BlobBrush.R, center = Offset.Zero, alpha = a)
                }
            }
        }
        blob(blobs[0], w * (0.04f + 0.34f * p1), h * (-0.05f + 0.30f * p1), 720f * (1f + 0.18f * p1), c1, 0.34f)
        blob(blobs[1], w * (0.96f - 0.32f * p2), h * (0.12f + 0.30f * p2), 620f * (1.08f - 0.18f * p2), c2, 0.30f)
        blob(blobs[2], w * (0.42f + 0.30f * p3), h * (1.06f - 0.34f * p3), 560f * (1f + 0.20f * p3), c3, 0.26f)
    }
}

/**
 * A radial colour -> transparent gradient of radius [R] around the origin, cached per colour.
 * Drawn with `alpha = a` it matches a gradient from `color.copy(alpha = a)`.
 */
private class BlobBrush {
    private var color: Color? = null
    private var brush: Brush? = null

    fun of(c: Color): Brush {
        if (c != color || brush == null) {
            color = c
            brush = Brush.radialGradient(listOf(c.copy(alpha = 1f), Color.Transparent), center = Offset.Zero, radius = R)
        }
        return brush!!
    }

    companion object { const val R = 100f }
}

/** A colour that eases from its last value to a new target over [FADE_S] ambient seconds. */
private class ColorFade {
    private var from: Color? = null
    private var to: Color? = null
    private var start = 0f

    /** The colour at [time], first retargeting to [target] if it changed. */
    fun at(time: Float, target: Color): Color {
        if (to == null) { from = target; to = target; start = time }
        if (target != to) {
            from = current(time)
            to = target
            start = time
        }
        return current(time)
    }

    private fun current(time: Float): Color {
        val p = ((time - start) / FADE_S).coerceIn(0f, 1f)
        val e = p * p * (3f - 2f * p) // smoothstep
        return lerp(from!!, to!!, e)
    }

    companion object { const val FADE_S = 5.5f }
}
