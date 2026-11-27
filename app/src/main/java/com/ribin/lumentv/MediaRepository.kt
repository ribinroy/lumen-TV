package com.ribin.lumentv

import android.content.Context
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp stack for the whole data layer. One dispatcher + one connection
 * pool keeps thread and socket count low on the ~2 GB stick, instead of each
 * client object spinning up its own. OkHttp recommends a single shared instance.
 */
internal object Http {
    /** Default client: 8s connect/read timeouts. */
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** Short-timeout probe for reachability checks; shares the pool + dispatcher. */
    val probe: OkHttpClient = client.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()
}

/** Normalise a base URL: strip surrounding whitespace and any trailing slash. */
internal fun String.trimUrl(): String = trim().trimEnd('/')

/**
 * Continue Watching source. Pulls from configured Plex/Jellyfin backends and
 * falls back to a small sample so the rail is never empty.
 */
object MediaRepository {
    const val SHOW_SAMPLE = true

    /**
     * Reads saved backend config and fetches Continue Watching from Jellyfin
     * and/or Plex concurrently. If nothing is configured — or every backend
     * returns nothing — the sample list is returned so the UI stays populated.
     */
    suspend fun loadContinueWatching(context: Context): List<MediaItem> {
        val config = SettingsStore.read(context)

        // Fetch everything concurrently. Watch Next needs no server config, so it
        // runs regardless — the rail can be populated by it alone (no Plex/Jellyfin).
        val (apiItems, watchNext) = coroutineScope {
            val jellyfin = async {
                if (config.jellyfinReady()) {
                    JellyfinClient.continueWatching(
                        config.jellyfinUrl, config.jellyfinUserId, config.jellyfinToken,
                    )
                } else emptyList()
            }
            val plex = async {
                if (config.plexReady()) {
                    PlexClient.onDeck(config.plexUrl, config.plexToken)
                } else emptyList()
            }
            val wn = async { WatchNextClient.load(context) }
            Pair(jellyfin.await() + plex.await(), wn.await())
        }

        // De-dupe Watch Next against the API results by normalized title (case-
        // insensitive): a title already shown via Plex/Jellyfin shouldn't also
        // appear from Watch Next.
        val apiTitles = apiItems.mapTo(HashSet()) { it.title.normalizeTitle() }
        val watchNextOnly = watchNext.filter { it.title.normalizeTitle() !in apiTitles }

        // API items first (richer metadata/art), then remaining Watch Next
        // (already sorted most-recently-engaged first).
        return apiItems + watchNextOnly
    }

    private fun String.normalizeTitle(): String = trim().lowercase()

    /** True if a Plex or Jellyfin server is configured (used to tell "offline" from "not set up"). */
    suspend fun isConfigured(context: Context): Boolean {
        val c = SettingsStore.read(context)
        return c.jellyfinReady() || c.plexReady()
    }

    fun continueWatching(): List<MediaItem> {
        if (!SHOW_SAMPLE) return emptyList()
        return listOf(
            MediaItem("1", "Toy Story", "Movie", "1995", null, null, 0.30f, Color(0xFF2F6FB0), "Jellyfin", null),
            MediaItem("2", "Malcolm in the Middle", "S4 · E7", null, null, null, 0.62f, Color(0xFF8A6D2F), "Plex", null),
            MediaItem("3", "Bourne Supremacy", "Movie", "2004", null, null, 0.18f, Color(0xFF3A5A7A), "Plex", null),
            MediaItem("4", "Jason Bourne", "Movie", "2016", null, null, 0.45f, Color(0xFF4A5566), "Jellyfin", null),
            MediaItem("5", "Severance", "S2 · E4", null, null, null, 0.73f, Color(0xFF128677), "Jellyfin", null),
            MediaItem("6", "Dune: Part Two", "Movie", "2024", null, null, 0.12f, Color(0xFFB4702E), "Plex", null),
            MediaItem("7", "The Bear", "S3 · E1", null, null, null, 0.51f, Color(0xFF8C2F2F), "Jellyfin", null),
            MediaItem("8", "Shōgun", "S1 · E7", null, null, null, 0.86f, Color(0xFF5B4B86), "Plex", null),
        )
    }
}
