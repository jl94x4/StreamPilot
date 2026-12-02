package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlexClientTest {
    private fun state(vararg s: PlexServer) = object : PlexState {
        override fun clientId() = "cid"
        override fun enabledServers() = s.toList()
    }

    private val a = PlexServer("a", "Alpha", "http://10.0.0.2:32400", "ta")
    private val b = PlexServer("b", "Beta", "http://10.0.0.3:32400", "tb")
    private val sections = """{"MediaContainer":{"Directory":[
        {"key":"1","title":"Movies","type":"movie","agent":"tv.plex.agents.movie"},
        {"key":"2","title":"","type":"show"},{"title":"nokey","type":"movie"}]}}"""

    @Test fun guardBlocksUntypedAndLeaves() {
        assertNull(PlexRequests.guardSectionAll("/library/sections/1/all"))
        assertNull(PlexRequests.guardSectionAll("/library/sections/1/all?type=4"))
        assertNull(PlexRequests.guardSectionAll("/library/sections/1/allLeaves"))
        assertEquals("/library/metadata/5", PlexRequests.guardSectionAll("/library/metadata/5"))
    }

    @Test fun guardClampsPageSize() {
        assertEquals("/library/sections/1/all?type=1&X-Plex-Container-Size=50", PlexRequests.guardSectionAll("/library/sections/1/all?type=1"))
        assertEquals("/library/sections/1/all?type=1&X-Plex-Container-Size=80", PlexRequests.guardSectionAll("/library/sections/1/all?type=1&X-Plex-Container-Size=500"))
        assertEquals("/library/sections/1/all?type=18&X-Plex-Container-Size=200", PlexRequests.guardSectionAll("/library/sections/1/all?type=18&X-Plex-Container-Size=900"))
        assertEquals("/library/sections/1/all?type=10&artist.id=7&X-Plex-Container-Size=50", PlexRequests.guardSectionAll("/library/sections/1/all?type=10&artist.id=7"))
    }

    @Test fun librariesSingleServerKeepsKeys() {
        val urls = mutableListOf<String>()
        val c = PlexClient(state(a)) { url, h, _ -> urls.add(url); assertEquals("ta", h["X-Plex-Token"]); sections }
        val out = c.libraries().getJSONArray("libraries")
        assertEquals("http://10.0.0.2:32400/library/sections?X-Plex-Token=ta", urls[0])
        assertEquals(2, out.length())
        assertEquals("1", out.getJSONObject(0).getString("key"))
        assertEquals("TV Shows", out.getJSONObject(1).getString("title"))
        assertEquals("", out.getJSONObject(1).getString("agent"))
    }

    @Test fun librariesManyServersPrefixKeysAndDisambiguate() {
        val c = PlexClient(state(a, b)) { _, _, _ -> sections }
        val out = c.libraries().getJSONArray("libraries")
        assertEquals(4, out.length())
        assertEquals("a::1", out.getJSONObject(0).getString("key"))
        assertEquals("Movies · Alpha", out.getJSONObject(0).getString("title"))
        assertEquals("b::2", out.getJSONObject(3).getString("key"))
    }

    @Test fun failingServerGivesEmptyList() {
        val c = PlexClient(state(a)) { _, _, _ -> throw PlexHttpException(500, "x") }
        assertEquals(0, c.libraries().getJSONArray("libraries").length())
    }

    @Test fun headersCarryClientIdAndToken() {
        val h = PlexHeaders.build("cid", "tok")
        assertEquals("cid", h["X-Plex-Client-Identifier"])
        assertEquals("tok", h["X-Plex-Token"])
        assertNull(PlexHeaders.build("cid")["X-Plex-Token"])
    }

    @Test fun errorMessageFromPlexJson() {
        val body = JSONObject().put("errors", JSONArray().put(JSONObject().put("message", "nope"))).toString()
        assertEquals("nope", plexErrorMessage(401, body))
        assertEquals("Plex request failed (500)", plexErrorMessage(500, ""))
    }
}
