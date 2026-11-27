package com.ribin.lumentv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads Android TV's system **Watch Next** list — the cross-app "Continue Watching"
 * that apps like YouTube, Netflix, Plex, Jellyfin publish for the account already
 * signed in *inside* each app. No login, no setup; this is how Projectivy surfaces
 * content.
 *
 * We query the TvProvider directly through [Context.getContentResolver] instead of
 * pulling in `androidx.tvprovider` — the column-name strings below are the stable,
 * public `TvContract.WatchNextPrograms` API, and skipping the dependency keeps the
 * APK small for the low-RAM 32-bit stick.
 *
 * Requires `com.android.providers.tv.permission.READ_EPG_DATA` (protectionLevel
 * normal → auto-granted to a sideloaded app). Fails soft: any exception → empty list.
 */
object WatchNextClient {
    private const val TAG = "WatchNextClient"
    private const val MAX_ROWS = 20

    private val WATCH_NEXT_URI: Uri = Uri.parse("content://android.media.tv/watch_next_program")

    // Public TvContract.WatchNextPrograms / BaseTvColumns column names (stable API).
    private const val COL_ID = "_id"
    private const val COL_TITLE = "title"
    private const val COL_EPISODE_TITLE = "episode_title"
    private const val COL_SEASON_DISPLAY = "season_display_number"
    private const val COL_SEASON_NUMBER = "season_number"
    private const val COL_EPISODE_DISPLAY = "episode_display_number"
    private const val COL_EPISODE_NUMBER = "episode_number"
    private const val COL_TYPE = "type"
    private const val COL_POSTER_ART_URI = "poster_art_uri"
    private const val COL_LAST_POSITION = "last_playback_position_millis"
    private const val COL_DURATION = "duration_millis"
    private const val COL_INTENT_URI = "intent_uri"
    private const val COL_LAST_ENGAGEMENT = "last_engagement_time_utc_millis"
    private const val COL_ASPECT = "poster_art_aspect_ratio"
    // Stamped by the TvProvider with the calling app's package on insert — can't be
    // spoofed by the row's author, unlike the package inside intent_uri.
    private const val COL_PACKAGE_NAME = "package_name"

    // TvContract.WatchNextPrograms TYPE_* values we care about for the subtitle.
    private const val TYPE_MOVIE = 0
    private const val TYPE_TV_SEASON = 2
    private const val TYPE_TV_SERIES = 3
    private const val TYPE_TV_EPISODE = 4

    private val PROJECTION = arrayOf(
        COL_ID, COL_TITLE, COL_EPISODE_TITLE, COL_SEASON_DISPLAY, COL_SEASON_NUMBER,
        COL_EPISODE_DISPLAY, COL_EPISODE_NUMBER, COL_TYPE, COL_POSTER_ART_URI,
        COL_LAST_POSITION, COL_DURATION, COL_INTENT_URI, COL_LAST_ENGAGEMENT, COL_ASPECT,
        COL_PACKAGE_NAME,
    )

    // TvContract poster_art_aspect_ratio enum -> width/height. Unknown -> landscape
    // 16:9, the common case for TV Watch Next art (refined from the real bitmap later).
    private fun aspectOf(enum: Int, type: Int): Float = when (enum) {
        0 -> 16f / 9f   // ASPECT_RATIO_16_9
        1 -> 3f / 2f    // ASPECT_RATIO_3_2
        2 -> 4f / 3f    // ASPECT_RATIO_4_3
        3 -> 1f         // ASPECT_RATIO_1_1
        4 -> 2f / 3f    // ASPECT_RATIO_2_3
        5 -> 1f / 1.441f // ASPECT_RATIO_MOVIE_POSTER
        else -> if (type == TYPE_MOVIE) 2f / 3f else 16f / 9f
    }

    private val FALLBACK_COLORS = listOf(
        Color(0xFF2F6FB0), Color(0xFF8A6D2F), Color(0xFF3A5A7A), Color(0xFF4A5566),
        Color(0xFF128677), Color(0xFFB4702E), Color(0xFF8C2F2F), Color(0xFF5B4B86),
    )

    /** Query Watch Next, newest engagement first, capped to [MAX_ROWS]. */
    suspend fun load(context: Context): List<MediaItem> = withContext(Dispatchers.IO) {
        try {
            val pm = context.packageManager
            val items = ArrayList<MediaItem>(MAX_ROWS)
            context.contentResolver.query(
                WATCH_NEXT_URI,
                PROJECTION,
                /* selection = */ null,
                /* selectionArgs = */ null,
                /* sortOrder = */ "$COL_LAST_ENGAGEMENT DESC",
            )?.use { c ->
                val iId = c.getColumnIndex(COL_ID)
                val iTitle = c.getColumnIndex(COL_TITLE)
                val iEpTitle = c.getColumnIndex(COL_EPISODE_TITLE)
                val iSeasonDisp = c.getColumnIndex(COL_SEASON_DISPLAY)
                val iSeasonNum = c.getColumnIndex(COL_SEASON_NUMBER)
                val iEpDisp = c.getColumnIndex(COL_EPISODE_DISPLAY)
                val iEpNum = c.getColumnIndex(COL_EPISODE_NUMBER)
                val iType = c.getColumnIndex(COL_TYPE)
                val iPoster = c.getColumnIndex(COL_POSTER_ART_URI)
                val iPos = c.getColumnIndex(COL_LAST_POSITION)
                val iDur = c.getColumnIndex(COL_DURATION)
                val iIntent = c.getColumnIndex(COL_INTENT_URI)
                val iAspect = c.getColumnIndex(COL_ASPECT)
                val iOwner = c.getColumnIndex(COL_PACKAGE_NAME)
                val iEngaged = c.getColumnIndex(COL_LAST_ENGAGEMENT)

                while (c.moveToNext() && items.size < MAX_ROWS) {
                    val title = iTitle.takeIf { it >= 0 }?.let { c.getString(it) }?.trim()
                    if (title.isNullOrEmpty()) continue
                    val intentUri = iIntent.takeIf { it >= 0 }?.let { c.getString(it) }?.trim()

                    val durMs = iDur.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) } ?: 0L
                    val posMs = iPos.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) } ?: 0L
                    val progress = if (durMs > 0L) {
                        (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f)
                    } else 0f

                    val type = iType.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) } ?: -1
                    val seasonStr = iSeasonDisp.takeIf { it >= 0 }?.let { c.getString(it) }
                        ?: iSeasonNum.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it).toString() }
                    val episodeStr = iEpDisp.takeIf { it >= 0 }?.let { c.getString(it) }
                        ?: iEpNum.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it).toString() }
                    val episodeTitle = iEpTitle.takeIf { it >= 0 }?.let { c.getString(it) }?.trim()

                    // Owning app = the system-stamped package_name of the row (NOT whatever
                    // package the row's intent_uri claims — that is attacker-controlled).
                    val pkg = iOwner.takeIf { it >= 0 }?.let { c.getString(it) }?.trim()
                        ?.takeIf { it.isNotEmpty() && it != context.packageName }
                    if (pkg == null) continue
                    val sourceLabel = pkg?.let { p ->
                        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }
                            .getOrDefault(p)
                    } ?: "TV"

                    val subtitle = buildSubtitle(type, seasonStr, episodeStr, episodeTitle, sourceLabel)
                    val poster = iPoster.takeIf { it >= 0 }?.let { c.getString(it) }
                        ?.takeIf { it.isNotBlank() && isSafePoster(pm, it, pkg) }
                    val rowId = iId.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) } ?: items.size.toLong()
                    val aspectEnum = iAspect.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getInt(it) } ?: -1

                    items += MediaItem(
                        id = "wn_$rowId",
                        title = title,
                        subtitle = subtitle,
                        year = null,
                        posterUrl = poster,
                        backdropUrl = poster,
                        progress = progress,
                        color = FALLBACK_COLORS[items.size % FALLBACK_COLORS.size],
                        source = sourceLabel,
                        launchPackage = pkg,
                        deepLink = null,
                        launchIntentUri = intentUri,
                        aspectRatio = aspectOf(aspectEnum, type),
                        isEpisode = type == TYPE_TV_EPISODE || (!seasonStr.isNullOrBlank() && !episodeStr.isNullOrBlank()),
                        origin = Origin.WATCH_NEXT,
                        // Row belongs to another app, so "remove" only hides it locally. The key
                        // includes the engagement time: watching it again brings it back.
                        hideKey = "wn|$pkg|$title|" +
                            (iEngaged.takeIf { it >= 0 && !c.isNull(it) }?.let { c.getLong(it) } ?: 0L),
                    )
                }
            }
            items
        } catch (t: Throwable) {
            Log.w(TAG, "Watch Next query failed", t)
            emptyList()
        }
    }

    /**
     * Poster URIs come from other apps: only load http(s), or content:// /
     * android.resource:// that belong to the row's owning package (so a row can't make
     * us read another app's provider or files).
     */
    private fun isSafePoster(pm: android.content.pm.PackageManager, uri: String, owner: String): Boolean {
        val u = runCatching { Uri.parse(uri) }.getOrNull() ?: return false
        return when (u.scheme?.lowercase()) {
            "http", "https" -> true
            "content" -> u.authority?.let { auth ->
                runCatching { pm.resolveContentProvider(auth, 0)?.packageName }.getOrNull() == owner
            } ?: false
            "android.resource" -> u.authority == owner
            else -> false
        }
    }

    /**
     * Turn a Watch Next row's intent_uri into an intent that is safe to start:
     * no selector, no URI-permission grant flags, and it must resolve to an activity of
     * the row's [owner] package (never LumenTV itself). Returns null if it doesn't —
     * callers then fall back to the owner app's normal launch intent.
     */
    fun safeIntent(context: Context, intentUri: String?, owner: String?): Intent? {
        if (intentUri.isNullOrBlank() || owner.isNullOrBlank() || owner == context.packageName) return null
        val intent = runCatching { Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return null
        intent.selector = null
        intent.clipData = null
        intent.flags = intent.flags and (
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            ).inv()
        // An explicit target must already be the owner; an implicit one is pinned to it.
        intent.component?.let { if (it.packageName != owner) return null }
        intent.`package`?.let { if (it != owner) return null }
        if (intent.component == null) intent.setPackage(owner)
        val resolved = runCatching { context.packageManager.resolveActivity(intent, 0) }.getOrNull()
            ?: return null
        if (resolved.activityInfo?.packageName != owner) return null
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return intent
    }

    private fun buildSubtitle(
        type: Int,
        season: String?,
        episode: String?,
        episodeTitle: String?,
        sourceLabel: String,
    ): String = when {
        // Series/episode: "{Episode Name} · S1E10" (or "S1E10", or just the episode name).
        !season.isNullOrBlank() && !episode.isNullOrBlank() -> {
            val marker = "S${season}E${episode}"
            if (!episodeTitle.isNullOrBlank()) "$episodeTitle · $marker" else marker
        }
        !episodeTitle.isNullOrBlank() -> episodeTitle
        !episode.isNullOrBlank() -> "E$episode"
        type == TYPE_MOVIE -> "Movie"
        else -> sourceLabel
    }
}
