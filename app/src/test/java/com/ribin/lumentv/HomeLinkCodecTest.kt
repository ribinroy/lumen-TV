package com.ribin.lumentv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLinkCodecTest {
    private val servers = mapOf(
        "plex" to ServerAccess("http://192.168.0.10:32400", "X-Plex-Token" to "ptok"),
        "jellyfin" to ServerAccess("http://192.168.0.20:8096", "X-Emby-Token" to "jtok"),
    )

    private val payload = """
        {"v":1,"loadedAt":99,
         "continue":[{"kind":"plex","serverId":"machine1","id":"101","type":"episode","title":"The Show",
            "subtitle":"Pilot · S1E2","progress":0.25,"positionMs":250000,"played":false,"lastPlayedAt":5,
            "backdrop":"http://192.168.0.10:32400/photo/:/transcode?url=/art/1","poster":"https://evil.example/p.jpg",
            "ids":["imdb:tt123"],"alsoOn":[{"kind":"jellyfin","serverId":"jf1","id":"abc","positionMs":100000},
                                           {"kind":"emby","serverId":"em1","id":"x","positionMs":0}]}],
         "recent":[{"kind":"jellyfin","serverId":"jf1","id":"m1","type":"movie","title":"Film","subtitle":"movie",
            "year":2026,"progress":0.0,"positionMs":0,"played":false,"addedAt":42,"ids":[],"alsoOn":[]},
                   {"kind":"emby","serverId":"em1","id":"m2","type":"movie","title":"Elsewhere","progress":0.0,"positionMs":0}]}
    """.trimIndent()

    @Test fun mapsLumenPlaysCardsKeepingOrderProgressAndCopies() {
        val home = HomeLinkCodec.decode(payload, servers)!!
        assertEquals(99L, home.loadedAtMs)
        val ep = home.continueWatching.single()
        assertEquals(Origin.PLEX, ep.origin)
        assertEquals("The Show", ep.title)
        assertEquals("Pilot · S1E2", ep.subtitle)
        assertTrue(ep.isEpisode)
        assertEquals(0.25f, ep.progress, 1e-6f)
        // the hide key follows the real progress (not the 0 the card was first built with)
        assertEquals("PLEX:101@250", ep.hideKey)
        assertEquals(250_000L, ep.positionMs)
        assertEquals(setOf("imdb:tt123"), ep.providerIds)
        assertEquals("plex://server://machine1/com.plexapp.plugins.library/library/metadata/101?viewOffset=250000", ep.deepLink)
        // the Emby copy is dropped: Emby isn't active in LumenTV
        assertEquals(listOf(Origin.JELLYFIN), ep.alternatives.map { it.origin })
        assertEquals("The Show", ep.alternatives.single().title)
    }

    @Test fun tokenOnlyGoesWithArtFromThatSameServer() {
        val ep = HomeLinkCodec.decode(payload, servers)!!.continueWatching.single()
        assertEquals("http://192.168.0.10:32400/photo/:/transcode?url=/art/1", ep.backdropUrl)
        // the poster points at another host: dropped, the backdrop stands in
        assertEquals(ep.backdropUrl, ep.posterUrl)
        assertEquals(mapOf("X-Plex-Token" to "ptok"), ep.posterHeaders)
        assertFalse(HomeLinkCodec.sameServer("http://192.168.0.10:8080/x", "http://192.168.0.10:32400"))
        assertFalse(HomeLinkCodec.sameServer("https://192.168.0.10:32400/x", "http://192.168.0.10:32400"))
        assertTrue(HomeLinkCodec.sameServer("https://h.example/x", "https://H.example:443"))
    }

    @Test fun titlesFromServersNotActiveHereAreDropped() {
        val recent = HomeLinkCodec.decode(payload, servers)!!.recentlyAdded
        assertEquals(listOf("Film"), recent.map { it.title })
        assertEquals(42L, recent.single().addedAtMs)
        assertEquals("2026", recent.single().year)
    }

    @Test fun rejectsOtherVersionsAndGarbage() {
        assertNull(HomeLinkCodec.decode("""{"v":2,"continue":[]}""", servers))
        assertNull(HomeLinkCodec.decode("not json", servers))
        assertNull(HomeLinkCodec.decode(null, servers))
    }

    @Test fun rejectsUnsafeIds() {
        val bad = payload.replace("\"id\":\"101\"", "\"id\":\"../../x\"")
        assertTrue(HomeLinkCodec.decode(bad, servers)!!.continueWatching.isEmpty())
    }
}
