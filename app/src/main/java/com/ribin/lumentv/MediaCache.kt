package com.ribin.lumentv

import android.content.Context
import android.util.AtomicFile
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last complete Home (every server answered), kept on disk so a cold start, or a start
 * with no network yet, shows the cards at once instead of an empty page. A plain file, not a
 * DataStore: writing it must not re-emit the UI settings flow. App-private storage only.
 *
 * No tokens on disk: SettingsStore keeps them Keystore-encrypted, so a card only records
 * whether its art needed the server's token ("auth"), and [read] puts the current token back.
 */
internal object MediaCache {
    private const val FILE = "home_cache.json"
    // 2: poster headers replaced by the "auth" flag (version 1 files held tokens in plaintext)
    private const val VERSION = 2

    private fun file(ctx: Context) = AtomicFile(File(ctx.filesDir, FILE))

    /**
     * What the file holds now (last read or written), so a load that changed nothing — most of
     * them, every 5 min — doesn't rewrite it: less flash wear on the stick.
     */
    @Volatile private var onDisk: List<MediaItem>? = null

    /** The cached cards, or null (none yet, or unreadable: a cache from another version counts as none). */
    suspend fun read(ctx: Context): List<MediaItem>? = withContext(Dispatchers.IO) {
        runCatching {
            val f = file(ctx)
            val o = JSONObject(String(f.readFully(), Charsets.UTF_8))
            if (o.getInt("v") != VERSION) {
                f.delete() // an older cache may hold plaintext tokens: don't keep it around
                return@runCatching null
            }
            val config = SettingsStore.read(ctx)
            val a = o.getJSONArray("items")
            (0 until a.length()).map { decode(a.getJSONObject(it), config) }
        }.getOrNull()?.also { onDisk = it }
    }

    suspend fun write(ctx: Context, items: List<MediaItem>) = withContext(Dispatchers.IO) {
        if (com.ribin.lumentv.demo.DemoMode.active) return@withContext // never persist made-up titles
        if (items == onDisk) return@withContext // unchanged since the last read / write
        val f = file(ctx)
        val out = runCatching { f.startWrite() }.getOrNull() ?: return@withContext
        runCatching {
            val json = JSONObject().put("v", VERSION).put("items", JSONArray().also { a -> items.forEach { a.put(encode(it)) } })
            out.write(json.toString().toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
            onDisk = items
        }.onFailure { f.failWrite(out) }
    }

    private fun encode(m: MediaItem): JSONObject = JSONObject().apply {
        put("id", m.id); put("title", m.title); put("sub", m.subtitle)
        m.year?.let { put("year", it) }
        m.posterUrl?.let { put("poster", it) }
        m.backdropUrl?.let { put("backdrop", it) }
        put("progress", m.progress.toDouble()); put("color", m.color.toArgb()); put("source", m.source)
        m.launchPackage?.let { put("pkg", it) }
        m.deepLink?.let { put("deep", it) }
        m.launchIntentUri?.let { put("intent", it) }
        put("aspect", m.aspectRatio.toDouble()); put("episode", m.isEpisode)
        put("auth", m.posterHeaders.isNotEmpty()) // never the token itself
        put("origin", m.origin.name)
        m.serverId?.let { put("server", it) }
        m.positionMs?.let { put("pos", it) }
        put("ids", JSONArray(m.providerIds.toList()))
        put("played", m.lastPlayedMs)
        put("alts", JSONArray().also { a -> m.alternatives.forEach { a.put(encode(it)) } })
        put("new", m.isNew); put("added", m.addedAtMs); put("watched", m.watched)
        put("hide", m.hideKey)
    }

    /** The art header for a card from [origin], with the token held now (none if it's empty). */
    private fun authHeader(origin: Origin, c: LumenConfig): Map<String, String> {
        val (name, token) = when (origin) {
            Origin.PLEX -> "X-Plex-Token" to c.plexToken
            Origin.JELLYFIN -> "X-Emby-Token" to c.jellyfinToken
            Origin.EMBY -> "X-Emby-Token" to c.embyToken
            else -> return emptyMap()
        }
        return if (token.isEmpty()) emptyMap() else mapOf(name to token)
    }

    private fun decode(o: JSONObject, config: LumenConfig): MediaItem {
        fun str(k: String): String? = if (o.has(k) && !o.isNull(k)) o.getString(k) else null
        val origin = Origin.valueOf(o.getString("origin"))
        val headers = if (o.optBoolean("auth")) authHeader(origin, config) else emptyMap()
        val ids = o.getJSONArray("ids").let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }
        val alts = o.getJSONArray("alts").let { a -> (0 until a.length()).map { decode(a.getJSONObject(it), config) } }
        return MediaItem(
            id = o.getString("id"), title = o.getString("title"), subtitle = o.getString("sub"),
            year = str("year"), posterUrl = str("poster"), backdropUrl = str("backdrop"),
            progress = o.getDouble("progress").toFloat(), color = Color(o.getInt("color")),
            source = o.getString("source"), launchPackage = str("pkg"),
            deepLink = str("deep"), launchIntentUri = str("intent"),
            aspectRatio = o.getDouble("aspect").toFloat(), isEpisode = o.getBoolean("episode"),
            posterHeaders = headers, origin = origin,
            serverId = str("server"), positionMs = if (o.has("pos")) o.getLong("pos") else null,
            providerIds = ids, lastPlayedMs = o.getLong("played"), alternatives = alts,
            isNew = o.getBoolean("new"), addedAtMs = o.getLong("added"), watched = o.getBoolean("watched"),
            hideKey = o.getString("hide"),
        )
    }
}
