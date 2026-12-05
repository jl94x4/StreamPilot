package com.servermanagerportal.mediaplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure parts of the native launch: the first-start query, the timeline credentials and the stream headers. */
class PlayerLauncherTest {
    private val src = "https://pms.test:32400/library/parts/1/2/file.mkv?X-Plex-Token=TOK%2B1&X-Plex-Client-Identifier=cid-9"

    @Test fun firstStartQueryHasFlagsAndOnlyAsksForAnOffsetWhenGiven() {
        val resume = PlayerLauncher.playQuery("srv", null, null).split('&')
        assertTrue(resume.contains("client=android") && resume.contains("server=srv") && resume.none { it.startsWith("offsetMs") })
        assertTrue(PlayerLauncher.playQuery(null, 5000, "s1").split('&').containsAll(listOf("offsetMs=5000", "sessionId=s1")))
    }

    @Test fun timelineComesFromTheDirectUrl() {
        val t = PlayerLauncher.timeline(src, "fallback", "dflt")!!
        assertEquals("https://pms.test:32400", t.getString("origin"))
        assertEquals("TOK+1", t.getString("token")); assertEquals("cid-9", t.getString("clientId")); assertEquals("fallback", t.getString("sessionId"))
        assertNull(PlayerLauncher.timeline("https://portal.test/api/media-player/stream?x=1", "s", "c"))
        assertNull(PlayerLauncher.timeline("https://pms.test/x?foo=1", "s", "c"))
    }

    @Test fun headersCarryTheToken() {
        val h = PlayerLauncher.headers(src, "cid")
        assertEquals("TOK+1", h.getString("X-Plex-Token")); assertEquals("cid", h.getString("X-Plex-Client-Identifier"))
        assertNotNull(h.optString("X-Plex-Product"))
    }
}
