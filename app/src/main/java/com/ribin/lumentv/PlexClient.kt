package com.ribin.lumentv

import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Minimal Plex client: the "On Deck" (Continue Watching) rail. */
object PlexClient {
    private const val TAG = "PlexClient"

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    private fun String.trimUrl(): String = trim().trimEnd('/')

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
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("onDeck failed: HTTP ${resp.code}")
                val container = JSONObject(text).optJSONObject("MediaContainer")
                val metadata = container?.optJSONArray("Metadata") ?: return@use emptyList()
                (0 until metadata.length()).mapNotNull { i ->
                    runCatching { parseItem(base, token, metadata.getJSONObject(i)) }.getOrNull()
                }
            }
        }.getOrElse {
            Log.w(TAG, "onDeck failed", it)
            emptyList()
        }
    }

    private fun parseItem(base: String, token: String, obj: JSONObject): MediaItem {
        val id = obj.optString("ratingKey").ifBlank { obj.optString("key") }
        val title = obj.optString("title")
        val subtitle = obj.optString("grandparentTitle").ifBlank { obj.optString("type") }
        val year = obj.optInt("year", -1).let { if (it > 0) it.toString() else null }

        val viewOffset = obj.optLong("viewOffset", 0L)
        val duration = obj.optLong("duration", 0L)
        val progress = (if (duration > 0L) viewOffset.toDouble() / duration.toDouble() else 0.0)
            .toFloat().coerceIn(0f, 1f)

        val thumb = obj.optString("thumb")
        val posterUrl = if (thumb.isNotBlank()) "$base$thumb?X-Plex-Token=$token" else null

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
        )
    }
}
