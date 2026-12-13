package com.ribin.lumentv

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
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
/** External-id schemes both servers report (Plex `Guid`, Jellyfin `ProviderIds`). */
internal val PROVIDERS = setOf("imdb", "tmdb", "tvdb")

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
/**
 * One Home load: the cards, and whether a server in use could not be reached (offline, asleep,
 * timed out). A failed load is incomplete: Home keeps what it already shows instead.
 */
data class HomeLoad(val items: List<MediaItem>, val failed: Boolean)

object MediaRepository {
    /**
     * Reads saved backend config and fetches Continue Watching from Jellyfin,
     * Plex and Watch Next concurrently. Failed sources contribute nothing, and set [HomeLoad.failed].
     */
    suspend fun loadHome(context: Context): HomeLoad = withContext(Dispatchers.Default) {
        // Called from the UI (a LaunchedEffect): the network calls switch to IO themselves, but
        // decoding, merging and filtering are CPU work that mustn't run on the stick's main thread.
        if (com.ribin.lumentv.demo.DemoMode.active) return@withContext HomeLoad(com.ribin.lumentv.demo.DemoMode.items(), false)
        var newItems: List<MediaItem> = emptyList()
        // set from the parallel source calls (Dispatchers.Default threads): atomic, true only
        val anyFailed = java.util.concurrent.atomic.AtomicBoolean(false)
        val config = SettingsStore.read(context)
        // a server is configured but its token can't be decrypted: incomplete, not "nothing there"
        if (config.decryptFailed) anyFailed.set(true)
        val ui = UiPrefs.read(context) // once per load

        // LumenPlay installed: take its Home (merged titles, its order, local resume progress,
        // watched state) so both apps agree. Missing / too old / slow → fetch ourselves below.
        // Only when EVERY server in use here came from LumenPlay: one set up in LumenTV itself
        // isn't in LumenPlay's Home, and its titles must not disappear.
        val access = HomeLinkCodec.access(config)
        val allFromLumenPlay = access.isNotEmpty() &&
            (!config.plexActive() || config.plexState() == LocalServer.LINKED) &&
            (!config.jellyfinActive() || config.jellyfinState() == LocalServer.LINKED) &&
            (!config.embyActive() || config.embyState() == LocalServer.LINKED)
        // An EMPTY Home from LumenPlay isn't trusted: it answers with empty rows when its own load
        // failed (e.g. asked right after boot, before Wi-Fi) or before it has loaded at all, and
        // that kept Home on "Can't reach your library" while the servers were fine. Then we ask
        // the servers ourselves, as when LumenPlay is missing — unless the servers just confirmed
        // that the library really is empty (see [emptyConfirmedUntil]).
        val fromLumenPlay = if (allFromLumenPlay && LumenPlayLink.isAvailable(context)) {
            HomeLinkCodec.decode(LumenPlayLink.home(context), access)
        } else null
        val lumenPlayEmpty = fromLumenPlay != null && fromLumenPlay.continueWatching.isEmpty() && fromLumenPlay.recentlyAdded.isEmpty()
        val linked = fromLumenPlay?.takeIf { !lumenPlayEmpty || System.currentTimeMillis() < emptyConfirmedUntil }
        android.util.Log.i("MediaRepository", if (linked != null) "home from LumenPlay: continue=${linked.continueWatching.size} recent=${linked.recentlyAdded.size}" else "home from servers (LumenPlay link not used: allFromLumenPlay=$allFromLumenPlay)")

        // Fetch everything concurrently. Watch Next needs no server config, so it
        // runs regardless — the rail can be populated by it alone (no Plex/Jellyfin).
        val (apiItems, watchNext) = if (linked != null) coroutineScope {
            // LumenPlay's own Home: same titles, order and progress as LumenPlay shows
            val wn = async { WatchNextClient.load(context) }
            val cw = linked.continueWatching
            if (ui.showNew) newItems = newFromLinked(linked.recentlyAdded, cw)
            Pair(cw, wn.await())
        } else coroutineScope {
            val jellyfin = async {
                if (config.jellyfinActive()) {
                    JellyfinClient.continueWatchingResult(
                        config.jellyfinUrl, config.jellyfinUserId, config.jellyfinToken,
                    ).getOrElse { anyFailed.set(true); emptyList() }
                } else emptyList()
            }
            val plex = async {
                if (config.plexActive()) {
                    PlexClient.onDeckResult(config.plexUrl, config.plexToken).getOrElse { anyFailed.set(true); emptyList() }
                } else emptyList()
            }
            // Emby (imported from LumenPlay) speaks Jellyfin's API
            val emby = async {
                if (config.embyActive()) {
                    JellyfinClient.continueWatchingResult(config.embyUrl, config.embyUserId, config.embyToken, Origin.EMBY)
                        .getOrElse { anyFailed.set(true); emptyList() }
                } else emptyList()
            }
            val wn = async { WatchNextClient.load(context) }
            // a failed Recently Added makes the load incomplete too (else the cache loses its cards)
            val jfNew = async {
                if (ui.showNew && config.jellyfinActive()) {
                    JellyfinClient.recentlyAdded(config.jellyfinUrl, config.jellyfinUserId, config.jellyfinToken)
                        .getOrElse { anyFailed.set(true); emptyList() }
                } else emptyList()
            }
            val plexNew = async {
                if (ui.showNew && config.plexActive()) {
                    PlexClient.recentlyAdded(config.plexUrl, config.plexToken).getOrElse { anyFailed.set(true); emptyList() }
                } else emptyList()
            }
            val embyNew = async {
                if (ui.showNew && config.embyActive()) {
                    JellyfinClient.recentlyAdded(config.embyUrl, config.embyUserId, config.embyToken, origin = Origin.EMBY)
                        .getOrElse { anyFailed.set(true); emptyList() }
                } else emptyList()
            }
            val cw = mergeAcrossServers(jellyfin.await() + plex.await() + emby.await())
            newItems = newestFirst(jfNew.await() + plexNew.await() + embyNew.await(), cw)
            Pair(cw, wn.await())
        }

        // LumenPlay said "empty" and the servers agree (complete load, nothing there): believe
        // LumenPlay's empty answer for a while instead of paying the server fetch on every load.
        if (lumenPlayEmpty && linked == null) {
            emptyConfirmedUntil = if (!anyFailed.get() && apiItems.isEmpty() && newItems.isEmpty()) {
                System.currentTimeMillis() + EMPTY_CONFIRMED_MS
            } else 0L
        }

        // De-dupe Watch Next against the API results by normalized title (case-
        // insensitive): a title already shown via Plex/Jellyfin shouldn't also
        // appear from Watch Next.
        val apiTitles = apiItems.mapTo(HashSet()) { it.title.normalizeTitle() }
        val watchNextOnly = watchNext.filter { it.title.normalizeTitle() !in apiTitles }

        // API items first (richer metadata/art), then remaining Watch Next
        // (already sorted most-recently-engaged first), minus rows the user removed.
        // New (recently added, not started) titles lead, then Continue Watching.
        val hidden = ui.hiddenWatchNext
        HomeLoad((newItems + apiItems + watchNextOnly).filter { it.hideKey !in hidden }, anyFailed.get())
    }

    /** Until when an empty Home from LumenPlay is accepted (the servers confirmed it); 0 = not. */
    @Volatile private var emptyConfirmedUntil = 0L
    private const val EMPTY_CONFIRMED_MS = 5 * 60_000L

    private const val MAX_NEW = 6
    private const val NEW_DAYS = 14

    /** New from LumenPlay's Recently Added: added in the last [NEW_DAYS] days, not started or watched, not in Continue Watching. */
    private fun newFromLinked(recent: List<MediaItem>, continueWatching: List<MediaItem>, now: Long = System.currentTimeMillis()): List<MediaItem> {
        val cwTitles = continueWatching.mapTo(HashSet()) { it.title.normalizeTitle() }
        val since = now - NEW_DAYS * 86_400_000L
        return recent.asSequence()
            .filter { it.addedAtMs >= since && !it.watched && it.progress <= 0f && it.positionMs == null }
            .filter { it.title.normalizeTitle() !in cwTitles }
            .distinctBy { it.title.normalizeTitle() }
            .take(MAX_NEW)
            .map { it.copy(isNew = true) }
            .toList()
    }

    /**
     * Recently added titles: one card per show (its newest episode / season), the same title
     * on both servers merged, nothing already in Continue Watching; newest first, at most
     * [MAX_NEW].
     */
    private fun newestFirst(items: List<MediaItem>, continueWatching: List<MediaItem>): List<MediaItem> {
        val cwTitles = continueWatching.mapTo(HashSet()) { it.title.normalizeTitle() }
        val perShow = items
            .sortedByDescending { it.addedAtMs }
            .distinctBy { "${it.origin}|${it.title.normalizeTitle()}" }
            .filter { it.title.normalizeTitle() !in cwTitles }
        // merge copies of the same title on Plex + Jellyfin (newest added copy leads)
        val merged = mergeAcrossServers(perShow.map { it.copy(lastPlayedMs = it.addedAtMs) })
        return merged.sortedByDescending { it.addedAtMs }.take(MAX_NEW)
    }

    private fun String.normalizeTitle(): String = trim().lowercase()

    private val NON_ALNUM = Regex("[^\\p{L}\\p{N}]+")
    private val SXE = Regex("""\bS(\d+)\s*E(\d+)\b""", RegexOption.IGNORE_CASE)

    /**
     * The same title on Plex AND Jellyfin (LumenPlay links both) shows once, like LumenPlay's
     * merged library: same IMDb / TMDb / TVDb id, or — when a copy has no ids — the same
     * normalised title + year (episodes: series + SxEy). The most recently played copy wins
     * (its progress, resume point and server open in LumenPlay); the others ride along as
     * [MediaItem.alternatives]. Copies on one server are never merged with each other. With
     * both servers present the rail is ordered by when each title was last played.
     */
    internal fun mergeAcrossServers(items: List<MediaItem>): List<MediaItem> {
        if (items.map { it.origin }.distinct().size < 2) return items
        // fallback keys once per item, not per comparison (the grouping below is O(n²))
        val keys = items.map { fallbackKey(it) }
        val groups = ArrayList<MutableList<Int>>() // indices into items / keys
        for (i in items.indices) {
            val item = items[i]
            val group = groups.firstOrNull { g ->
                g.none { items[it].origin == item.origin } && g.any { sameTitle(items[it], keys[it], item, keys[i]) }
            }
            if (group != null) group += i else groups += mutableListOf(i)
        }
        val merged = groups.map { idx ->
            val g = idx.map { items[it] }
            val best = g.maxBy { it.lastPlayedMs } // first wins a tie (keeps the source order)
            if (g.size == 1) best else best.copy(alternatives = g.filter { it !== best })
        }
        return merged.withIndex()
            .sortedWith(compareByDescending<IndexedValue<MediaItem>> { it.value.lastPlayedMs }.thenBy { it.index })
            .map { it.value }
    }

    /** [ka] / [kb]: the precomputed [fallbackKey] of [a] / [b]. */
    private fun sameTitle(a: MediaItem, ka: String, b: MediaItem, kb: String): Boolean {
        if (a.looksLikeEpisode != b.looksLikeEpisode) return false
        if (a.providerIds.any { it in b.providerIds }) return true
        // both carry an id of the same scheme and none matched: different titles
        val schemesA = a.providerIds.mapTo(HashSet()) { it.substringBefore(':') }
        if (b.providerIds.any { it.substringBefore(':') in schemesA }) return false
        // a copy without (comparable) ids: normalised title + year / series + SxEy
        if (ka == kb) return true
        // a movie whose year one server doesn't know: the title alone
        return !a.looksLikeEpisode && (a.year == null || b.year == null) && ka.substringBefore('|') == kb.substringBefore('|')
    }

    /** Title + year for movies; series + SxEy for episodes (an episode's year varies by server). */
    private fun fallbackKey(m: MediaItem): String {
        val title = m.title.normalizeTitle().replace(NON_ALNUM, " ").trim()
        return if (m.looksLikeEpisode) {
            val sxe = SXE.find(m.subtitle)?.let { "s${it.groupValues[1].toInt()}e${it.groupValues[2].toInt()}" } ?: m.subtitle.normalizeTitle()
            "$title|$sxe"
        } else "$title|${m.year.orEmpty()}"
    }

    /** True if a Plex or Jellyfin server is configured (used to tell "offline" from "not set up"). */
    suspend fun isConfigured(context: Context): Boolean {
        if (com.ribin.lumentv.demo.DemoMode.active) return true
        val c = SettingsStore.read(context)
        // an undecryptable token still counts: the server is set up, just unusable right now
        return c.jellyfinActive() || c.plexActive() || c.embyActive() || c.decryptFailed
    }
}
