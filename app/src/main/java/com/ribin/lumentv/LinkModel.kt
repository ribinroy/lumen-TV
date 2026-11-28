package com.ribin.lumentv

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/*
 * "Easy link" with LumenPlay — the pure (Android-free, unit-tested) half. LumenPlay exports
 * its configured Plex / Jellyfin servers through a provider that only answers LumenTV; this
 * side checks that the provider really is LumenPlay (package + pinned signing cert), parses
 * its payload and decides what to import. The Android glue lives in LumenPlayLink.kt.
 */

internal object LinkContract {
    const val LUMENPLAY_PACKAGE = "com.ribin.lumenplay"
    const val AUTHORITY = "com.ribin.lumenplay.serverlink"
    const val METHOD_GET_SERVERS = "getServers"
    const val KEY_PAYLOAD = "payload"
    /** Token-free list of LumenPlay's configured servers: ["plex:<id>", "jellyfin:<id>"]. */
    const val METHOD_SERVER_KEYS = "serverKeys"
    const val KEY_SERVER_KEYS = "serverKeys"
    const val LUMENPLAY_ACTIVITY = "com.ribin.lumenplay.MainActivity"

    /** Value stored in SettingsStore for servers that came from LumenPlay. */
    const val SOURCE_LUMENPLAY = "lumenplay"

    /**
     * SHA-256 of LumenPlay's release signing certificate (CN=LumenPlay). Local debug builds
     * of LumenPlay are signed with the same key. A provider signed with anything else is
     * never queried, so an impostor app claiming the authority can't feed us servers.
     */
    val LUMENPLAY_CERT_SHA256: Set<String> = setOf(
        "5aae061ade45a6c3a28c55c8c54785df0e5b4d08d0c3e743bd7a31fe685d180e",
    )
}

/** Package + signing-certificate pinning, shared shape with LumenPlay's check. */
internal object LinkTrust {
    fun normalize(digest: String): String = digest.replace(":", "").replace(" ", "").lowercase()

    /** Exactly one package == [expectedPackage], ≥ 1 signer, and every signer pinned. */
    fun isTrusted(
        packages: List<String>,
        certSha256: List<String>,
        expectedPackage: String,
        pinnedSha256: Set<String>,
    ): Boolean {
        if (packages.size != 1 || packages[0] != expectedPackage) return false
        if (certSha256.isEmpty()) return false
        val pins = pinnedSha256.map(::normalize).filter { it.length == 64 }.toSet()
        if (pins.isEmpty()) return false
        return certSha256.all { normalize(it) in pins }
    }
}

/**
 * lumenplay://play?server=<plex|jellyfin>:<serverId>&id=<itemId>[&pos=<ms>] for a card, or
 * null if the item can't be addressed (unknown server id, odd ids). Mirrors LumenPlay's
 * strict parser, so a link we build is always one it accepts.
 */
internal fun lumenPlayLink(kind: String, serverId: String?, itemId: String, positionMs: Long?): String? {
    if (serverId == null || !LINK_SERVER_ID.matches(serverId)) return null
    val idOk = when (kind) {
        "plex" -> LINK_PLEX_ITEM.matches(itemId)
        "jellyfin" -> LINK_JELLYFIN_ITEM.matches(itemId)
        "emby" -> LINK_EMBY_ITEM.matches(itemId)
        else -> return null
    }
    if (!idOk) return null
    val pos = positionMs?.takeIf { it in 1..LINK_MAX_POSITION_MS }?.let { "&pos=$it" }.orEmpty()
    return "lumenplay://play?server=$kind:$serverId&id=$itemId$pos"
}

private val LINK_SERVER_ID = Regex("^[A-Za-z0-9-]{1,64}$")
private val LINK_PLEX_ITEM = Regex("^[0-9]{1,12}$")
private val LINK_JELLYFIN_ITEM =
    Regex("^[0-9a-fA-F]{32}$|^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
/** Emby item ids are numeric (as in LumenPlay's parser). */
private val LINK_EMBY_ITEM = Regex("^[0-9]{1,19}$")
private const val LINK_MAX_POSITION_MS = 48L * 60 * 60 * 1000

internal data class LinkedPlex(
    val baseUrl: String,
    val token: String,
    val serverName: String,
    val userName: String,
) {
    override fun toString() = "LinkedPlex(baseUrl=$baseUrl, serverName=$serverName, userName=$userName, token=***)"
}

internal data class LinkedJellyfin(
    val baseUrl: String,
    val token: String,
    val userId: String,
    val userName: String,
    val serverName: String,
    /** DeviceId the token is bound to — must be sent with it. */
    val deviceId: String?,
) {
    override fun toString() =
        "LinkedJellyfin(baseUrl=$baseUrl, userId=$userId, userName=$userName, serverName=$serverName, token=***)"
}

/** [emby] uses the Jellyfin shape: same API, a token bound to a user + DeviceId. */
internal data class LinkedServers(val plex: LinkedPlex? = null, val jellyfin: LinkedJellyfin? = null, val emby: LinkedJellyfin? = null)

internal object LinkPayload {
    private val json = Json { ignoreUnknownKeys = true }

    /** Lenient: malformed entries are dropped; the first valid entry per kind wins. */
    fun decode(text: String?): LinkedServers {
        if (text.isNullOrBlank()) return LinkedServers()
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return LinkedServers()
        val list = root["servers"] as? JsonArray ?: return LinkedServers()
        var plex: LinkedPlex? = null
        var jellyfin: LinkedJellyfin? = null
        var emby: LinkedJellyfin? = null
        for (el in list) {
            val o = el as? JsonObject ?: continue
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.trim()?.ifEmpty { null }
            val base = str("baseUrl")?.trimEnd('/') ?: continue
            if (!base.startsWith("http://") && !base.startsWith("https://")) continue
            val token = str("token") ?: continue
            when (str("kind")) {
                "plex" -> if (plex == null) plex = LinkedPlex(
                    baseUrl = base, token = token,
                    serverName = str("serverName").orEmpty(), userName = str("userName").orEmpty(),
                )
                "jellyfin" -> if (jellyfin == null) {
                    val userId = str("userId") ?: continue
                    jellyfin = LinkedJellyfin(
                        baseUrl = base, token = token, userId = userId,
                        userName = str("userName").orEmpty(), serverName = str("serverName").orEmpty(),
                        deviceId = str("deviceId"),
                    )
                }
                "emby" -> if (emby == null) {
                    val userId = str("userId") ?: continue
                    emby = LinkedJellyfin(
                        baseUrl = base, token = token, userId = userId,
                        userName = str("userName").orEmpty(), serverName = str("serverName").orEmpty(),
                        deviceId = str("deviceId"),
                    )
                }
            }
        }
        return LinkedServers(plex, jellyfin, emby)
    }
}

/** What LumenTV has now, per kind: nothing, its own sign-in, or a copy from LumenPlay. */
internal enum class LocalServer { NONE, OWN, LINKED }

internal data class ImportPlan(val plex: LinkedPlex?, val jellyfin: LinkedJellyfin?, val emby: LinkedJellyfin? = null) {
    val isEmpty get() = plex == null && jellyfin == null && emby == null
}

/**
 * Decide what to import. A server the user set up in LumenTV itself is never overwritten.
 * Missing kinds are filled in; when [refreshLinked], copies that came from LumenPlay are
 * updated too (e.g. after a re-sign-in there). If LumenPlay no longer has a kind, LumenTV
 * keeps its copy (the launcher must not lose Continue Watching because the player signed
 * out); the user can reconnect or replace it in Setup.
 */
internal fun planImport(
    plexNow: LocalServer,
    jellyfinNow: LocalServer,
    offered: LinkedServers,
    refreshLinked: Boolean,
    embyNow: LocalServer = LocalServer.NONE,
): ImportPlan {
    fun wanted(now: LocalServer) = now == LocalServer.NONE || (refreshLinked && now == LocalServer.LINKED)
    return ImportPlan(
        plex = offered.plex?.takeIf { wanted(plexNow) },
        jellyfin = offered.jellyfin?.takeIf { wanted(jellyfinNow) },
        emby = offered.emby?.takeIf { wanted(embyNow) },
    )
}
