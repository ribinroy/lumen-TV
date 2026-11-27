package com.ribin.lumentv

import android.content.Context
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp stack for the whole data layer. One dispatcher + one connection
 * pool keeps thread and socket count low on the ~2 GB stick, instead of each
 * client object spinning up its own. OkHttp recommends a single shared instance.
 */
internal object Http {
    /**
     * Default client: 8s connect/read timeouts, 15s overall per call. The cleartext guard
     * runs as an application interceptor (fail before connecting) AND a network
     * interceptor (also catches https -> http redirects).
     */
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .addInterceptor(CleartextGuard)
        .addNetworkInterceptor(CleartextGuard)
        .build()

    /** Short-timeout probe for reachability checks; shares the pool + dispatcher. */
    val probe: OkHttpClient = client.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()
}

/**
 * S4: plain http:// is only allowed to LAN / private hosts (the user's Plex/Jellyfin
 * box). Anything public must be https, so tokens can't leak over the internet.
 */
internal object CleartextGuard : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!url.isHttps && !isPrivateHost(url.host)) {
            throw IOException("Blocked cleartext HTTP to public host ${url.host}")
        }
        return chain.proceed(chain.request())
    }
}

/** True for LAN/loopback/link-local addresses and local-only hostnames. */
internal fun isPrivateHost(rawHost: String): Boolean {
    val host = rawHost.lowercase().trim().removePrefix("[").removeSuffix("]")
    if (host.isEmpty()) return false
    if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan") ||
        host.endsWith(".home.arpa")) return true
    val v4 = host.split('.')
    if (v4.size == 4 && v4.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }) {
        val a = v4[0].toInt(); val b = v4[1].toInt()
        return a == 10 || a == 127 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }
    if (host.contains(':')) { // IPv6 literal
        return host == "::1" || host.startsWith("fc") || host.startsWith("fd") ||
            host.startsWith("fe8") || host.startsWith("fe9") || host.startsWith("fea") || host.startsWith("feb")
    }
    // a bare hostname with no dots (e.g. "nas") only resolves on the LAN
    return !host.contains('.')
}

/** Read a (JSON) response body, refusing anything over [max] bytes (S5c). */
internal fun Response.limitedBody(max: Long = 2L * 1024 * 1024): String {
    val src = body?.source() ?: return ""
    if (src.request(max + 1)) throw IOException("Response too large")
    return src.buffer.readUtf8()
}

/** Normalise a base URL: strip surrounding whitespace and any trailing slash. */
internal fun String.trimUrl(): String = trim().trimEnd('/')

/**
 * Continue Watching source: configured Plex/Jellyfin backends plus Android TV's
 * system Watch Next list. Empty when nothing is available.
 */
object MediaRepository {
    /**
     * Reads saved backend config and fetches Continue Watching from Jellyfin,
     * Plex and Watch Next concurrently. Failed sources contribute nothing.
     */
    suspend fun loadContinueWatching(context: Context): List<MediaItem> {
        if (com.ribin.lumentv.demo.DemoMode.active) return com.ribin.lumentv.demo.DemoMode.items()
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
        // (already sorted most-recently-engaged first), minus rows the user removed.
        val hidden = UiPrefs.read(context).hiddenWatchNext
        return (apiItems + watchNextOnly).filter { it.hideKey !in hidden }
    }

    private fun String.normalizeTitle(): String = trim().lowercase()

    /** True if a Plex or Jellyfin server is configured (used to tell "offline" from "not set up"). */
    suspend fun isConfigured(context: Context): Boolean {
        if (com.ribin.lumentv.demo.DemoMode.active) return true
        val c = SettingsStore.read(context)
        return c.jellyfinReady() || c.plexReady()
    }
}
