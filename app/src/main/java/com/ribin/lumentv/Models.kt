package com.ribin.lumentv

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.palette.graphics.Palette

enum class Weather { CLEAR, CLOUDS, RAIN, SNOW }

data class WeatherState(
    val weather: Weather = Weather.CLEAR,
    val tempC: Int? = null,
    val isDay: Boolean = true,
    val unit: String = "C",
)

data class AppInfo(
    val label: String,
    val packageName: String,
    val launch: Intent,
    val icon: ImageBitmap,
    val color: Color,
)

data class MediaItem(
    val id: String,
    val title: String,
    val subtitle: String,       // e.g. "Movie · 4K" or "S2 · E4"
    val year: String?,
    val posterUrl: String?,     // vertical poster
    val backdropUrl: String?,   // wide art for hero
    val progress: Float,        // 0..1
    val color: Color,           // dominant color (from server or fallback)
    val source: String,         // "Plex" | "Jellyfin"
    val launchPackage: String?, // package to open when selected
    val deepLink: String? = null, // optional deep link to resume the exact title
    val launchIntentUri: String? = null, // raw intent: URI_INTENT_SCHEME string (Watch Next)
    val aspectRatio: Float = 2f / 3f, // poster width/height; 2:3 portrait default, ~1.78 for 16:9 art
)

/** Pick a pleasant dominant color from a bitmap for the ambient glow. */
fun dominantColor(bitmap: Bitmap, fallback: Color = Color(0xFF3A5A7A)): Color {
    return runCatching {
        val p = Palette.from(bitmap).clearFilters().generate()
        val argb = p.getVibrantColor(
            p.getLightVibrantColor(
                p.getMutedColor(
                    p.getDominantColor(fallback.toArgb())
                )
            )
        )
        Color(argb)
    }.getOrDefault(fallback)
}

private fun Color.toArgb(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)
