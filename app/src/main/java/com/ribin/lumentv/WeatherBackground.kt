package com.ribin.lumentv

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun WeatherBackground(weather: Weather, isDay: Boolean, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        if (w <= 0f || h <= 0f) return@BoxWithConstraints
        when (weather) {
            Weather.RAIN -> RainLayer(w, h)
            Weather.SNOW -> SnowLayer(w, h)
            // clear/clouds: sun by day, moon + stars by night
            Weather.CLEAR -> if (isDay) ClearLayer(w, h) else MoonLayer(w, h)
            Weather.CLOUDS -> if (isDay) CloudsLayer(w, h) else MoonLayer(w, h)
        }
    }
}

private class Bead(val x: Float, val y: Float, val r: Float)
private class Runner(var x: Float, var y: Float, val w: Float, val speed: Float, var top: Float, var wob: Float)

/** A single glass water droplet: soft body, refraction shadow, bright specular highlight. */
private fun DrawScope.drawBead(x: Float, y: Float, r: Float, bright: Float = 1f) {
    val c = Offset(x, y)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White.copy(0.02f), Color.White.copy(0.11f * bright), Color.White.copy(0.015f)),
            center = Offset(x - r * 0.15f, y - r * 0.15f), radius = r * 1.15f,
        ),
        radius = r * 1.1f, center = c,
    )
    // lower-right refraction edge (reads as glass thickness)
    drawCircle(Color.White.copy(0.14f * bright), r * 0.42f, Offset(x + r * 0.34f, y + r * 0.38f))
    // bright specular highlight, upper-left
    drawCircle(Color.White.copy(0.55f * bright), r * 0.26f, Offset(x - r * 0.32f, y - r * 0.34f))
}

/** Rain-on-glass: static condensation beads + a few slow runners that trickle down leaving wet trails. */
@Composable
private fun RainLayer(w: Float, h: Float) {
    val beads = remember(w, h) {
        List(150) { Bead(Random.nextFloat() * w, Random.nextFloat() * h, 1.4f + Random.nextFloat() * 4.2f) }
    }
    val runners = remember(w, h) {
        List(9) {
            val y = Random.nextFloat() * h
            Runner(Random.nextFloat() * w, y, 2.6f + Random.nextFloat() * 4.5f, 16f + Random.nextFloat() * 40f, y, Random.nextFloat() * 6.28f)
        }
    }
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(w, h) {
        var prev = 0L
        while (true) AmbientClock.awaitFrame().let { t ->
            val dt = AmbientClock.dt(prev, t)
            prev = t
            for (rn in runners) {
                rn.y += rn.speed * dt       // slow trickle, straight down
                if (rn.y > h + 14f) { rn.y = -12f; rn.x = Random.nextFloat() * w; rn.top = rn.y }
            }
            tick = t
        }
    }
    // static condensation, in its own layer so it is recorded once: sharing the runners' layer
    // re-recorded all 150 beads (3 draws + a gradient each) on every runner frame
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        for (b in beads) drawBead(b.x, b.y, b.r, bright = 0.85f)
    }
    // animated runners + their wet trails
    Canvas(Modifier.fillMaxSize()) {
        tick // subscribe
        for (rn in runners) {
            drawLine(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(0.0f), Color.White.copy(0.07f)),
                    startY = rn.top, endY = rn.y,
                ),
                start = Offset(rn.x, rn.top), end = Offset(rn.x, rn.y),
                strokeWidth = rn.w * 1.25f, cap = StrokeCap.Round,
            )
            drawBead(rn.x, rn.y, rn.w * 1.7f, bright = 1.1f) // heavy head drop
        }
    }
}

private class Flake(var x: Float, var y: Float, val r: Float, val speed: Float, val alpha: Float, val phase: Float)

@Composable
private fun SnowLayer(w: Float, h: Float) {
    val flakes = remember(w, h) {
        List(95) {
            Flake(
                x = Random.nextFloat() * w,
                y = Random.nextFloat() * h,
                r = 1.5f + Random.nextFloat() * 3f,
                speed = 26f + Random.nextFloat() * 46f,
                alpha = 0.1f + Random.nextFloat() * 0.26f, // softer so it doesn't fight text
                phase = Random.nextFloat() * 6.28f,
            )
        }
    }
    var tick by remember { mutableStateOf(0f) }
    LaunchedEffect(w, h) {
        var prev = 0L
        while (true) AmbientClock.awaitFrame().let { t ->
            val dt = AmbientClock.dt(prev, t)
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

// Sun style: 2 = clean sunburst (picked)
private const val SUN_VARIANT = 2
private const val SUN_DEMO = false

private class Mote(var x: Float, var y: Float, val r: Float, val speed: Float, val alpha: Float, val phase: Float)

@Composable
private fun ClearLayer(w: Float, h: Float) {
    // slow pulse / sway / ray rotation on the shared ambient clock (read in draw only)
    val clock by rememberAmbientTime()
    val motes = remember(w, h) {
        List(18) {
            Mote(
                x = w * 0.45f + Random.nextFloat() * w * 0.55f,
                y = Random.nextFloat() * h * 0.75f,
                r = 1.1f + Random.nextFloat() * 2.4f,
                speed = 5f + Random.nextFloat() * 11f,
                alpha = 0.12f + Random.nextFloat() * 0.35f,
                phase = Random.nextFloat() * 6.28f,
            )
        }
    }
    var time by remember { mutableStateOf(0f) }
    LaunchedEffect(w, h) {
        var prev = 0L
        while (true) AmbientClock.awaitFrame().let { t ->
            val dt = AmbientClock.dt(prev, t)
            prev = t
            time += dt
            for (m in motes) {
                m.y -= m.speed * dt // dust drifts gently upward
                m.x += sin(time * 0.5f + m.phase) * 6f * dt
                if (m.y < -4f) { m.y = h * 0.78f; m.x = w * 0.45f + Random.nextFloat() * w * 0.55f }
            }
        }
    }
    // Hoisted once: a single ray silhouette that all 16 sunburst rays reuse under
    // rotation, so the (continuously animating) sun allocates zero Paths per frame
    // — this runs forever behind the dashboard, so it matters most on low-RAM GPUs.
    val sunRay = remember(w, h) {
        val s = Offset(w * 0.9f, -h * 0.03f)
        val len = (w + h) * 1.25f
        val hw = 3.2f
        Path().apply {
            moveTo(s.x - hw, s.y); lineTo(s.x + hw, s.y)
            lineTo(s.x + hw * 2.2f, s.y + len); lineTo(s.x - hw * 2.2f, s.y + len); close()
        }
    }
    var demoVariant by remember { mutableStateOf(0) }
    if (SUN_DEMO) {
        LaunchedEffect(Unit) { while (true) { delay(7000); demoVariant = (demoVariant + 1) % 3 } }
    }
    val variant = if (SUN_DEMO) demoVariant else SUN_VARIANT
    val sun = Offset(w * 0.9f, -h * 0.03f)
    // Gradients built once per size, not per frame: what animates is applied at draw time
    // (ray alpha via `alpha =`, bloom pulse via scale around the sun), same look as before.
    val brushes = remember(w, h) { SunBrushes(w, h, sun) }
    Canvas(Modifier.fillMaxSize()) {
        time // subscribe to motes
        val pulse = 0.97f + 0.07f * tri(clock, 6.5f)
        val sway = -2.5f + 5f * tri(clock, 15f)
        val rayRot = 360f * saw(clock, 110f)
        // warm golden-hour atmosphere pooling from the sun corner (all variants)
        drawRect(brush = brushes.wash, size = size)
        drawRect(brush = brushes.pool, size = size)

        when (variant) {
            // ---- Variant 1: soft broad sunbeams fanning into the room ----
            1 -> {
                val beamLen = (w + h) * 1.35f
                for (i in 0 until 4) {
                    rotate(degrees = 13f + i * 17f + sway, pivot = sun) {
                        val hw = 34f + i * 8f
                        val a = 0.05f * (0.7f + 0.3f * sin(time * 0.4f + i * 1.7f).toFloat())
                        val beam = Path().apply {
                            moveTo(sun.x - hw, sun.y); lineTo(sun.x + hw, sun.y)
                            lineTo(sun.x + hw * 2.2f, sun.y + beamLen); lineTo(sun.x - hw * 2.2f, sun.y + beamLen); close()
                        }
                        drawPath(beam, brush = Brush.verticalGradient(
                            listOf(Color(0xFFFFE7BC).copy(alpha = a), Color.Transparent),
                            startY = sun.y, endY = sun.y + beamLen * 0.7f))
                    }
                }
            }
            // ---- Variant 2: clean symmetric sunburst, slowly rotating ----
            2 -> {
                rotate(degrees = rayRot * 0.5f + sway, pivot = sun) {
                    val count = 16
                    for (i in 0 until count) {
                        rotate(degrees = i * (360f / count), pivot = sun) {
                            val a = 0.038f * (0.8f + 0.2f * sin(time * 0.7f + i).toFloat())
                            drawPath(sunRay, brush = brushes.ray, alpha = a)
                        }
                    }
                }
            }
            // Variant 0: minimal — no rays, just the glow
            else -> {}
        }

        // layered sun bloom (all variants): wide glow -> warm mid -> hot core
        scale(pulse, pivot = sun) {
            drawCircle(brushes.bloomWide, radius = 600f, center = sun)
            drawCircle(brushes.bloomMid, radius = 280f, center = sun)
            drawCircle(brushes.bloomCore, radius = 110f, center = sun)
        }
        // dust motes catching the light
        for (m in motes) drawCircle(Color(0xFFFFE6B8).copy(alpha = m.alpha), radius = m.r, center = Offset(m.x, m.y))
    }
}

/** The sun's gradients for one canvas size (see ClearLayer). */
private class SunBrushes(w: Float, h: Float, sun: Offset) {
    val wash = Brush.verticalGradient(listOf(Color(0x0CFFD79A), Color(0x03FFC27A), Color.Transparent), startY = 0f, endY = h * 0.68f)
    val pool = Brush.radialGradient(listOf(Color(0x15FFCE86), Color(0x06FFB866), Color.Transparent), center = sun, radius = (w + h) * 0.6f)
    // opaque here; each ray's (animated) alpha is given to drawPath
    val ray = Brush.verticalGradient(listOf(Color(0xFFFFE8BE), Color.Transparent), startY = sun.y, endY = sun.y + (w + h) * 1.25f * 0.66f)
    // at pulse 1; the pulse scales them around the sun
    val bloomWide = Brush.radialGradient(listOf(Color(0x14FFD98F), Color(0x05FFC266), Color.Transparent), center = sun, radius = 600f)
    val bloomMid = Brush.radialGradient(listOf(Color(0x22FFE2A6), Color(0x07FFD07A), Color.Transparent), center = sun, radius = 280f)
    val bloomCore = Brush.radialGradient(listOf(Color(0x4CFFF2D4), Color(0x12FFE0A0), Color.Transparent), center = sun, radius = 110f)
}

@Composable
private fun MoonLayer(w: Float, h: Float) {
    val clock by rememberAmbientTime() // star twinkle phase, read in draw only
    val stars = remember(w, h) {
        List(48) {
            Mote(
                x = Random.nextFloat() * w,
                y = Random.nextFloat() * h * 0.82f,
                r = 0.7f + Random.nextFloat() * 1.6f,
                speed = 0f,
                alpha = 0.18f + Random.nextFloat() * 0.6f,
                phase = Random.nextFloat() * 6.28f,
            )
        }
    }
    val moon = Offset(w * 0.86f, h * 0.15f)
    Canvas(Modifier.fillMaxSize()) {
        val tw = 6.2832f * saw(clock, 5.2f)
        // cool night wash from the top
        drawRect(Brush.verticalGradient(listOf(Color(0x18121A2E), Color.Transparent), startY = 0f, endY = h * 0.6f), size = size)
        // twinkling stars
        for (s in stars) {
            val a = (s.alpha * (0.55f + 0.45f * sin(tw + s.phase).toFloat())).coerceIn(0f, 1f)
            drawCircle(Color(0xFFDDE6FF).copy(alpha = a * 0.7f), radius = s.r, center = Offset(s.x, s.y))
        }
        // soft cool halo
        drawCircle(Brush.radialGradient(listOf(Color(0x2EBFD0F0), Color(0x0CA9BEE6), Color.Transparent), center = moon, radius = 250f), radius = 250f, center = moon)
        val r = 60f
        // moon body (lit from upper-left)
        drawCircle(Brush.radialGradient(listOf(Color(0xFFEDF1FB), Color(0xFFC7D1E6)), center = Offset(moon.x - r * 0.32f, moon.y - r * 0.32f), radius = r * 1.5f), radius = r, center = moon)
        // soft terminator shading on the lower-right
        drawCircle(Brush.radialGradient(listOf(Color.Transparent, Color(0x4A141C30)), center = Offset(moon.x + r * 0.5f, moon.y + r * 0.45f), radius = r * 1.25f), radius = r, center = moon)
        // faint craters
        drawCircle(Color(0x22223049), r * 0.17f, Offset(moon.x - r * 0.22f, moon.y - r * 0.08f))
        drawCircle(Color(0x1E223049), r * 0.12f, Offset(moon.x + r * 0.24f, moon.y + r * 0.2f))
        drawCircle(Color(0x1A223049), r * 0.1f, Offset(moon.x + r * 0.02f, moon.y + r * 0.34f))
    }
}

private class Cloud(var x: Float, val y: Float, val rx: Float, val speed: Float, val alpha: Float) {
    // built once around the origin; the drift is a translate at draw time (no brush per frame)
    val brush = Brush.radialGradient(
        colors = listOf(Color(0xFF8CA0C0).copy(alpha = alpha), Color(0x00000000)),
        center = Offset.Zero, radius = rx,
    )
}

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
        while (true) AmbientClock.awaitFrame().let { t ->
            val dt = AmbientClock.dt(prev, t)
            prev = t
            for (c in clouds) { c.x += c.speed * dt; if (c.x - c.rx > w) c.x = -c.rx }
            tick = t
        }
    }
    Canvas(Modifier.fillMaxSize()) {
        tick
        for (c in clouds) translate(c.x, c.y) { drawCircle(c.brush, radius = c.rx, center = Offset.Zero) }
    }
}
