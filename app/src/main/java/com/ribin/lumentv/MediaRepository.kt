package com.ribin.lumentv

import androidx.compose.ui.graphics.Color

/**
 * Continue Watching source. Real Plex/Jellyfin clients get wired in here next;
 * until a server is configured we show a small sample so the rail is visible.
 */
object MediaRepository {
    const val SHOW_SAMPLE = true

    fun continueWatching(): List<MediaItem> {
        if (!SHOW_SAMPLE) return emptyList()
        return listOf(
            MediaItem("1", "Toy Story", "Movie", "1995", null, null, 0.30f, Color(0xFF2F6FB0), "Jellyfin", null),
            MediaItem("2", "Malcolm in the Middle", "S4 · E7", null, null, null, 0.62f, Color(0xFF8A6D2F), "Plex", null),
            MediaItem("3", "Bourne Supremacy", "Movie", "2004", null, null, 0.18f, Color(0xFF3A5A7A), "Plex", null),
            MediaItem("4", "Jason Bourne", "Movie", "2016", null, null, 0.45f, Color(0xFF4A5566), "Jellyfin", null),
        )
    }
}
