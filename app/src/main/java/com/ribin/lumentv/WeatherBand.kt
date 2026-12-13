package com.ribin.lumentv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.format.TextStyle
import java.util.Locale

private val HOUR_W = 34.dp
private val HOUR_GAP = 10.dp

/**
 * Top weather strip: current conditions on the left, then the hourly forecast running to
 * the right and fading out. It is one focusable element: D-pad Up from the grid lands here,
 * Left/Right walk through the hours (as far as the forecast goes), Down/Back return to the grid.
 * While focused, the selected hour is highlighted and its details show on a line below.
 */
@Composable
internal fun WeatherBand(
    weather: WeatherState,
    is24h: Boolean,
    onFocused: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
    /** Left from the first hour ("Now"): on to the app dock. */
    onLeft: () -> Unit = {},
) {
    val hours = weather.hours
    // the configuration's locale (observable): day names follow a language change
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    var focused by remember { mutableStateOf(false) }
    var sel by remember { mutableIntStateOf(0) }
    val list = rememberLazyListState()
    // keep the selected hour comfortably in view; back to "Now" when focus leaves
    LaunchedEffect(sel, focused) {
        if (!focused) { sel = 0; list.animateScrollToItem(0); return@LaunchedEffect }
        val row = rowIndex(hours, sel)
        val target = (row - 2).coerceAtLeast(0)
        if (row < list.firstVisibleItemIndex + 1 || row > list.firstVisibleItemIndex + 5) list.animateScrollToItem(target)
    }
    val fa by animateFloatAsState(if (focused) 1f else 0f, tween(160), label = "wxFocus")
    // left-edge fade only once the row has scrolled (hours hidden to the left); at the start
    // it would eat into "Now" and its highlight
    val scrolled by remember { androidx.compose.runtime.derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0 } }
    val lf by animateFloatAsState(if (focused && scrolled) 1f else 0f, tween(160), label = "wxLeftFade")
    val sa by animateFloatAsState(if (weather.stale) 1f else 0f, tween(300), label = "wxStale")

    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // ---- now ----
            WeatherIcon(weather.weather, weather.isDay, Modifier.size(22.dp))
            Spacer(Modifier.width(11.dp))
            Txt(weather.tempC?.let { "$it°" } ?: "–", Color.White, 28.sp, FontWeight.Light, maxLines = 1)
            Spacer(Modifier.width(14.dp))
            Column {
                // stale mark: painted just past the text, outside its bounds (into the gap before
                // the hours), so the strip's layout is the same with and without it
                Txt(
                    weather.condition.ifBlank { " " }, Color(0xFFE2E6EE), 10.5.sp, FontWeight.SemiBold,
                    Modifier.drawBehind {
                        val r = 3.6.dp.toPx()
                        if (sa > 0.01f) staleMark(Offset(size.width + 6.dp.toPx() + r, size.height / 2f), r, sa)
                    },
                    maxLines = 1,
                )
                Spacer(Modifier.height(3.dp))
                weather.feelsLike?.let { Txt("Feels like $it°", Color(0xFF7D8696), 8.5.sp, FontWeight.Medium, maxLines = 1) }
            }
            Spacer(Modifier.width(60.dp))
            // ---- hourly: one focusable strip, fading out to the right (and the left once moved) ----
            if (hours.isNotEmpty()) Box(
                Modifier
                    .weight(1f)
                    .onFocusChanged { if (it.isFocused != focused) { focused = it.isFocused; if (it.isFocused) onFocused() } }
                    .onKeyEvent { e ->
                        val ev = e.nativeKeyEvent
                        if (ev.action != android.view.KeyEvent.ACTION_DOWN) return@onKeyEvent false
                        when (ev.keyCode) {
                            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { if (sel < hours.lastIndex) sel++; true }
                            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { if (sel > 0) sel-- else onLeft(); true }
                            android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_BACK -> { onLeave(); true }
                            android.view.KeyEvent.KEYCODE_DPAD_UP -> true
                            else -> false
                        }
                    }
                    .focusable()
                    // small offscreen layer just for this strip's edge fades
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        val leftFade = 0.08f * lf
                        drawRect(
                            Brush.horizontalGradient(
                                0f to (if (lf > 0f) Color.Black.copy(alpha = 1f - lf) else Color.Black),
                                leftFade.coerceAtLeast(0.0001f) to Color.Black,
                                0.45f to Color.Black, 1f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
            ) {
                LazyRow(
                    state = list,
                    userScrollEnabled = false,
                    horizontalArrangement = Arrangement.spacedBy(HOUR_GAP),
                    // room after the last hour, so the final hours can scroll out of the right fade
                    contentPadding = PaddingValues(top = 6.dp, bottom = 6.dp, end = 220.dp),
                ) {
                    val rows = withDayMarks(hours, locale)
                    itemsIndexed(rows, key = { _, r -> r.key }) { _, r ->
                        when (r) {
                            is BandRow.Day -> DayMark(r.label)
                            is BandRow.Hour -> HourCell(
                                r.h, label = if (r.index == 0) "Now" else hourLabel(r.h, is24h),
                                now = r.index == 0, selected = focused && r.index == sel,
                            )
                        }
                    }
                }
            }
        }
        // details for the selected hour (only while interacting)
        Box(Modifier.height(16.dp).padding(top = 6.dp)) {
            if (fa > 0.01f && hours.isNotEmpty()) {
                val h = hours[sel.coerceIn(0, hours.lastIndex)]
                val unit = weather.unit
                val wind = if (unit == "F") "mph" else "km/h"
                val text = buildString {
                    append(h.time.dayOfWeek.getDisplayName(TextStyle.SHORT, locale))
                    append(" "); append(hourLabel(h, is24h, minutes = true))
                    append(" · ${h.temp}° · ${h.condition}")
                    h.feelsLike?.let { append(" · feels like $it°") }
                    h.rainPct?.let { append(" · rain $it%") }
                    h.wind?.let { append(" · wind $it $wind") }
                }
                Txt(text, Color(0xFF8A93A3), 8.5.sp, FontWeight.Medium, Modifier.graphicsLayer { alpha = fa }, maxLines = 1)
            }
        }
    }
}

private sealed class BandRow(val key: String) {
    class Hour(val h: HourForecast, val index: Int) : BandRow("h$index")
    class Day(val label: String, idx: Int) : BandRow("d$idx")
}

/** Hours with a small day marker inserted before each midnight. */
private fun withDayMarks(hours: List<HourForecast>, locale: Locale): List<BandRow> = buildList {
    hours.forEachIndexed { i, h ->
        if (i > 0 && h.time.hour == 0) {
            add(BandRow.Day(h.time.dayOfWeek.getDisplayName(TextStyle.SHORT, locale).uppercase(locale), i))
        }
        add(BandRow.Hour(h, i))
    }
}

/** Position of hour [i] in the row list (day markers shift it). */
private fun rowIndex(hours: List<HourForecast>, i: Int): Int =
    i + (1..i.coerceAtMost(hours.lastIndex)).count { hours[it].time.hour == 0 }

private fun hourLabel(h: HourForecast, is24h: Boolean, minutes: Boolean = false): String {
    val hr = h.time.hour
    return when {
        is24h && minutes -> "%02d:00".format(hr)
        is24h -> "%02d".format(hr)
        else -> { val x = if (hr % 12 == 0) 12 else hr % 12; "$x${if (hr < 12) "am" else "pm"}" }
    }
}

@Composable
private fun HourCell(h: HourForecast, label: String, now: Boolean, selected: Boolean) {
    val s by animateFloatAsState(if (selected) 1f else 0f, tween(140), label = "hourSel")
    val shape = RoundedCornerShape(8.dp)
    Column(
        Modifier
            .width(HOUR_W)
            .background(Color.White.copy(alpha = 0.08f * s), shape)
            .border(0.5.dp, Color.White.copy(alpha = 0.22f * s), shape)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val bright = now || selected
        Txt(label, if (bright) Color.White else Color(0xFF6F7887), 7.5.sp, FontWeight.SemiBold, maxLines = 1)
        Spacer(Modifier.height(5.dp))
        WeatherIcon(h.weather, h.isDay, Modifier.size(13.dp))
        Spacer(Modifier.height(5.dp))
        Txt("${h.temp}°", if (bright) Color.White else Color(0xFFB8C0CC), 9.sp, FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun DayMark(label: String) {
    Box(Modifier.height(52.dp).width(12.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(0.5.dp).height(34.dp).background(Color.White.copy(0.10f)).align(Alignment.CenterStart))
        Txt(label, Color(0xFF5C6575), 6.5.sp, FontWeight.Bold, Modifier.graphicsLayer { rotationZ = -90f }, maxLines = 1)
    }
}

/** Thin line weather glyphs (cloud, rain, snow, sun, moon), drawn — no image assets. */
@Composable
internal fun WeatherIcon(w: Weather, isDay: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 48f
        val stroke = Stroke(width = 2.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        when (w) {
            Weather.CLEAR -> if (isDay) sun(u, stroke) else moon(u, stroke)
            Weather.CLOUDS -> cloud(u, stroke)
            Weather.RAIN -> { cloud(u, stroke); for (x in listOf(17f, 25f, 33f)) drawLine(Color(0xFF8FB9FF), Offset(x * u, 39f * u), Offset((x - 2f) * u, 44f * u), 2.6f * u, StrokeCap.Round) }
            Weather.SNOW -> { cloud(u, stroke); for (x in listOf(17f, 25f, 33f)) drawCircle(Color(0xFFEAF1FF), 1.8f * u, Offset(x * u, 42f * u)) }
        }
    }
}

/** Small dim clock: "this is from earlier" (cached weather, a refresh is pending). */
private fun DrawScope.staleMark(c: Offset, r: Float, alpha: Float) {
    val col = Color(0xFF7D8696).copy(alpha = alpha)
    val w = r * 0.28f
    drawCircle(col, r, c, style = Stroke(width = w))
    drawLine(col, c, Offset(c.x, c.y - r * 0.56f), w, StrokeCap.Round)
    drawLine(col, c, Offset(c.x + r * 0.44f, c.y + r * 0.12f), w, StrokeCap.Round)
}

private fun DrawScope.cloud(u: Float, stroke: Stroke) {
    val p = androidx.compose.ui.graphics.Path().apply {
        moveTo(14f * u, 34f * u); lineTo(36f * u, 34f * u)
        cubicTo(48f * u, 34f * u, 48f * u, 16f * u, 36f * u, 16f * u)
        cubicTo(33f * u, 6f * u, 14f * u, 6f * u, 11f * u, 19f * u)
        cubicTo(2f * u, 20f * u, 3f * u, 34f * u, 14f * u, 34f * u); close()
    }
    drawPath(p, Color(0xFFDDE3EE), style = stroke)
}

private fun DrawScope.sun(u: Float, stroke: Stroke) {
    val c = Offset(24f * u, 24f * u)
    val col = Color(0xFFFFD27A)
    drawCircle(col, 8f * u, c, style = stroke)
    for (k in 0 until 8) {
        val a = Math.toRadians(k * 45.0)
        val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
        drawLine(col, Offset(c.x + dx * 13f * u, c.y + dy * 13f * u), Offset(c.x + dx * 18f * u, c.y + dy * 18f * u), 2.6f * u, StrokeCap.Round)
    }
}

private fun DrawScope.moon(u: Float, stroke: Stroke) {
    val col = Color(0xFFC9D3E6)
    val p = androidx.compose.ui.graphics.Path().apply {
        moveTo(30f * u, 8f * u)
        cubicTo(12f * u, 8f * u, 6f * u, 34f * u, 22f * u, 40f * u)
        cubicTo(30f * u, 43f * u, 37f * u, 38f * u, 40f * u, 30f * u)
        cubicTo(28f * u, 34f * u, 20f * u, 18f * u, 30f * u, 8f * u); close()
    }
    drawPath(p, col, style = stroke)
}

