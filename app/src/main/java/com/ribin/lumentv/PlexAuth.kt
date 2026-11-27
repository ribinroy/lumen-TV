package com.ribin.lumentv

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * plex.tv PIN ("link") OAuth flow.
 *
 * Lets a user authorize LumenTV by typing a short code at plex.tv/link on any
 * phone/computer, instead of hunting for an X-Plex-Token. The resulting account
 * token works as the server's X-Plex-Token.
 */
object PlexAuth {
    private const val TAG = "PlexAuth"

    /** Stable, app-wide client identifier for plex.tv. */
    const val CLIENT_ID = "lumentv-6f3d9b2a-1e4c-4a8f-9c7d-2b5e8f1a3c6d"

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    /** Short-timeout client for probing candidate server connections. */
    private val probe = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()

    data class PlexPin(val id: Long, val code: String)

    private fun Request.Builder.plexHeaders(): Request.Builder = this
        .header("X-Plex-Product", "LumenTV")
        .header("X-Plex-Client-Identifier", CLIENT_ID)
        .header("Accept", "application/json")

    /** POST /api/v2/pins?strong=true → a fresh PIN (id + 4-char code). */
    suspend fun requestPin(): Result<PlexPin> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://plex.tv/api/v2/pins?strong=true")
                .post(FormBody.Builder().build())
                .plexHeaders()
                .build()
            http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("requestPin failed: HTTP ${resp.code}")
                val obj = JSONObject(text)
                val id = obj.optLong("id", -1L)
                val code = obj.optString("code")
                if (id <= 0L || code.isBlank()) error("requestPin: missing id/code")
                PlexPin(id = id, code = code)
            }
        }.onFailure { Log.w(TAG, "requestPin failed", it) }
    }

    /**
     * Poll GET /api/v2/pins/{id} every ~2s until it carries a non-empty
     * authToken (user linked the code) or [timeoutMs] elapses.
     */
    suspend fun pollToken(pinId: Long, timeoutMs: Long = 120_000): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val req = Request.Builder()
                        .url("https://plex.tv/api/v2/pins/$pinId")
                        .get()
                        .plexHeaders()
                        .build()
                    val token = http.newCall(req).execute().use { resp ->
                        val text = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) error("pollToken failed: HTTP ${resp.code}")
                        JSONObject(text).optString("authToken").takeIf { it.isNotBlank() }
                    }
                    if (token != null) return@runCatching token
                    if (System.currentTimeMillis() >= deadline) {
                        error("Timed out waiting for authorization")
                    }
                    delay(2_000)
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            }.onFailure { Log.w(TAG, "pollToken failed", it) }
        }

    /**
     * Find this account's own Plex Media Server and return a reachable base URL,
     * or null. Queries plex.tv for the account's resources, keeps owned servers,
     * orders each server's connections (private-LAN local first, then any
     * non-relay, then relay) and returns the first one that answers /identity.
     */
    suspend fun discoverServer(token: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("https://plex.tv/api/v2/resources?includeHttps=1&includeRelay=1")
                .get()
                .plexHeaders()
                .header("X-Plex-Token", token)
                .build()
            val devices = http.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) error("discoverServer failed: HTTP ${resp.code}")
                JSONArray(text)
            }

            val candidates = mutableListOf<String>()
            for (i in 0 until devices.length()) {
                val dev = devices.optJSONObject(i) ?: continue
                val provides = dev.optString("provides")
                val owned = dev.optBoolean("owned", false)
                if (!owned || !provides.split(",").contains("server")) continue

                val connections = dev.optJSONArray("connections") ?: continue
                val conns = (0 until connections.length())
                    .mapNotNull { connections.optJSONObject(it) }

                // Priority: local private-LAN first, then any non-relay, then relay.
                // sortedBy is stable, so equal-rank connections keep their order.
                val ordered = conns.sortedBy { c ->
                    val local = c.optBoolean("local", false)
                    val relay = c.optBoolean("relay", false)
                    when {
                        local && isPrivateLan(c.optString("address")) -> 0
                        !relay -> 1
                        else -> 2
                    }
                }
                for (c in ordered) {
                    val uri = c.optString("uri")
                    if (uri.isNotBlank()) candidates += uri.trimEnd('/')
                }
            }

            candidates.firstOrNull { reachable(it, token) }
        }.getOrElse {
            Log.w(TAG, "discoverServer failed", it)
            null
        }
    }

    private fun isPrivateLan(address: String): Boolean =
        address.startsWith("192.168.") || address.startsWith("10.") || address.startsWith("172.")

    /** Quick GET {uri}/identity with the token; HTTP 200 means reachable. */
    private fun reachable(uri: String, token: String): Boolean = runCatching {
        val req = Request.Builder()
            .url("$uri/identity")
            .get()
            .plexHeaders()
            .header("X-Plex-Token", token)
            .build()
        probe.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)
}
