package com.ribin.lumentv

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * "Home link": LumenPlay's own Continue Watching + Recently Added (merged across servers, its
 * order, its local resume progress and watched state), so LumenTV's Home matches LumenPlay's.
 * Asked through LumenPlay's pinned provider ([LumenPlayLink.home]); when LumenPlay is missing,
 * too old, or slow, [MediaRepository] fetches from the servers itself as before.
 *
 * No credentials come over this link: artwork URLs are plain, and LumenTV adds the token it
 * already holds — only for a URL on that same server (scheme, host and port must match).
 */
internal object HomeLinkContract {
    const val METHOD_GET_HOME = "getHome"
    const val EXTRA_MAX_AGE_MS = "maxAgeMs"
    const val KEY_PAYLOAD = "home"
    const val VERSION = 1
}

/** LumenPlay's two rows, mapped to LumenTV cards. */
internal data class LinkedHome(
    val continueWatching: List<MediaItem>,
    val recentlyAdded: List<MediaItem>,
    val loadedAtMs: Long,
)

/** A server LumenTV may use for a card: where it is and the header that authorises its art. */
internal data class ServerAccess(val baseUrl: String, val tokenHeader: Pair<String, String>)

internal object HomeLinkCodec {
    private val json = Json { ignoreUnknownKeys = true }
    private val ID = Regex("^[A-Za-z0-9._-]{1,128}$")

    /** The active servers of [c] by link kind ("plex" / "jellyfin" / "emby"). */
    fun access(c: LumenConfig): Map<String, ServerAccess> = buildMap {
        if (c.plexActive()) put("plex", ServerAccess(c.plexUrl.trimUrl(), "X-Plex-Token" to c.plexToken))
        if (c.jellyfinActive()) put("jellyfin", ServerAccess(c.jellyfinUrl.trimUrl(), "X-Emby-Token" to c.jellyfinToken))
        if (c.embyActive()) put("emby", ServerAccess(c.embyUrl.trimUrl(), "X-Emby-Token" to c.embyToken))
    }

    /**
     * Parse LumenPlay's payload. Titles from a server that isn't active in LumenTV (switched
     * off or removed here) are dropped — and so are their copies. Null = unusable payload.
     */
    fun decode(text: String?, servers: Map<String, ServerAccess>): LinkedHome? {
        if (text.isNullOrBlank()) return null
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        if ((root["v"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() != HomeLinkContract.VERSION) return null
        fun row(key: String) = (root[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> card(o, servers) } }
        // what came over vs what was kept: a server LumenTV doesn't have active drops its cards
        android.util.Log.i("HomeLink", "LumenPlay sent continue=${(root["continue"] as? JsonArray)?.size ?: 0} " +
            "recent=${(root["recent"] as? JsonArray)?.size ?: 0}; servers here=${servers.keys}")
        return LinkedHome(
            continueWatching = row("continue"),
            recentlyAdded = row("recent"),
            loadedAtMs = (root["loadedAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
        )
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.dbl(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    private fun card(o: JsonObject, servers: Map<String, ServerAccess>): MediaItem? {
        val base = copy(o, servers) ?: return null
        val access = servers.getValue(o.str("kind")!!)
        val type = o.str("type").orEmpty()
        val backdrop = o.str("backdrop")?.takeIf { sameServer(it, access.baseUrl) }
        val poster = o.str("poster")?.takeIf { sameServer(it, access.baseUrl) }
        val played = o.bool("played") == true
        val title = o.str("title") ?: return null
        val subtitle = o.str("subtitle").orEmpty()
        val year = o.num("year")?.toString()
        val episode = type == "episode" || type == "season"
        // the same title on the other servers: same card text, their own id / resume point
        val alternatives = (o["alsoOn"] as? JsonArray).orEmpty().mapNotNull { a ->
            (a as? JsonObject)?.let { copy(it, servers) }?.copy(title = title, subtitle = subtitle, year = year, isEpisode = episode)
        }
        val progress = if (played) 0f else (o.dbl("progress") ?: 0.0).toFloat().coerceIn(0f, 1f)
        return base.copy(
            title = title,
            subtitle = subtitle,
            year = year,
            posterUrl = poster ?: backdrop,
            backdropUrl = backdrop,
            progress = progress,
            // copy() keeps the key built at progress 0: recompute it for the real progress
            hideKey = hideKeyFor(base.origin, base.id, progress),
            isEpisode = episode,
            posterHeaders = if (poster != null || backdrop != null) mapOf(access.tokenHeader) else emptyMap(),
            providerIds = (o["ids"] as? JsonArray).orEmpty().mapNotNullTo(HashSet()) { (it as? JsonPrimitive)?.contentOrNull },
            lastPlayedMs = o.num("lastPlayedAt") ?: 0L,
            addedAtMs = o.num("addedAt") ?: 0L,
            alternatives = alternatives,
            watched = played,
        )
    }

    /** The identity part of a card (kind, server, id, resume point, which app opens it). */
    private fun copy(o: JsonObject, servers: Map<String, ServerAccess>): MediaItem? {
        val kind = o.str("kind") ?: return null
        servers[kind] ?: return null // switched off / removed in LumenTV
        val serverId = o.str("serverId")?.takeIf { ID.matches(it) } ?: return null
        val id = o.str("id")?.takeIf { ID.matches(it) } ?: return null
        val pos = o.num("positionMs")?.takeIf { it > 0L }
        val origin = when (kind) { "plex" -> Origin.PLEX; "jellyfin" -> Origin.JELLYFIN; else -> Origin.EMBY }
        return MediaItem(
            id = id,
            title = "",
            subtitle = "",
            year = null,
            posterUrl = null,
            backdropUrl = null,
            progress = 0f,
            color = Color(0xFF3A5A7A),
            source = when (origin) { Origin.PLEX -> "Plex"; Origin.JELLYFIN -> "Jellyfin"; else -> "Emby" },
            launchPackage = when (origin) { Origin.PLEX -> "com.plexapp.android"; Origin.JELLYFIN -> "org.jellyfin.androidtv"; else -> EMBY_TV_PACKAGE },
            // Plex's own app opens this exact item (and resumes) when LumenPlay isn't used
            deepLink = if (origin == Origin.PLEX) {
                "plex://server://$serverId/com.plexapp.plugins.library/library/metadata/$id" + (pos?.let { "?viewOffset=$it" } ?: "")
            } else null,
            origin = origin,
            serverId = serverId,
            positionMs = pos,
        )
    }

    /** Only send a server's token with art from that same server. */
    internal fun sameServer(url: String, base: String): Boolean = runCatching {
        val a = java.net.URI(url)
        val b = java.net.URI(base)
        a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && port(a) == port(b)
    }.getOrDefault(false)

    private fun port(u: java.net.URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
}
