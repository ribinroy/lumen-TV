package com.ribin.lumentv

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    // each time. One fetch is shared by concurrent callers (onDeck + recentlyAdded on a cold
    // load), and a failure is remembered for [ID_RETRY_MS] so an unreachable /identity isn't
    // asked on every load. All guarded by [idLock].
    private const val ID_RETRY_MS = 2 * 60_000L
    private val idLock = Any()
    private var idKey: String? = null
    private var idValue: String? = null
    private var idFailedAt = 0L
    private var idInFlight: Deferred<String?>? = null
    // detached: the shared fetch must outlive the first caller (bounded by the client's callTimeout)
    private val idScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
            // alongside the onDeck request, not before it: only deep links need it (null is fine)
            val machineIdCall = machineIdAsync(base, token)
            val metadata = http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("onDeck failed: HTTP ${resp.code}")
                JSONObject(text).optJSONObject("MediaContainer")?.optJSONArray("Metadata")
            } ?: return@runCatching emptyList()
            val machineId = machineIdCall.await()
            (0 until metadata.length()).mapNotNull { i ->
                runCatching { parseItem(base, token, machineId, metadata.getJSONObject(i)) }.getOrNull()
            }
        }.onFailure { Log.w(TAG, "onDeck failed", it) }
    }

    /**
     * GET /library/recentlyAdded → titles added in the last [days] days that nobody has
     * started. Episodes and seasons collapse to one card per show. A failure is reported (not
     * an empty list), so Home knows its load was incomplete.
     */
    suspend fun recentlyAdded(baseUrl: String, token: String, days: Int = 14): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val req = Request.Builder()
                .url("$base/library/recentlyAdded?includeGuids=1")
                .header("Accept", "application/json")
                // paging as headers (as LumenPlay does): X-Plex-* query params made Plex answer 401
                .header("X-Plex-Container-Start", "0")
                .header("X-Plex-Container-Size", "40")
                .header("X-Plex-Token", token)
                .build()
            val machineIdCall = machineIdAsync(base, token)
            val since = System.currentTimeMillis() - days * 86_400_000L
            val metadata = http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("recentlyAdded failed: HTTP ${resp.code}")
                JSONObject(text).optJSONObject("MediaContainer")?.optJSONArray("Metadata")
            } ?: return@runCatching emptyList()
            val machineId = machineIdCall.await()
            (0 until metadata.length()).mapNotNull { i ->
                val obj = metadata.getJSONObject(i)
                val type = obj.optString("type")
                if (type != "movie" && type != "episode" && type != "season") return@mapNotNull null
                val added = obj.optLong("addedAt", 0L) * 1000L
                val started = obj.optInt("viewCount", 0) > 0 || obj.optLong("viewOffset", 0L) > 0L ||
                    (type == "season" && obj.optInt("viewedLeafCount", 0) > 0)
                if (added < since || started) return@mapNotNull null
                runCatching { parseItem(base, token, machineId, obj).copy(isNew = true, addedAtMs = added) }.getOrNull()
            }
        }.onFailure { Log.w(TAG, "recentlyAdded failed", it) }
    }

    /**
     * Server machineIdentifier (for building plex:// deep links), cached per (base, token)
     * so it is fetched once rather than on every onDeck() refresh; see [idLock].
     */
    private fun machineIdAsync(base: String, token: String): Deferred<String?> = synchronized(idLock) {
        val key = "$base\u0000$token"
        if (idKey == key) {
            idValue?.let { return CompletableDeferred(it) }
            if (System.currentTimeMillis() - idFailedAt < ID_RETRY_MS) return CompletableDeferred(null)
            idInFlight?.takeIf { it.isActive }?.let { return it }
        } else {
            idKey = key; idValue = null; idFailedAt = 0L
        }
        idScope.async {
            val fetched = fetchMachineId(base, token)
            synchronized(idLock) {
                if (idKey == key) {
                    if (fetched != null) idValue = fetched else idFailedAt = System.currentTimeMillis()
                }
            }
            fetched
        }.also { idInFlight = it }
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
        val isSeason = obj.optString("type") == "season"
        val title: String
        val subtitle: String
        if (isSeason) {
            // recently added seasons: the card shows the show, the detail "Season 2"
            title = obj.optString("parentTitle").ifBlank { obj.optString("title") }
            subtitle = obj.optString("title").ifBlank { "Season" }
        } else if (isEpisode) {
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
        val art = (if (isEpisode) obj.optString("grandparentArt") else if (isSeason) obj.optString("parentArt") else "")
            .ifBlank { obj.optString("art") }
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
            isEpisode = isEpisode || isSeason,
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
