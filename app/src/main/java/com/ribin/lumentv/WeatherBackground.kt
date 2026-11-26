package com.ribin.lumentv

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun WeatherBackground(weather: Weather, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        if (w <= 0f || h <= 0f) return@BoxWithConstraints
        when (weather) {
            Weather.RAIN -> RainLayer(w, h)
            Weather.SNOW -> SnowLayer(w, h)
            Weather.CLEAR -> ClearLayer(w, h)
            Weather.CLOUDS -> CloudsLayer(w, h)
        }
    }
}

private class Drop(var x: Float, var y: Float, val len: Float, val speed: Float, val alpha: Float, val wide: Boolean)

@Composable
private fun RainLayer(w: Float, h: Float) {
    val drops = remember(w, h) {
        List(150) {
            val near = Random.nextFloat() < 0.45f
            Drop(
                x = Random.nextFloat() * w,
                y = Random.nextFloat() * h,
                len = if (near) 40f + Random.nextFloat() * 35f else 18f + Random.nextFloat() * 20f,
                speed = if (near) 1700f + Random.nextFloat() * 900f else 1100f + Random.nextFloat() * 700f,
                alpha = if (near) 0.45f + Random.nextFloat() * 0.35f else 0.2f + Random.nextFloat() * 0.25f,
                wide = near,
            )
        }
    }
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(w, h) {
        var prev = 0L
        while (true) withFrameNanos { t ->
            val dt = if (prev == 0L) 0f else (t - prev) / 1_000_000_000f
            prev = t
            for (d in drops) {
                d.y += d.speed * dt
                d.x += d.speed * dt * 0.17f // slight slant
                if (d.y > h) { d.y = -d.len; d.x = Random.nextFloat() * w }
            }
            tick = t
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        tick // subscribe
        for (d in drops) {
            drawLine(
                color = Color(0xFFE6F0FF).copy(alpha = d.alpha),
                start = Offset(d.x, d.y),
                end = Offset(d.x - d.len * 0.17f, d.y + d.len),
                strokeWidth = if (d.wide) 3f else 2f,
                cap = StrokeCap.Round,
            )
        }
    }
}

private class Flake(var x: Float, var y: Float, val r: Float, val speed: Float, val alpha: Float, val phase: Float)

@Composable
private fun SnowLayer(w: Float, h: Float) {
    val flakes = remember(w, h) {
        List(120) {
            Flake(
                x = Random.nextFloat() * w,
                y = Random.nextFloat() * h,
                r = 2f + Random.nextFloat() * 4f,
                speed = 30f + Random.nextFloat() * 50f,
                alpha = 0.3f + Random.nextFloat() * 0.55f,
                phase = Random.nextFloat() * 6.28f,
            )
        }
    }
    var tick by remember { mutableStateOf(0f) }
    LaunchedEffect(w, h) {
        var prev = 0L
        while (true) withFrameNanos { t ->
            val dt = if (prev == 0L) 0f else (t - prev) / 1_000_000_000f
            prev = t
            tick += dt
            for (f in flakes) {
                f.y += f.speed * dt
                f.x += sin(tick + f.phase) * 12f * dt
                if (f.y > h) { f.y = -f.r; f.x = Random.nextFloat() * w }
            }
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        tick
        for (f in flakes) {
            drawCircle(Color(0xFFEAF1FF).copy(alpha = f.alpha), radius = f.r, center = Offset(f.x, f.y))
        }
    }
}

@Composable
private fun ClearLayer(w: Float, h: Float) {
    val tr = rememberInfiniteTransition(label = "clear")
    val pulse by tr.animateFloat(
        0.92f, 1.06f,
        infiniteRepeatable(tween(7000, easing = LinearEasing), RepeatMode.Reverse), label = "pulse",
    )
    Canvas(Modifier.fillMaxSize()) {
        val c = Offset(w * 0.82f, h * 0.12f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0x8CFFD68C), Color(0x38FFB95A), Color(0x00FFB450)),
                center = c, radius = 460f * pulse,
            ),
            radius = 460f * pulse, center = c,
        )
    }
}

private class Cloud(var x: Float, val y: Float, val rx: Float, val speed: Float, val alpha: Float)

@Composable
private fun CloudsLayer(w: Float, h: Float) {
    val clouds = remember(w, h) {
        List(6) {
            Cloud(
                x = Random.nextFloat() * w,
                y = Random.nextFloat() * h * 0.5f,
                rx = 220f + Random.nextFloat() * 220f,
                speed = 12f + Random.nextFloat() * 18f,
                alpha = 0.10f + Random.nextFloat() * 0.14f,
            )
        }
    }
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(w, h) {
        var prev = 0L
        while (true) withFrameNanos { t ->
            val dt = if (prev == 0L) 0f else (t - prev) / 1_000_000_000f
            prev = t
            for (c in clouds) { c.x += c.speed * dt; if (c.x - c.rx > w) c.x = -c.rx }
            tick = t
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        tick
        for (c in clouds) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color(0xFF8CA0C0).copy(alpha = c.alpha), Color(0x00000000)),
                    center = Offset(c.x, c.y), radius = c.rx,
                ),
                radius = c.rx, center = Offset(c.x, c.y),
            )
        }
    }
}
