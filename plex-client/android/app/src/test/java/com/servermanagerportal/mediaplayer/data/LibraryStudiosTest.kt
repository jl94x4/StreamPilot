package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryStudiosTest {
    private val a = PlexServer("a", "Mine", "http://a.test:32400", "ta")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(a)
        override fun allServers() = listOf(a)
    }

    @Test fun namesNormaliseLikeTheJs() {
        assertEquals("walt disney", StudioLogos.core("Walt Disney Pictures"))
        assertEquals("warner bros", StudioLogos.normalize(" Warner  Bros. "))
        assertEquals("disney", StudioLogos.compact("Disney+"))
        assertEquals("dc and marvel", StudioLogos.normalize("DC & Marvel"))
    }

    @Test fun streamingLabelsAreSvodOnly() {
        assertTrue(StudioLogos.isStreamingBrandLabel("Netflix"))
        assertTrue(StudioLogos.isStreamingBrandLabel("Disney+"))
        assertFalse(StudioLogos.isStreamingBrandLabel("Disney"))
        assertFalse(StudioLogos.isStreamingBrandLabel("Channel 4"))
        assertFalse(StudioLogos.isStreamingBrandLabel("Paramount Pictures"))
    }

    @Test fun aTagMatchesTheCatalogueEntryOrNothing() {
        assertNotNull(StudioLogos.match("Walt Disney Pictures", StudioCatalog.DISCOVER_STUDIOS + StudioCatalog.DISCOVER_STUDIOS_EXTRA))
        assertNull(StudioLogos.match("", StudioCatalog.DISCOVER_STUDIOS))
        assertFalse(StudioLogos.matchScreen(StudioCatalog.DISCOVER_STUDIOS)("1212 Entertainment"))
    }

    @Test fun musicLibrariesHaveNoStudiosAndMovieStreamersMoveToNetworks() {
        val sections = """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films"},{"key":"3","type":"artist","title":"Music"}]}}"""
        val tags = """{"MediaContainer":{"Directory":[{"key":"11","title":"Netflix"},{"key":"12","title":"Walt Disney Pictures"},{"key":"13","title":"Lucasfilm Ltd."},{"key":"14","title":"1212 Entertainment"}]}}"""
        val client = PlexClient(state) { url, _, _ ->
            when {
                url.contains("/studio?") -> tags
                url.contains("/all?") -> """{"MediaContainer":{"Metadata":[{"ratingKey":"9","type":"movie","title":"T","art":"/library/metadata/9/art/1","thumb":"/library/metadata/9/thumb/1"}]}}"""
                url.contains("/library/sections?") || url.endsWith("/library/sections") -> sections
                else -> "{}"
            }
        }
        val studios = LibraryStudios(client, state, ItemSubRoutes(client, state, ItemService(client, state, PlexTransport { _, _, _ -> null }, { emptyList() })))
        assertEquals(0, studios.load("3").getJSONArray("studios").length())
        val out = studios.load("1")
        val networks = (0 until out.getJSONArray("networks").length()).map { out.getJSONArray("networks").getJSONObject(it) }
        assertEquals(listOf("Netflix"), networks.map { it.getString("title") })
        assertEquals("studio", networks[0].getString("facet"))
        assertTrue(networks[0].getString("art").contains("photo/:/transcode"))
        val keys = (0 until out.getJSONArray("studios").length()).map { out.getJSONArray("studios").getJSONObject(it).getString("key") }
        assertFalse("11" in keys)
        assertFalse("14" in keys)
        assertTrue("12" in keys)
    }
}
