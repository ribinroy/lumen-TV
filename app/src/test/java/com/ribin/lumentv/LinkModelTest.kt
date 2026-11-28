package com.ribin.lumentv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkModelTest {
    private val playPin = LinkContract.LUMENPLAY_CERT_SHA256.single()
    private val tvCert = "24d76e9e1e78ae692fc8ea23f00a1ccff66f20cc15c3d713898a17c60940489f"

    private fun trusted(pkgs: List<String>, certs: List<String>) =
        LinkTrust.isTrusted(pkgs, certs, LinkContract.LUMENPLAY_PACKAGE, LinkContract.LUMENPLAY_CERT_SHA256)

    // --- provider verification ---------------------------------------------------------

    @Test fun lumenPlayWithPinnedCertIsTrusted() {
        assertTrue(trusted(listOf("com.ribin.lumenplay"), listOf(playPin)))
        assertTrue(trusted(listOf("com.ribin.lumenplay"), listOf(playPin.uppercase().chunked(2).joinToString(":"))))
    }

    @Test fun impostorsAreRejected() {
        assertFalse(trusted(listOf("com.ribin.lumenplay"), listOf(tvCert))) // right name, wrong key
        assertFalse(trusted(listOf("com.evil"), listOf(playPin)))            // right key, wrong name
        assertFalse(trusted(listOf("com.ribin.lumenplay"), emptyList()))
        assertFalse(trusted(listOf("com.ribin.lumenplay"), listOf(playPin, tvCert)))
        assertFalse(trusted(listOf("com.ribin.lumenplay", "x"), listOf(playPin)))
        assertFalse(LinkTrust.isTrusted(listOf("a"), listOf("x"), "a", setOf("x")))
    }

    // --- payload parsing ---------------------------------------------------------------

    private val payload = """
        {"v":1,"servers":[
          {"kind":"plex","baseUrl":"http://192.168.0.10:32400/","serverId":"m1","serverName":"Home",
           "userName":"ribin","userAvatarUrl":"https://plex.tv/a","token":"plex-secret"},
          {"kind":"jellyfin","baseUrl":"http://nas:8096","serverId":"s1","serverName":"NAS",
           "userName":"ribin","token":"jf-secret","userId":"u1","deviceId":"lumenplay-1","new":1}
        ]}
    """.trimIndent()

    @Test fun decodesBothKinds() {
        val s = LinkPayload.decode(payload)
        assertEquals("http://192.168.0.10:32400", s.plex!!.baseUrl)
        assertEquals("plex-secret", s.plex!!.token)
        assertEquals("Home", s.plex!!.serverName)
        assertEquals("u1", s.jellyfin!!.userId)
        assertEquals("lumenplay-1", s.jellyfin!!.deviceId)
    }

    @Test fun dropsInvalidEntries() {
        val s = LinkPayload.decode(
            """{"servers":[{"kind":"plex","baseUrl":"file:///x","token":"t"},
               {"kind":"jellyfin","baseUrl":"http://b","token":"t"},
               {"kind":"plex","baseUrl":"http://ok"}]}""",
        )
        assertNull(s.plex)
        assertNull(s.jellyfin)
        assertEquals(LinkedServers(), LinkPayload.decode(null))
        assertEquals(LinkedServers(), LinkPayload.decode("garbage"))
    }

    @Test fun toStringHidesTokens() {
        val s = LinkPayload.decode(payload)
        assertFalse(s.toString().contains("secret"))
    }

    // --- import planning ---------------------------------------------------------------

    @Test fun fillsOnlyMissingKinds() {
        val offered = LinkPayload.decode(payload)
        val plan = planImport(LocalServer.OWN, LocalServer.NONE, offered, refreshLinked = false)
        assertNull(plan.plex)
        assertEquals("u1", plan.jellyfin?.userId)
    }

    @Test fun neverOverwritesOwnSetup() {
        val offered = LinkPayload.decode(payload)
        assertTrue(planImport(LocalServer.OWN, LocalServer.OWN, offered, refreshLinked = true).isEmpty)
    }

    @Test fun refreshUpdatesLinkedCopiesOnlyWhenAsked() {
        val offered = LinkPayload.decode(payload)
        assertTrue(planImport(LocalServer.LINKED, LocalServer.LINKED, offered, refreshLinked = false).isEmpty)
        val plan = planImport(LocalServer.LINKED, LocalServer.OWN, offered, refreshLinked = true)
        assertEquals("plex-secret", plan.plex?.token)
        assertNull(plan.jellyfin)
    }

    @Test fun signedOutInLumenPlayKeepsLocalCopy() {
        // LumenPlay offers nothing -> nothing to do (the linked copy is kept, not cleared)
        assertTrue(planImport(LocalServer.LINKED, LocalServer.LINKED, LinkedServers(), refreshLinked = true).isEmpty)
    }

    @Test fun jellyfinHeaderCarriesDeviceIdSafely() {
        assertTrue(jellyfinAuthHeader("lumenplay-1").contains("DeviceId=\"lumenplay-1\""))
        val evil = jellyfinAuthHeader("x\", Token=\"t")
        assertFalse(evil.contains("Token=\""))
        assertTrue(jellyfinAuthHeader(" ").contains("DeviceId=\"lumentv\""))
    }

    // --- lumenplay:// links for cards ---------------------------------------------------

    @Test fun buildsPlexAndJellyfinLinks() {
        assertEquals(
            "lumenplay://play?server=plex:abc123&id=4567&pos=60000",
            lumenPlayLink("plex", "abc123", "4567", 60000L),
        )
        val jf = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        assertEquals("lumenplay://play?server=jellyfin:srv1&id=$jf", lumenPlayLink("jellyfin", "srv1", jf, null))
    }

    @Test fun refusesUnaddressableItems() {
        assertNull(lumenPlayLink("plex", null, "1", null))                  // server id unknown
        assertNull(lumenPlayLink("plex", "a/b", "1", null))
        assertNull(lumenPlayLink("plex", "abc", "/library/metadata/1", null))
        assertNull(lumenPlayLink("jellyfin", "abc", "123", null))
        assertNull(lumenPlayLink("watchnext", "abc", "1", null))
        // out-of-range positions are dropped, not sent
        assertEquals("lumenplay://play?server=plex:a&id=1", lumenPlayLink("plex", "a", "1", -5L))
        assertEquals("lumenplay://play?server=plex:a&id=1", lumenPlayLink("plex", "a", "1", 0L))
    }

    // --- Emby (imported from LumenPlay, Jellyfin API) ------------------------------------

    @Test fun decodesEmbyAlongsideTheOthers() {
        val payload = """{"v":1,"servers":[
            {"kind":"plex","baseUrl":"http://192.168.0.2:32400","serverId":"m","serverName":"Den","userName":"R","token":"P"},
            {"kind":"jellyfin","baseUrl":"http://192.168.0.2:8096","serverId":"j","serverName":"Thia","userName":"T","token":"J","userId":"uj","deviceId":"lumenplay-1"},
            {"kind":"emby","baseUrl":"http://192.168.0.3:8096/","serverId":"e","serverName":"Attic","userName":"A","token":"E","userId":"ue","deviceId":"lumenplay-1"}
        ]}"""
        val s = LinkPayload.decode(payload)
        assertEquals("http://192.168.0.3:8096", s.emby?.baseUrl)
        assertEquals("ue", s.emby?.userId)
        assertEquals("lumenplay-1", s.emby?.deviceId)
        assertEquals("Attic", s.emby?.serverName)
        assertEquals("uj", s.jellyfin?.userId) // Jellyfin unaffected
        // an Emby entry without a user id is dropped (its token is bound to that user)
        assertNull(LinkPayload.decode("""{"servers":[{"kind":"emby","baseUrl":"http://h:8096","token":"E"}]}""").emby)
    }

    @Test fun importsEmbyLikeTheOtherKinds() {
        val offered = LinkPayload.decode("""{"servers":[{"kind":"emby","baseUrl":"http://h:8096","token":"E","userId":"u"}]}""")
        // missing here → imported; own / linked copies follow the same rules as Jellyfin
        assertEquals("E", planImport(LocalServer.OWN, LocalServer.OWN, offered, false, LocalServer.NONE).emby?.token)
        assertNull(planImport(LocalServer.OWN, LocalServer.OWN, offered, true, LocalServer.OWN).emby)
        assertNull(planImport(LocalServer.OWN, LocalServer.OWN, offered, false, LocalServer.LINKED).emby)
        assertEquals("E", planImport(LocalServer.OWN, LocalServer.OWN, offered, true, LocalServer.LINKED).emby?.token)
        assertTrue(planImport(LocalServer.OWN, LocalServer.OWN, LinkedServers(), false, LocalServer.NONE).isEmpty)
    }

    @Test fun embyCardLinksUseNumericIds() {
        assertEquals("lumenplay://play?server=emby:abc123&id=4567&pos=60000", lumenPlayLink("emby", "abc123", "4567", 60_000))
        assertNull(lumenPlayLink("emby", "abc123", "0123456789abcdef0123456789abcdef", null)) // not an Emby id
        assertNull(lumenPlayLink("kodi", "abc123", "1", null))
    }
}
