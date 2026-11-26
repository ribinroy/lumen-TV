package com.ribin.lumentv

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Minimal Jellyfin client: authenticate + Continue Watching ("Resume"). */
object JellyfinClient {
    private const val TAG = "JellyfinClient"

    private const val AUTH_HEADER =
        "MediaBrowser Client=\"LumenTV\", Device=\"AndroidTV\", DeviceId=\"lumentv\", Version=\"0.1\""

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private fun String.trimUrl(): String = trim().trimEnd('/')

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
                .toRequestBody(JSON)
            val req = Request.Builder()
                .url("$base/Users/AuthenticateByName")
                .header("Content-Type", "application/json")
                .header("X-Emby-Authorization", AUTH_HEADER)
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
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
    ): List<MediaItem> = withContext(Dispatchers.IO) {
        runCatching {
            val base = baseUrl.trimUrl()
            val url = "$base/Users/$userId/Items/Resume" +
                "?Limit=16&MediaTypes=Video" +
                "&Fields=ProductionYear,SeriesName,ParentIndexNumber,IndexNumber"
            val req = Request.Builder()
                .url(url)
                .header("X-Emby-Token", token)
                .header("Accept", "application/json")
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("Resume failed: HTTP ${resp.code}")
                val items = JSONObject(text).optJSONArray("Items") ?: return@use emptyList()
                (0 until items.length()).mapNotNull { i ->
                    runCatching { parseItem(base, token, items.getJSONObject(i)) }.getOrNull()
                }
            }
        }.getOrElse {
            Log.w(TAG, "continueWatching failed", it)
            emptyList()
        }
    }

    private fun parseItem(base: String, token: String, obj: JSONObject): MediaItem {
        val id = obj.getString("Id")
        val type = obj.optString("Type")
        val name = obj.optString("Name")
        val isEpisode = type == "Episode"

        val title = if (isEpisode) obj.optString("SeriesName").ifBlank { name } else name
        val subtitle = if (isEpisode) {
            val season = obj.optInt("ParentIndexNumber", -1)
            val episode = obj.optInt("IndexNumber", -1)
            buildString {
                if (season >= 0) append("S$season")
                if (episode >= 0) {
                    if (isNotEmpty()) append(" · ")
                    append("E$episode")
                }
                if (isEmpty()) append(name)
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
        val posterUrl = "$base/Items/$imageId/Images/Primary?maxHeight=450&quality=90"

        return MediaItem(
            id = id,
            title = title,
            subtitle = subtitle,
            year = year,
            posterUrl = posterUrl,
            backdropUrl = null,
            progress = progress,
            color = Color(0xFF3A5A7A),
            source = "Jellyfin",
            launchPackage = "org.jellyfin.androidtv",
        )
    }
}
