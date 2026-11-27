package com.ribin.lumentv

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Three big soft blobs that slowly drift and breathe, tinted by [target].
 * Color changes cross-fade over ~5.5s so focus moves feel gentle.
 */
@Composable
fun AmbientGlow(target: Color, modifier: Modifier = Modifier) {
    val amb by animateColorAsState(target, tween(5500), label = "amb")
    val tr = rememberInfiniteTransition(label = "amb-drift")
    val p1 by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(17_000, easing = LinearEasing), RepeatMode.Reverse), label = "p1")
    val p2 by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(23_000, easing = LinearEasing), RepeatMode.Reverse), label = "p2")
    val p3 by tr.animateFloat(0f, 1f, infiniteRepeatable(tween(29_000, easing = LinearEasing), RepeatMode.Reverse), label = "p3")

    val c1 = amb
    val c2 = lerp(amb, Color(0xFF78B4FF), 0.32f)
    val c3 = lerp(amb, Color.Black, 0.22f)

    Canvas(modifier.fillMaxSize()) {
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
