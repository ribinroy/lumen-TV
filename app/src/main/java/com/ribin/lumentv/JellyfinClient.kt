package com.ribin.lumentv

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Jellyfin identity header. Jellyfin binds each access token to a DeviceId, so a token
 * imported from LumenPlay must be sent with LumenPlay's DeviceId (see LumenPlayLink).
 */
internal fun jellyfinAuthHeader(deviceId: String): String {
    val id = deviceId.replace("\"", "").replace(",", " ").replace("\n", " ").trim()
        .ifEmpty { DEFAULT_JELLYFIN_DEVICE_ID }
    return "MediaBrowser Client=\"LumenTV\", Device=\"AndroidTV\", DeviceId=\"$id\", Version=\"0.1\""
}

/** Shared identity header for LumenTV's own sign-ins (Setup / Quick Connect). */
internal val JELLYFIN_AUTH_HEADER = jellyfinAuthHeader(DEFAULT_JELLYFIN_DEVICE_ID)
internal val JELLYFIN_JSON = "application/json; charset=utf-8".toMediaType()

/** Emby's Android TV app (owner-app fallback for an Emby card). */
internal const val EMBY_TV_PACKAGE = "tv.emby.embyatv"

/** Minimal Jellyfin client: authenticate + Continue Watching ("Resume"). Also used for Emby (same API). */
object JellyfinClient {
    private const val TAG = "JellyfinClient"

    private val http = Http.client

    /** POST /Users/AuthenticateByName → (accessToken, userId). */
    suspend fun authenticate(
        baseUrl: String,
        user: String,
        pass: String,
    ): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val body = JSONObject()
                .put("Username", user)
                .put("Pw", pass)
                .toString()
                .toRequestBody(JELLYFIN_JSON)
            val req = Request.Builder()
                .url("$base/Users/AuthenticateByName")
                .header("Content-Type", "application/json")
                .header("X-Emby-Authorization", JELLYFIN_AUTH_HEADER)
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("Auth failed: HTTP ${resp.code}")
                val json = JSONObject(text)
                val token = json.getString("AccessToken")
                val userId = json.getJSONObject("User").getString("Id")
                token to userId
            }
        }.onFailure { Log.w(TAG, "authenticate failed", it) }
    }

    /** GET /Users/{userId}/Items/Resume → Continue Watching items. */
    suspend fun continueWatching(
        baseUrl: String,
        userId: String,
        token: String,
        /** [Origin.EMBY] for an Emby server (same API): cards say "Emby", fall back to its app. */
        origin: Origin = Origin.JELLYFIN,
    ): List<MediaItem> = continueWatchingResult(baseUrl, userId, token, origin).getOrElse { emptyList() }

    /** Like [continueWatching] but reports failures (Home keeps its last good rail on one). */
    suspend fun continueWatchingResult(
        baseUrl: String,
        userId: String,
        token: String,
        origin: Origin = Origin.JELLYFIN,
    ): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val url = "$base/Users/$userId/Items/Resume" +
                "?Limit=16&MediaTypes=Video" +
                "&Fields=ProductionYear,SeriesName,ParentIndexNumber,IndexNumber,ProviderIds,ParentBackdropImageTags"
            val req = Request.Builder()
                .url(url)
                .header("X-Emby-Token", token)
                .header("Accept", "application/json")
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("Resume failed: HTTP ${resp.code}")
                val items = JSONObject(text).optJSONArray("Items") ?: return@use emptyList()
                (0 until items.length()).mapNotNull { i ->
                    runCatching { parseItem(base, token, items.getJSONObject(i), origin) }.getOrNull()
                }
            }
        }.onFailure { Log.w(TAG, "continueWatching failed", it) }
    }

    /**
     * GET /Users/{userId}/Items/Latest → movies / episodes added in the last [days] days that
     * haven't been played or started. A failure is reported, not turned into an empty list.
     */
    suspend fun recentlyAdded(baseUrl: String, userId: String, token: String, days: Int = 14, origin: Origin = Origin.JELLYFIN): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val url = "$base/Users/$userId/Items/Latest" +
                "?Limit=40&IncludeItemTypes=Movie,Episode&GroupItems=false&EnableUserData=true" +
                "&Fields=ProductionYear,SeriesName,ParentIndexNumber,IndexNumber,ProviderIds,DateCreated,ParentBackdropImageTags"
            val req = Request.Builder().url(url)
                .header("X-Emby-Token", token)
                .header("Accept", "application/json")
                .build()
            val since = System.currentTimeMillis() - days * 86_400_000L
            http.newCall(req).execute().use { resp ->
                val text = resp.limitedBody()
                if (!resp.isSuccessful) error("Latest failed: HTTP ${resp.code}")
                val items = org.json.JSONArray(text)
                (0 until items.length()).mapNotNull { i ->
                    val obj = items.getJSONObject(i)
                    val ud = obj.optJSONObject("UserData")
                    val started = ud?.optBoolean("Played", false) == true || (ud?.optLong("PlaybackPositionTicks", 0L) ?: 0L) > 0L
                    val added = obj.optString("DateCreated").let { d ->
                        if (d.isBlank()) 0L else runCatching { java.time.Instant.parse(d).toEpochMilli() }.getOrDefault(0L)
                    }
                    if (started || added < since) return@mapNotNull null
                    runCatching { parseItem(base, token, obj, origin).copy(isNew = true, addedAtMs = added) }.getOrNull()
                }
            }
        }.onFailure { Log.w(TAG, "recentlyAdded failed", it) } // reported: Home marks the load incomplete
    }

    private fun parseItem(base: String, token: String, obj: JSONObject, origin: Origin = Origin.JELLYFIN): MediaItem {
        val id = obj.getString("Id")
        val type = obj.optString("Type")
        val name = obj.optString("Name")
        val isEpisode = type == "Episode"

        // Episode: CARD shows the series name, hero shows "{Episode Name} · S1E10".
        val title = if (isEpisode) obj.optString("SeriesName").ifBlank { name } else name
        val subtitle = if (isEpisode) {
            val season = obj.optInt("ParentIndexNumber", -1)
            val episode = obj.optInt("IndexNumber", -1)
            val marker = if (season >= 0 && episode >= 0) "S${season}E${episode}"
                else if (episode >= 0) "E$episode" else null
            when {
                marker != null && name.isNotBlank() -> "$name · $marker"
                marker != null -> marker
                else -> name
            }
        } else {
            type.ifBlank { "Movie" }
        }

        val year = obj.optInt("ProductionYear", -1).let { if (it > 0) it.toString() else null }

        val userData = obj.optJSONObject("UserData")
        val progress = run {
            val pct = userData?.optDouble("PlayedPercentage", Double.NaN) ?: Double.NaN
            if (!pct.isNaN()) {
                (pct / 100.0).toFloat()
            } else {
                val pos = userData?.optLong("PlaybackPositionTicks", 0L) ?: 0L
                val runtime = obj.optLong("RunTimeTicks", 0L)
                if (runtime > 0L) (pos.toDouble() / runtime.toDouble()).toFloat() else 0f
            }
        }.coerceIn(0f, 1f)

        // Episodes show the series poster when available.
        val imageId = if (isEpisode) obj.optString("SeriesId").ifBlank { id } else id
        // The image's tag goes into the URL: a picture changed on the server then gets a new URL,
        // so the image cache can't keep showing the old one (same URL = same cached bitmap).
        val firstTag = { o: org.json.JSONArray? -> o?.optString(0)?.takeIf { it.isNotBlank() } }
        val primaryTag = if (isEpisode) obj.optString("SeriesPrimaryImageTag").ifBlank { null }
            else obj.optJSONObject("ImageTags")?.optString("Primary")?.ifBlank { null }
        val backdropTag = firstTag(obj.optJSONArray("BackdropImageTags")).takeUnless { isEpisode }
            ?: firstTag(obj.optJSONArray("ParentBackdropImageTags"))
        val tagged = { tag: String? -> if (tag != null) "&tag=" + java.net.URLEncoder.encode(tag, "UTF-8") else "" }
        val posterUrl = "$base/Items/$imageId/Images/Primary?maxHeight=450&quality=90" + tagged(primaryTag)

        return MediaItem(
            id = id,
            title = title,
            subtitle = subtitle,
            year = year,
            posterUrl = posterUrl,
            // series fanart for an episode; a 404 just leaves the poster in the wide card
            backdropUrl = "$base/Items/$imageId/Images/Backdrop?maxWidth=960&quality=85" + tagged(backdropTag),
            progress = progress,
            color = Color(0xFF3A5A7A),
            source = if (origin == Origin.EMBY) "Emby" else "Jellyfin",
            launchPackage = if (origin == Origin.EMBY) EMBY_TV_PACKAGE else "org.jellyfin.androidtv",
            isEpisode = isEpisode,
            origin = origin,
            serverId = obj.optString("ServerId").ifBlank { null },
            positionMs = (userData?.optLong("PlaybackPositionTicks", 0L) ?: 0L).div(10_000L).takeIf { it > 0L },
            providerIds = providerIds(obj.optJSONObject("ProviderIds")),
            lastPlayedMs = userData?.optString("LastPlayedDate").orEmpty().let { d ->
                if (d.isBlank()) 0L else runCatching { java.time.Instant.parse(d).toEpochMilli() }.getOrDefault(0L)
            },
        )
    }

    /** `"ProviderIds": {"Imdb": "tt…", "Tmdb": "…", "Tvdb": "…"}` → "imdb:tt…" (Plex's scheme). */
    private fun providerIds(ids: JSONObject?): Set<String> {
        if (ids == null) return emptySet()
        return ids.keys().asSequence().mapNotNullTo(HashSet()) { k ->
            val scheme = k.lowercase()
            val value = ids.optString(k).trim()
            if (scheme in PROVIDERS && value.isNotEmpty()) "$scheme:${value.lowercase()}" else null
        }
    }
}
