package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFacetsTest {
    private val a = PlexServer("a", "Mine", "http://a.test:32400", "ta")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(a)
        override fun allServers() = listOf(a)
    }
    private val sections = """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films"},{"key":"2","type":"show","title":"TV"},{"key":"3","type":"artist","title":"Music"}]}}"""

    private fun facets(asked: MutableList<String>, reply: (String) -> String): LibraryFacets {
        val client = PlexClient(state) { url, _, _ -> synchronized(asked) { asked.add(url) }; reply(url) }
        return LibraryFacets(client, state, ItemSubRoutes(client, state, ItemService(client, state, PlexTransport { _, _, _ -> null }, { emptyList() })))
    }

    @Test fun movieLibraryAsksEveryFacetIncludingMediaOnes() {
        val asked = mutableListOf<String>()
        val out = facets(asked) { url ->
            when {
                url.contains("/genre?") -> """{"MediaContainer":{"Directory":[{"key":"28","title":"Action","fastKey":"/library/sections/1/all?genre=28"},{"key":"28","title":"Dup"}]}}"""
                url.contains("/firstCharacter?") -> """{"MediaContainer":{"Directory":[{"key":"b","title":"B"},{"key":"a","title":"A"},{"key":"35","title":"#"},{"key":"a","title":"A"}]}}"""
                url.contains("/library/sections?") || url.endsWith("/library/sections") || url.contains("/library/sections?X-Plex") -> sections
                else -> """{"MediaContainer":{}}"""
            }
        }.filters("1")
        assertEquals(listOf("28"), (0 until out.getJSONArray("genres").length()).map { out.getJSONArray("genres").getJSONObject(it).getString("key") })
        assertEquals(listOf("#", "A", "B"), (0 until 3).map { out.getJSONArray("letters").getJSONObject(it).getString("title") })
        assertTrue(asked.any { it.contains("/videoCodec?") && it.contains("type=1&") })
        assertTrue(asked.any { it.contains("/actor?") })
        assertFalse(asked.any { it.contains("/network?") })
        assertEquals(20, out.length())
    }

    @Test fun showLibraryHasNetworksButNoMediaFilters() {
        val asked = mutableListOf<String>()
        facets(asked) { url -> if (url.contains("/library/sections?") || url.endsWith("/library/sections")) sections else """{"MediaContainer":{}}""" }.filters("2")
        assertTrue(asked.any { it.contains("/network?") })
        assertFalse(asked.any { it.contains("/videoCodec?") })
    }

    @Test fun aFailedFacetReadsAsEmpty() {
        val out = facets(mutableListOf()) { url -> if (url.contains("/genre?")) throw java.io.IOException("x") else sections }.filters("1")
        assertEquals(0, out.getJSONArray("genres").length())
    }

    @Test fun collectionsAreSortedByPlexSortTitleAndFallBackToTheTypedList() {
        val asked = mutableListOf<String>()
        val out = facets(asked) { url ->
            when {
                url.contains("/collections?") -> """{"MediaContainer":{}}"""
                url.contains("type=18") -> """{"MediaContainer":{"Metadata":[
                    {"ratingKey":"2","type":"collection","title":"Zed","titleSort":"A first"},
                    {"ratingKey":"1","type":"collection","title":"Alpha","titleSort":"B10"},
                    {"ratingKey":"3","type":"collection","title":"Beta","titleSort":"B9"},
                    {"ratingKey":"1","type":"collection","title":"Dup"},
                    {"ratingKey":"4","type":"movie","title":"Not a collection"}]}}"""
                else -> "{}"
            }
        }.collections("1")
        assertEquals("Collections", out.getString("title"))
        val keys = (0 until out.getJSONArray("items").length()).map { out.getJSONArray("items").getJSONObject(it).getString("ratingKey") }
        assertEquals(listOf("2", "3", "1"), keys)
        assertEquals("collection", out.getJSONArray("items").getJSONObject(0).getString("type"))
        assertFalse(out.getJSONArray("items").getJSONObject(0).getBoolean("canPlay"))
        assertTrue(asked.any { it.contains("type=18") })
    }
}
