package com.ribin.lumentv

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    /** GET /library/onDeck → Continue Watching items (empty on any failure). */
    suspend fun onDeck(baseUrl: String, token: String): List<MediaItem> =
        onDeckResult(baseUrl, token).getOrElse { emptyList() }

    /** Like [onDeck] but reports failures (used by Setup to validate a server/token). */
    suspend fun onDeckResult(
        baseUrl: String,
        token: String,
    ): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val req = Request.Builder()
                .url("$base/library/onDeck?includeGuids=1")
                .header("Accept", "application/json")
                .header("X-Plex-Token", token)
                .build()
            val machineId = machineId(base, token)
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("onDeck failed: HTTP ${resp.code}")
                val container = JSONObject(text).optJSONObject("MediaContainer")
                val metadata = container?.optJSONArray("Metadata") ?: return@use emptyList()
                (0 until metadata.length()).mapNotNull { i ->
                    runCatching { parseItem(base, token, machineId, metadata.getJSONObject(i)) }.getOrNull()
                }
            }
        }.onFailure { Log.w(TAG, "onDeck failed", it) }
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
            JSONObject(resp.limitedBody()).optJSONObject("MediaContainer")
                ?.optString("machineIdentifier")?.ifBlank { null }
        }
    }.getOrNull()

    private fun posterUrl(base: String, thumb: String, w: Int = 320, h: Int = 480): String? {
        if (thumb.isBlank()) return null
        val server = base.toHttpUrlOrNull() ?: return null
        val original = server.resolve(thumb) ?: return null
        if (original.host != server.host || original.port != server.port) return null
        return server.newBuilder()
            .addPathSegments("photo/:/transcode")
            .addQueryParameter("width", w.toString())
            .addQueryParameter("height", h.toString())
            .addQueryParameter("minSize", "1")
            .addQueryParameter("upscale", "0")
            .addQueryParameter("url", original.encodedPath + (original.encodedQuery?.let { "?$it" } ?: ""))
            .build().toString()
    }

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

        // Poster via Plex's photo transcoder (a ~poster-sized JPEG instead of the full-res
        // original — less to download/decode on the stick). Resolved against the server
        // and required to stay on the same host; the token goes in a header, not the URL.
        val thumb = obj.optString("thumb")
        val posterUrl = posterUrl(base, thumb)
        // wide art for the focused (expanded) card: the show's fanart for an episode
        val art = (if (isEpisode) obj.optString("grandparentArt") else "").ifBlank { obj.optString("art") }
        val backdropUrl = posterUrl(base, art, 960, 540)

        // Deep link the Plex Android TV app actually handles (verified on the stick against
        // Plex 10.30): plex://server://<machineId>/com.plexapp.plugins.library/library/metadata/<id>
        // opens the exact item in the player; ?viewOffset=<ms> resumes at the saved position.
        // (The app.plex.tv/desktop web link isn't handled by the app — it just opened Plex home.)
        val key = obj.optString("key")
        val deepLink = if (machineId != null && key.startsWith("/library/metadata/")) {
            val resume = if (viewOffset > 0L) "?viewOffset=$viewOffset" else ""
            "plex://server://${android.net.Uri.encode(machineId)}/com.plexapp.plugins.library$key$resume"
        } else null

        return MediaItem(
            id = id,
            title = title,
            subtitle = subtitle,
            year = year,
            posterUrl = posterUrl,
            backdropUrl = backdropUrl,
            progress = progress,
            color = Color(0xFF3A5A7A),
            source = "Plex",
            launchPackage = "com.plexapp.android",
            deepLink = deepLink,
            isEpisode = isEpisode,
            posterHeaders = if (posterUrl != null || backdropUrl != null) mapOf("X-Plex-Token" to token) else emptyMap(),
            origin = Origin.PLEX,
            serverId = machineId,
            positionMs = viewOffset.takeIf { it > 0L },
            providerIds = guids(obj),
            lastPlayedMs = obj.optLong("lastViewedAt", 0L) * 1000L,
        )
    }

    /** includeGuids=1: `"Guid": [{"id": "imdb://tt…"}, {"id": "tmdb://…"}]` → "imdb:tt…". */
    private fun guids(obj: JSONObject): Set<String> {
        val arr = obj.optJSONArray("Guid") ?: return emptySet()
        return (0 until arr.length()).mapNotNullTo(HashSet()) { i ->
            val raw = arr.optJSONObject(i)?.optString("id").orEmpty()
            val scheme = raw.substringBefore("://", "").lowercase()
            val value = raw.substringAfter("://", "").trim()
            if (scheme in PROVIDERS && value.isNotEmpty()) "$scheme:${value.lowercase()}" else null
        }
    }
}
