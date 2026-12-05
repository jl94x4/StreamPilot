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

    @Test fun resumeIsOfferedOnlyForAStartedUnfinishedTitle() {
        val hour = 3_600_000L
        assertTrue(PlayerLauncher.shouldOfferResume(600_000, hour, false))
        assertTrue(!PlayerLauncher.shouldOfferResume(4_000, hour, false))
        assertTrue(!PlayerLauncher.shouldOfferResume(600_000, hour, true))
        assertTrue(!PlayerLauncher.shouldOfferResume((hour * 0.95).toLong(), hour, false))
        assertTrue(!PlayerLauncher.shouldOfferResume(hour - 10_000, hour, false))
        assertEquals("5:07", PlayerLauncher.clock(307_000)); assertEquals("1:05:07", PlayerLauncher.clock(3_907_000))
    }

    private val photo = "http://s.test:32400/photo/:/transcode?width=300&height=450&minSize=1&upscale=0&quality=90&url=%2Flibrary%2Fmetadata%2F5%2Fthumb%2F1&X-Plex-Token=T"

    @Test fun pictureSizesAreSetOnPhotoUrlsOnly() {
        val r = PlayerLauncher.resize(photo, 480, 270, 75)
        assertTrue(r.contains("width=480") && r.contains("height=270") && r.contains("quality=75") && r.contains("url=%2Flibrary%2Fmetadata%2F5%2Fthumb%2F1"))
        assertEquals("https://metadata-static.plex.tv/a.jpg", PlayerLauncher.resize("https://metadata-static.plex.tv/a.jpg", 480, 270))
    }

    @Test fun theCdPrintUsesTheArtistPicture() {
        val d = PlayerLauncher.discImage(photo, "/library/metadata/9/thumb/2")
        assertTrue(d.contains("url=%2Flibrary%2Fmetadata%2F9%2Fthumb%2F2") && d.contains("width=600"))
        assertEquals("", PlayerLauncher.discImage(photo, ""))
    }

    @Test fun castKeepsNamedPeopleUpToTheLimit() {
        val a = org.json.JSONArray("""[{"id":"1","name":"A","role":"x","thumb":"t"},{"name":""},{"name":"B"},{"id":"3","name":"C"}]""")
        val out = PlayerLauncher.castPayload(a, 2)
        assertEquals(2, out.length()); assertEquals("B", out.getJSONObject(1).getString("id")); assertEquals("t", out.getJSONObject(0).getString("thumb"))
    }

    @Test fun watchNextCardForAnEpisode() {
        val c = PlayerLauncher.watchNext(org.json.JSONObject("""{"type":"episode","title":"Pilot","showTitle":"Show","parentIndex":1,"index":8,"serverId":"s","thumb":"$photo"}"""))!!
        assertEquals("Show", c.getString("title")); assertEquals("Pilot", c.getString("episodeTitle")); assertEquals(8, c.getInt("episodeNumber"))
        assertTrue(c.getString("artUrl").contains("width=640"))
        assertEquals(null, PlayerLauncher.watchNext(org.json.JSONObject("""{"type":"track"}""")))
    }

    @Test fun offlinePlayShapesADirectSession() {
        val row = org.json.JSONObject("""{"ratingKey":"42","title":"Film","type":"movie","thumbUrl":"http://x/t"}""")
        val p = PlayerLauncher.offlinePlay(row, "file:///a/b.mkv", 5000)!!
        assertEquals("offline-42", p.getString("sessionId"))
        assertEquals("file:///a/b.mkv", p.getString("src"))
        assertEquals("directPlay", p.getString("playbackMode"))
        assertEquals("Film", p.getJSONObject("item").getString("title"))
        assertEquals(null, PlayerLauncher.offlinePlay(null, "file:///a", 0))
        assertEquals(null, PlayerLauncher.offlinePlay(row, "", 0))
    }
}
