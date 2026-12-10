package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryHomeTest {
    private val a = PlexServer("a", "Mine", "http://a.test:32400", "ta")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(a)
        override fun allServers() = listOf(a)
    }
    private val sections = """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films"},{"key":"2","type":"show","title":"TV"}]}}"""
    private fun movie(id: Int, title: String, section: Int = 1) = """{"ratingKey":"$id","type":"movie","title":"$title","librarySectionID":$section,"viewOffset":5000,"duration":600000,"lastViewedAt":${1700000000 + id}}"""

    private fun home(reply: (String) -> String, fast: Boolean = false, section: String = "1"): org.json.JSONObject {
        val client = PlexClient(state) { url, _, _ -> reply(url) }
        val transport = PlexTransport { _, _, _ -> null }
        val enrichment = HeroEnrichment(client, a, false, HeroRowCache(), HeroCoverStore(), transport, { "c" }, { emptyList() }, false)
        return LibraryHome(client, a, false, HomeSettings(), HeroRowCache(), enrichment).load(section, fast)
    }

    @Test fun continueWatchingIsPlexsMergedHubNarrowedToThisLibrary() {
        val out = home({ url ->
            when {
                url.contains("hubs/continueWatching") -> """{"MediaContainer":{"Metadata":[${movie(10, "Mine")},${movie(11, "Other", 2)}]}}"""
                url.contains("/hubs/sections/1") -> """{"MediaContainer":{"Hub":[]}}"""
                url.contains("/library/sections/1/all") || url.contains("recentlyAdded") -> """{"MediaContainer":{"Metadata":[]}}"""
                url.contains("/library/sections?") || url.endsWith("/library/sections") -> sections
                else -> """{"MediaContainer":{}}"""
            }
        }, fast = true)
        assertEquals("Films", out.getString("title")); assertEquals("movie", out.getString("type"))
        val hubs = out.getJSONArray("hubs")
        assertEquals(1, hubs.length())
        val hub = hubs.getJSONObject(0)
        assertEquals("Continue Watching", hub.getString("title")); assertEquals("continueWatching", hub.getString("identifier"))
        assertEquals("/library/sections/1/onDeck", hub.getString("hubKey"))
        assertEquals(listOf("10"), (0 until hub.getJSONArray("items").length()).map { hub.getJSONArray("items").getJSONObject(it).getString("ratingKey") })
        assertTrue(out.getBoolean("fast"))
    }

    @Test fun aServerThatDoesNotAnswerGivesAnEmptyPage() {
        val out = home({ url -> if (url.contains("/library/sections?") || url.endsWith("/library/sections")) sections else throw java.io.IOException("down") })
        assertEquals(0, out.getJSONArray("hubs").length()); assertEquals("Films", out.getString("title"))
    }
}
