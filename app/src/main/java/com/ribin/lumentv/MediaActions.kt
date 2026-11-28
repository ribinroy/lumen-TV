package com.ribin.lumentv

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Long-press card actions that change server state: mark watched / remove from
 * Continue Watching. Plex + Jellyfin go through their APIs; Watch Next rows belong to
 * other apps, so they can only be hidden locally (UiPrefs).
 */
object MediaActions {
    private const val TAG = "MediaActions"
    private val http = Http.client
    private val EMPTY = ByteArray(0).toRequestBody(null)

    fun canMarkWatched(item: MediaItem) = item.origin == Origin.PLEX || item.origin == Origin.JELLYFIN || item.origin == Origin.EMBY

    /** Mark the item as played on its server. True on success. */
    /** Mark watched on every server the card stands for (a merged card has two copies). */
    suspend fun markWatched(context: Context, item: MediaItem): Boolean =
        item.allCopies.map { markWatchedOne(context, it) }.any { it }

    private suspend fun markWatchedOne(context: Context, item: MediaItem): Boolean = withContext(Dispatchers.IO) {
        val c = SettingsStore.read(context)
        runCatching {
            when (item.origin) {
                Origin.PLEX -> {
                    val url = c.plexUrl.trimUrl().toHttpUrlOrNull()!!.newBuilder()
                        .addPathSegments(":/scrobble")
                        .addQueryParameter("key", item.id)
                        .addQueryParameter("identifier", "com.plexapp.plugins.library")
                        .build()
                    call(Request.Builder().url(url).header("X-Plex-Token", c.plexToken).get().build())
                }
                Origin.JELLYFIN, Origin.EMBY -> {
                    val a = JfAccount.of(c, item.origin)
                    // 10.9+ route first, then the legacy /Users/{id}/PlayedItems route (Emby's).
                    call(jf(a, "${a.base}/UserItems/${seg(item.id)}/Played?userId=${seg(a.userId)}").post(EMPTY).build()) ||
                        call(jf(a, "${a.base}/Users/${seg(a.userId)}/PlayedItems/${seg(item.id)}").post(EMPTY).build())
                }
                else -> false
            }
        }.getOrElse { Log.w(TAG, "markWatched failed", it); false }
    }

    /**
     * Remove from Continue Watching. Server-side where the API supports it; otherwise
     * (and always for Watch Next) hide it locally. True if it's gone from the rail.
     */
    suspend fun remove(context: Context, item: MediaItem): Boolean {
        // a New card isn't in anyone's Continue Watching: just hide it here
        if (item.isNew) { item.allCopies.forEach { UiPrefs.hideWatchNext(context, it.hideKey) }; return true }
        item.alternatives.forEach { removeOne(context, it) }
        return removeOne(context, item)
    }

    private suspend fun removeOne(context: Context, item: MediaItem): Boolean {
        val server = withContext(Dispatchers.IO) {
            val c = SettingsStore.read(context)
            runCatching {
                when (item.origin) {
                    Origin.PLEX -> {
                        val url = c.plexUrl.trimUrl().toHttpUrlOrNull()!!.newBuilder()
                            .addPathSegments("actions/removeFromContinueWatching")
                            .addQueryParameter("ratingKey", item.id)
                            .build()
                        call(Request.Builder().url(url).header("X-Plex-Token", c.plexToken).put(EMPTY).build())
                    }
                    Origin.JELLYFIN, Origin.EMBY -> {
                        val a = JfAccount.of(c, item.origin)
                        val uid = seg(a.userId)
                        val id = seg(item.id)
                        call(jf(a, "${a.base}/UserItems/$id/HideFromResume?userId=$uid&hide=true").post(EMPTY).build()) ||
                            call(jf(a, "${a.base}/Users/$uid/Items/$id/HideFromResume?hide=true").post(EMPTY).build())
                    }
                    else -> false
                }
            }.getOrElse { Log.w(TAG, "remove failed", it); false }
        }
        // Always also hide locally: immediate, works for Watch Next (other apps' rows),
        // for servers without the endpoint, and for Plex versions whose /library/onDeck
        // ignores removeFromContinueWatching. The key includes progress, so it reappears
        // once the title is played further.
        if (!server && item.origin != Origin.WATCH_NEXT) Log.i(TAG, "server remove unavailable; hiding locally")
        UiPrefs.hideWatchNext(context, item.hideKey)
        return true
    }

    /** A Jellyfin-API account: the Jellyfin server, or Emby (same routes, its own sign-in). */
    private class JfAccount(val base: String, val userId: String, val token: String, val deviceId: String) {
        companion object {
            fun of(c: LumenConfig, origin: Origin) =
                if (origin == Origin.EMBY) JfAccount(c.embyUrl.trimUrl(), c.embyUserId, c.embyToken, c.embyDeviceId)
                else JfAccount(c.jellyfinUrl.trimUrl(), c.jellyfinUserId, c.jellyfinToken, c.jellyfinDeviceId)
        }
    }

    private fun jf(a: JfAccount, url: String) = Request.Builder().url(url)
        .header("X-Emby-Token", a.token)
        .header("X-Emby-Authorization", jellyfinAuthHeader(a.deviceId))

    private fun seg(s: String) = android.net.Uri.encode(s)

    private fun call(req: Request): Boolean = runCatching {
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) Log.w(TAG, "${req.method} ${req.url.encodedPath} -> HTTP ${resp.code}")
            resp.isSuccessful
        }
    }.getOrDefault(false)
}
