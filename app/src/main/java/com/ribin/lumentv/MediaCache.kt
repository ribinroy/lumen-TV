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
 * DataStore: writing it must not re-emit the UI settings flow. App-private storage only; the
 * poster headers inside carry the same server tokens SettingsStore already keeps.
 */
internal object MediaCache {
    private const val FILE = "home_cache.json"
    private const val VERSION = 1

    private fun file(ctx: Context) = AtomicFile(File(ctx.filesDir, FILE))

    /** The cached cards, or null (none yet, or unreadable: a cache from another version counts as none). */
    suspend fun read(ctx: Context): List<MediaItem>? = withContext(Dispatchers.IO) {
        runCatching {
            val o = JSONObject(String(file(ctx).readFully(), Charsets.UTF_8))
            if (o.getInt("v") != VERSION) return@runCatching null
            val a = o.getJSONArray("items")
            (0 until a.length()).map { decode(a.getJSONObject(it)) }
        }.getOrNull()
    }

    suspend fun write(ctx: Context, items: List<MediaItem>) = withContext(Dispatchers.IO) {
        if (com.ribin.lumentv.demo.DemoMode.active) return@withContext // never persist made-up titles
        val f = file(ctx)
        val out = runCatching { f.startWrite() }.getOrNull() ?: return@withContext
        runCatching {
            val json = JSONObject().put("v", VERSION).put("items", JSONArray().also { a -> items.forEach { a.put(encode(it)) } })
            out.write(json.toString().toByteArray(Charsets.UTF_8))
            f.finishWrite(out)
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
        put("headers", JSONObject(m.posterHeaders))
        put("origin", m.origin.name)
        m.serverId?.let { put("server", it) }
        m.positionMs?.let { put("pos", it) }
        put("ids", JSONArray(m.providerIds.toList()))
        put("played", m.lastPlayedMs)
        put("alts", JSONArray().also { a -> m.alternatives.forEach { a.put(encode(it)) } })
        put("new", m.isNew); put("added", m.addedAtMs); put("watched", m.watched)
        put("hide", m.hideKey)
    }

    private fun decode(o: JSONObject): MediaItem {
        fun str(k: String): String? = if (o.has(k) && !o.isNull(k)) o.getString(k) else null
        val headers = o.getJSONObject("headers").let { h -> h.keys().asSequence().associateWith { h.getString(it) } }
        val ids = o.getJSONArray("ids").let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }
        val alts = o.getJSONArray("alts").let { a -> (0 until a.length()).map { decode(a.getJSONObject(it)) } }
        return MediaItem(
            id = o.getString("id"), title = o.getString("title"), subtitle = o.getString("sub"),
            year = str("year"), posterUrl = str("poster"), backdropUrl = str("backdrop"),
            progress = o.getDouble("progress").toFloat(), color = Color(o.getInt("color")),
            source = o.getString("source"), launchPackage = str("pkg"),
            deepLink = str("deep"), launchIntentUri = str("intent"),
            aspectRatio = o.getDouble("aspect").toFloat(), isEpisode = o.getBoolean("episode"),
            posterHeaders = headers, origin = Origin.valueOf(o.getString("origin")),
            serverId = str("server"), positionMs = if (o.has("pos")) o.getLong("pos") else null,
            providerIds = ids, lastPlayedMs = o.getLong("played"), alternatives = alts,
            isNew = o.getBoolean("new"), addedAtMs = o.getLong("added"), watched = o.getBoolean("watched"),
            hideKey = o.getString("hide"),
        )
    }
}
