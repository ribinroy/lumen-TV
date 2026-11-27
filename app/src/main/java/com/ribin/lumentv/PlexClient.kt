package com.ribin.lumentv

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

/** Minimal Plex client: the "On Deck" (Continue Watching) rail. */
object PlexClient {
    private const val TAG = "PlexClient"

    private val http = Http.client

    // machineIdentifier is stable per server, so cache it per (base, token):
    // onDeck() runs on every resume + every 5 min and must NOT re-GET /identity
    // each time. Only successful lookups are cached, so a failure retries later.
    @Volatile private var cachedMachineId: String? = null
    @Volatile private var cachedMachineKey: String? = null

    /** GET /library/onDeck → Continue Watching items. */
    suspend fun onDeck(
        baseUrl: String,
        token: String,
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val req = Request.Builder()
                .url("$base/library/onDeck")
                .header("Accept", "application/json")
                .header("X-Plex-Token", token)
                .build()
            val machineId = machineId(base, token)
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("onDeck failed: HTTP ${resp.code}")
                val container = JSONObject(text).optJSONObject("MediaContainer")
                val metadata = container?.optJSONArray("Metadata") ?: return@use emptyList()
                (0 until metadata.length()).mapNotNull { i ->
                    runCatching { parseItem(base, token, machineId, metadata.getJSONObject(i)) }.getOrNull()
                }
            }
        }.getOrElse {
            Log.w(TAG, "onDeck failed", it)
            emptyList()
        }
    }

    /**
     * Server machineIdentifier (for building app.plex.tv deep links), cached per
     * (base, token) so it is fetched once rather than on every onDeck() refresh.
     */
    private fun machineId(base: String, token: String): String? {
        val key = "$base\u0000$token"
        if (cachedMachineKey == key) return cachedMachineId
        val fetched = fetchMachineId(base, token)
        if (fetched != null) {
            cachedMachineId = fetched
            cachedMachineKey = key
        }
        return fetched
    }

    private fun fetchMachineId(base: String, token: String): String? = runCatching {
        val req = Request.Builder().url("$base/identity")
            .header("Accept", "application/json").header("X-Plex-Token", token).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            JSONObject(resp.body?.string().orEmpty()).optJSONObject("MediaContainer")
                ?.optString("machineIdentifier")?.ifBlank { null }
        }
    }.getOrNull()

    private fun parseItem(base: String, token: String, machineId: String?, obj: JSONObject): MediaItem {
        val id = obj.optString("ratingKey").ifBlank { obj.optString("key") }

        // For an episode the CARD shows the series name; the hero shows the episode
        // detail. So: title = series (grandparentTitle), subtitle = "{episode} · S{s}E{e}".
        // Movies keep title = movie title, subtitle = type ("movie").
        val isEpisode = obj.optString("type") == "episode"
        val title: String
        val subtitle: String
        if (isEpisode) {
            val episodeTitle = obj.optString("title")
            val season = obj.optInt("parentIndex", -1)
            val episode = obj.optInt("index", -1)
            val marker = if (season >= 0 && episode >= 0) "S${season}E${episode}"
                else if (episode >= 0) "E$episode" else null
            title = obj.optString("grandparentTitle").ifBlank { episodeTitle }
            subtitle = when {
                marker != null && episodeTitle.isNotBlank() -> "$episodeTitle · $marker"
                marker != null -> marker
                episodeTitle.isNotBlank() -> episodeTitle
                else -> "Episode"
            }
        } else {
            title = obj.optString("title")
            subtitle = obj.optString("grandparentTitle").ifBlank { obj.optString("type") }
        }
        val year = obj.optInt("year", -1).let { if (it > 0) it.toString() else null }

        val viewOffset = obj.optLong("viewOffset", 0L)
        val duration = obj.optLong("duration", 0L)
        val progress = (if (duration > 0L) viewOffset.toDouble() / duration.toDouble() else 0.0)
            .toFloat().coerceIn(0f, 1f)

        val thumb = obj.optString("thumb")
        val posterUrl = if (thumb.isNotBlank()) "$base$thumb?X-Plex-Token=$token" else null

        val key = obj.optString("key")
        val deepLink = if (machineId != null && key.isNotBlank()) {
            "https://app.plex.tv/desktop/#!/server/$machineId/details?key=" + android.net.Uri.encode(key)
        } else null

        return MediaItem(
            id = id,
            title = title,
            subtitle = subtitle,
            year = year,
            posterUrl = posterUrl,
            backdropUrl = null,
            progress = progress,
            color = Color(0xFF3A5A7A),
            source = "Plex",
            launchPackage = "com.plexapp.android",
            deepLink = deepLink,
        )
    }
}
