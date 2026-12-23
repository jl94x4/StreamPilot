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

    private val sources = org.json.JSONArray("""[{"id":"7","serverId":"s1","channels":[
        {"id":"a","number":"1","title":"One","dvrId":"7","serverId":"s1"},
        {"id":"b","number":"2","title":"Two","dvrId":"7","serverId":"s1","thumb":"http://x/t"},
        {"id":"c","number":"3","title":"Three","dvrId":"7","serverId":"s1"}]}]""")

    @Test fun stepChannelMovesAndWraps() {
        val on2 = org.json.JSONObject("""{"liveDvrId":"7","liveChannelId":"b","serverId":"s1","title":"x"}""")
        assertEquals("c", PlayerLauncher.stepChannel(sources, on2, 1)!!.getString("liveChannelId"))
        assertEquals("a", PlayerLauncher.stepChannel(sources, on2, -1)!!.getString("liveChannelId"))
        val on3 = org.json.JSONObject("""{"liveDvrId":"7","liveChannelNumber":"3","serverId":"s1"}""")
        assertEquals("a", PlayerLauncher.stepChannel(sources, on3, 1)!!.getString("liveChannelId"))
        val up = PlayerLauncher.stepChannel(sources, on3, -1)!!
        assertEquals("live:7:b", up.getString("ratingKey"))
        assertEquals("2 Two", up.getString("title"))
        assertEquals("http://x/t", up.getString("thumb"))
        assertEquals("liveAiring", up.getString("type"))
        assertEquals(null, PlayerLauncher.stepChannel(org.json.JSONArray(), on2, 1))
    }

    @Test fun stepChannelFromAnUnknownChannelStartsAtTheFirst() {
        val none = org.json.JSONObject("""{"liveDvrId":"7","liveChannelId":"zzz","serverId":"s1"}""")
        assertEquals("a", PlayerLauncher.stepChannel(sources, none, 0)!!.getString("liveChannelId"))
        assertEquals("b", PlayerLauncher.stepChannel(sources, none, 1)!!.getString("liveChannelId"))
    }

    @Test fun tuneBodyUsesTheChannelIdOrNumber() {
        val b = PlayerLauncher.tuneBody(org.json.JSONObject("""{"serverId":"s1","liveDvrId":"7","liveChannelNumber":"3","title":"T"}"""))
        assertEquals("3", b.getString("channelId"))
        assertEquals("7", b.getString("dvrId"))
        assertEquals("s1", b.getString("serverId"))
        assertEquals("b", PlayerLauncher.tuneBody(org.json.JSONObject("""{"liveDvrId":"7","liveChannelId":"b","liveChannelNumber":"2"}""")).getString("channelId"))
    }

    @Test
    fun theVersionSettingPicksAFileOrLeavesTheQuestion() {
        fun v(index: Int, w: Int, h: Int, rate: Int) = org.json.JSONObject().put("mediaIndex", index).put("width", w).put("height", h).put("bitrate", rate)
        val both = org.json.JSONArray().put(v(0, 3840, 1600, 40000)).put(v(1, 1920, 800, 8000)).put(v(2, 1920, 800, 12000))
        org.junit.Assert.assertNull(PlayerLauncher.preferredIndex(both, "ask"))
        org.junit.Assert.assertEquals(0, PlayerLauncher.preferredIndex(both, "best"))
        org.junit.Assert.assertEquals(2, PlayerLauncher.preferredIndex(both, "1080"))
        val only4k = org.json.JSONArray().put(v(0, 3840, 2160, 60000)).put(v(1, 3840, 2160, 20000))
        org.junit.Assert.assertEquals(1, PlayerLauncher.preferredIndex(only4k, "1080"))
        org.junit.Assert.assertNull(PlayerLauncher.preferredIndex(org.json.JSONArray().put(v(0, 1920, 1080, 1)), "best"))
    }
}
