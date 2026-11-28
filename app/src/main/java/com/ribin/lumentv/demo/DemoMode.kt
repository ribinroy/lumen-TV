package com.ribin.lumentv.demo

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.graphics.Color
import com.ribin.lumentv.BuildConfig
import com.ribin.lumentv.LinkContract
import com.ribin.lumentv.LumenConfig
import com.ribin.lumentv.MediaItem
import com.ribin.lumentv.Origin

/**
 * DEBUG-ONLY demo mode, for README screenshots without real titles, artwork or server
 * details. Release builds compile [BuildConfig.DEMO_MODE] = false, so it can't start there.
 *
 *     adb shell am start -S -n com.ribin.lumentv/.MainActivity --ez demo true
 *
 * For the life of the process, Continue Watching shows made-up titles with on-device
 * generated artwork ([DemoArt]) and Settings shows fake server labels. Nothing is read from
 * or written to the stored servers, and no LumenPlay link sync runs. Back to normal with
 * `am force-stop com.ribin.lumentv` (then Home).
 */
object DemoMode {
    @Volatile var active = false
        private set

    const val HOST = "media.local"

    fun startIfRequested(intent: Intent?) {
        if (!BuildConfig.DEMO_MODE || active) return
        if (intent?.getBooleanExtra("demo", false) == true) active = true
    }

    /** Fake servers, "linked from LumenPlay" (tokens are placeholders; nothing is fetched). */
    val config = LumenConfig(
        jellyfinUrl = "http://$HOST:8096", jellyfinUser = "Alex", jellyfinToken = "demo", jellyfinUserId = "demo-user",
        plexUrl = "http://$HOST:32400", plexToken = "demo",
        plexSource = LinkContract.SOURCE_LUMENPLAY, jellyfinSource = LinkContract.SOURCE_LUMENPLAY,
        plexServerName = "Home Server", jellyfinServerName = "Media Room",
    )

    private const val PLEX_APP = "com.plexapp.android"
    private const val JELLYFIN_APP = "org.jellyfin.androidtv"

    private fun art(kind: String, slug: String, title: String, year: Int?) =
        "http://$HOST/demo/$kind/$slug?t=${Uri.encode(title)}" + (year?.let { "&y=$it" } ?: "")

    private class Entry(
        val slug: String, val title: String, val year: Int, val kind: String, val subtitle: String,
        val progress: Float, val plex: Boolean, val episode: Boolean = false, val se: String = "", val color: Long,
        /** Shown as recently added (leads Home with a New tag, no progress). */
        val new: Boolean = false,
    )

    // the same invented titles as LumenPlay's demo library
    private val ENTRIES = listOf(
        Entry("glass-orchard", "The Glass Orchard", 2024, "poster", "movie", 0f, true, color = 0xFF13505B, new = true),
        Entry("northern-static", "Northern Static", 2022, "backdrop", "Undertow · S2E4", 0f, true, episode = true, se = "2-4", color = 0xFF3B1E54, new = true),
        Entry("paper-lanterns", "Paper Lanterns", 2022, "backdrop", "movie", 0.22f, false, color = 0xFF5C3A12),
        Entry("harbor-line", "The Harbor Line", 2021, "backdrop", "Second Tide · S3E2", 0.62f, true, episode = true, se = "3-2", color = 0xFF0E3B5C),
        Entry("midnight-atlas", "Midnight Atlas", 2023, "poster", "movie", 0.71f, false, color = 0xFF2B0F4C),
        Entry("fable-and-fern", "Fable & Fern", 2023, "backdrop", "Paper Walls · S1E5", 0.4f, false, episode = true, se = "1-5", color = 0xFF24453A),
        Entry("quiet-meridian", "The Quiet Meridian", 2025, "backdrop", "movie", 0.55f, true, color = 0xFF0F4C4C),
        Entry("small-hours", "A Map of Small Hours", 2023, "poster", "movie", 0.18f, true, color = 0xFF3D2418),
    )

    fun items(): List<MediaItem> = ENTRIES.mapIndexed { i, e ->
        MediaItem(
            id = "demo-$i",
            title = e.title,
            subtitle = e.subtitle,
            year = if (e.episode) null else e.year.toString(),
            posterUrl = if (e.episode) art("still", "${e.slug}-${e.se}", e.title, e.year) else art(e.kind, e.slug, e.title, e.year),
            backdropUrl = art("backdrop", e.slug, e.title, e.year),
            progress = e.progress,
            color = Color(e.color),
            source = if (e.plex) "Plex" else "Jellyfin",
            launchPackage = if (e.plex) PLEX_APP else JELLYFIN_APP,
            aspectRatio = if (e.kind == "poster") 2f / 3f else 16f / 9f,
            isEpisode = e.episode,
            origin = if (e.plex) Origin.PLEX else Origin.JELLYFIN,
            serverId = if (e.plex) "demo-plex" else "demo-jellyfin",
            isNew = e.new,
        )
    }

    /** Settings → Connections line with the fake servers' names. */
    const val SERVERS_SUMMARY = "Connected: Plex (Home Server) · Jellyfin (Media Room)"
}
