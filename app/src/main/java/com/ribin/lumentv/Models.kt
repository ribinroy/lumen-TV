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
    /** "Feels like" (apparent temperature), same unit. */
    val feelsLike: Int? = null,
    /** Short condition text, e.g. "Light rain". */
    val condition: String = "",
    /** Hourly forecast: the current hour + the next 24. */
    val hours: List<HourForecast> = emptyList(),
    /** When this was fetched (epoch ms, device clock); 0 = never. */
    val fetchedAt: Long = 0L,
    /** UTC offset of the forecast location (s): [hours] are local times there. */
    val utcOffsetSec: Int = 0,
    /** Shown from the cache while a refresh is pending: the strip marks it. Never persisted. */
    val stale: Boolean = false,
)

/**
 * This (cached) state as it should be shown at [nowMs], marked stale: hours already past are
 * dropped so index 0 is the current hour, and the "now" block follows that hour's forecast
 * (hours old, the fetched "current" would contradict the "Now" cell beside it). With no
 * hour left, the last known current block stays.
 */
fun WeatherState.asStale(nowMs: Long): WeatherState {
    val thisHour = runCatching {
        java.time.LocalDateTime.ofEpochSecond(Math.floorDiv(nowMs, 1000L), 0, java.time.ZoneOffset.ofTotalSeconds(utcOffsetSec))
            .truncatedTo(java.time.temporal.ChronoUnit.HOURS)
    }.getOrNull() ?: return copy(stale = true)
    val rest = hours.dropWhile { it.time.isBefore(thisHour) }
    if (rest.size == hours.size) return copy(stale = true) // nothing passed (or the clock is behind)
    val h = rest.firstOrNull() ?: return copy(hours = emptyList(), stale = true)
    return copy(
        weather = h.weather, tempC = h.temp, isDay = h.isDay, feelsLike = h.feelsLike,
        condition = h.condition, hours = rest, stale = true,
    )
}

data class HourForecast(
    /** Local time, e.g. 2026-11-28T21:00 (the forecast location's timezone). */
    val time: java.time.LocalDateTime,
    val temp: Int,
    val feelsLike: Int?,
    val weather: Weather,
    val isDay: Boolean,
    val condition: String,
    val rainPct: Int?,
    val wind: Int?,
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
    val isEpisode: Boolean = false, // TV episode: details row shows "{episode} · S1E5" without the year
    /** Extra HTTP headers for the poster request (e.g. X-Plex-Token — never in the URL). */
    val posterHeaders: Map<String, String> = emptyMap(),
    val origin: Origin = Origin.OTHER, // which backend produced it (decides the long-press actions)
    /** Plex machineIdentifier / Jellyfin ServerId — lets LumenPlay open the same title. */
    val serverId: String? = null,
    /** Saved resume position on the server (ms), if any. */
    val positionMs: Long? = null,
    /**
     * External ids ("imdb:tt0111161", "tmdb:278", "tvdb:81189") — the same title on Plex and
     * Jellyfin shares them, so Continue Watching shows it once (see [mergeAcrossServers]).
     */
    val providerIds: Set<String> = emptySet(),
    /** When it was last played on its server (epoch ms; 0 = unknown). */
    val lastPlayedMs: Long = 0L,
    /** The same title on the other server(s): kept behind this card (marks, actions, fallback). */
    val alternatives: List<MediaItem> = emptyList(),
    /** Recently added and not started yet: shown first on Home with a "New" badge. */
    val isNew: Boolean = false,
    /** When it was added to its server (epoch ms; 0 = unknown). */
    val addedAtMs: Long = 0L,
    /** Watched (per LumenPlay's Home link; unknown = false). */
    val watched: Boolean = false,
    /**
     * Key for hiding this row locally ("Remove from Continue Watching"). Includes the
     * progress, so resuming the title later (progress changes) brings it back.
     */
    val hideKey: String = hideKeyFor(origin, id, progress),
)

/**
 * [MediaItem.hideKey] for these values. `copy(progress = …)` keeps the old key, so code that
 * changes the progress of a built card must pass `hideKey = hideKeyFor(…)` as well.
 */
fun hideKeyFor(origin: Origin, id: String, progress: Float): String = "${origin.name}:$id@${(progress * 1000).toInt()}"

/** This card plus the copies merged behind it. */
val MediaItem.allCopies: List<MediaItem> get() = listOf(this) + alternatives

/** Where a Continue Watching item came from. */
/** Where a card comes from. EMBY speaks Jellyfin's API (imported from LumenPlay only). */
enum class Origin { PLEX, JELLYFIN, EMBY, WATCH_NEXT, OTHER }

private val EPISODE_MARKER = Regex("""\bS\d+\s*E\d+\b""", RegexOption.IGNORE_CASE)

/** Series item? Explicit flag from the clients, or an SxEy marker in the subtitle. */
val MediaItem.looksLikeEpisode: Boolean
    get() = isEpisode || EPISODE_MARKER.containsMatchIn(subtitle)

/** Details-row line: movies "2024 · movie"; episodes just "{episode} · S1E5". */
val MediaItem.detailsLine: String
    get() = if (looksLikeEpisode) subtitle else listOfNotNull(year, subtitle).joinToString(" · ")

/** Pick a pleasant dominant color from a bitmap for the ambient glow. */
fun dominantColor(bitmap: Bitmap, fallback: Color = Color(0xFF3A5A7A)): Color {
    return runCatching {
        val p = Palette.from(bitmap)
            // sample a tiny version: plenty for an ambient tint, and ~5x cheaper than
            // the default 112x112 area on the stick's slow cores.
            .resizeBitmapArea(48 * 48)
            .maximumColorCount(12)
            .clearFilters()
            .generate()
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
