package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LibraryBrowseTest {
    private val a = PlexServer("a", "Mine", "http://a.test:32400", "ta")
    private val b = PlexServer("b", "Friend", "http://b.test:32400", "tb")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(a, b)
        override fun allServers() = listOf(a, b)
    }

    @Before fun reset() = LibraryBrowse.clearCaches()

    private val sections = """{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films"},{"key":"2","type":"show","title":"TV"}]}}"""
    private fun movie(title: String) = """{"ratingKey":"${title.hashCode()}","type":"movie","title":"$title"}"""
    private fun page(total: Int, vararg titles: String) =
        """{"MediaContainer":{"totalSize":$total,"Metadata":[${titles.joinToString(",") { movie(it) }}]}}"""

    private fun browse(asked: MutableList<String> = mutableListOf(), transport: (String) -> String): LibraryBrowse =
        LibraryBrowse(PlexClient(state) { url, _, _ -> asked.add(url); transport(url) }, state)

    @Test fun keysSplitIntoServerAndSection() {
        val lb = browse { "{}" }
        assertEquals("b" to "5", lb.splitKey("b::5").let { it.first!!.id to it.second })
        assertEquals("a" to "7", lb.splitKey("7").let { it.first!!.id to it.second })
        assertEquals("b" to "5", lb.splitKey("b%3A%3A5").let { it.first!!.id to it.second })
        assertEquals("a", lb.splitKey("zzz::5").first!!.id)
    }

    @Test fun plainPageAsksPlexWithFiltersInTheJsOrder() {
        val asked = mutableListOf<String>()
        val lb = browse(asked) { url ->
            when {
                url.contains("/library/sections/1/all") -> page(120, "Alien", "Heat")
                url.contains("/library/sections") -> sections
                else -> "{}"
            }
        }
        val out = lb.browse("b::1", mapOf("start" to "50", "size" to "25", "sort" to "titleSort:asc", "genre" to "28", "unwatched" to "1", "bitrate" to "5-20", "dovi" to "1"))
        val url = asked.last { it.contains("/all") }
        assertTrue(url, url.startsWith("http://b.test:32400/library/sections/1/all?X-Plex-Container-Start=50&X-Plex-Container-Size=25&includeGuids=1&sort=titleSort%3Aasc&genre=28&unwatched=1&dovi=1&mediaBitrate%3E%3E=5000000&mediaBitrate%3C%3C=20000000&type=1&X-Plex-Token=tb"))
        assertEquals("Films", out.getString("title"))
        assertEquals("movie", out.getString("type"))
        assertEquals(120, out.getInt("total"))
        assertEquals(0, out.getInt("offset") - 50)
        assertEquals(2, out.getJSONArray("items").length())
    }

    @Test fun inProgressWinsOverUnwatched() {
        val asked = mutableListOf<String>()
        val lb = browse(asked) { url -> if (url.contains("/all")) page(1, "A") else sections }
        lb.browse("1", mapOf("inProgress" to "1", "unwatched" to "1"))
        val url = asked.last { it.contains("/all") }
        assertTrue(url, url.contains("filters=inProgress%3D1"))
        assertTrue(url, !url.contains("unwatched"))
    }

    @Test fun unknownSectionFallsBackToLibraryAndNoTypeIsSent() {
        val asked = mutableListOf<String>()
        val lb = browse(asked) { url -> if (url.contains("/all")) page(0) else sections }
        val out = lb.browse("1", emptyMap())
        assertEquals("Films", out.getString("title"))
        val other = browse { url -> if (url.contains("/all")) page(0) else sections }.browse("9", emptyMap())
        assertEquals("Library", other.getString("title"))
        assertEquals("movie", other.getString("type"))
    }

    @Test fun letterHelpers() {
        assertEquals("A", LibraryBrowse.letterCharOf("A"))
        assertEquals("#", LibraryBrowse.letterCharOf("35"))
        assertEquals("", LibraryBrowse.letterCharOf("3"))
        assertEquals("", LibraryBrowse.letterCharOf("a b"))
        assertEquals(1, LibraryBrowse.letterRank("a"))
        assertEquals(0, LibraryBrowse.letterRank("#"))
        assertEquals(13, LibraryBrowse.titleLetterRank("The Matrix"))
        assertEquals(5, LibraryBrowse.titleLetterRank("An Education"))
        assertEquals(0, LibraryBrowse.titleLetterRank("2001"))
        assertEquals("Matrix", LibraryBrowse.sortTitleHead("The Matrix"))
    }

    @Test fun mediaFilterBitrateRangeBecomesBitsPerSecond() {
        val q = PlexQuery()
        LibraryBrowse.applyMediaFilters(q, mapOf("bitrate" to "-8", "videoCodec" to " hevc ", "atmos" to "1"))
        assertEquals("hevc", q.get("videoCodec"))
        assertEquals("1", q.get("atmos"))
        assertEquals("8000000", q.get("mediaBitrate<<"))
        assertNull(q.get("mediaBitrate>>"))
    }

    @Test fun letterJumpFindsWhereTheLetterStartsAndReturnsTitlesAroundIt() {
        // 100 titles: 40 start with A..., 60 with B...; jump to B with a page of 10
        val titles = (0 until 100).map { if (it < 40) "A%02d".format(it) else "B%02d".format(it) }
        val lb = browse { url ->
            when {
                url.contains("/library/sections/1/all") -> {
                    val q = PlexQuery.parse(url.substringAfter('?'))
                    val start = q.get("X-Plex-Container-Start")!!.toInt()
                    val n = q.get("X-Plex-Container-Size")!!.toInt()
                    page(100, *titles.drop(start).take(n).toTypedArray())
                }
                else -> sections
            }
        }
        val out = lb.browse("1", mapOf("letter" to "B", "size" to "10"))
        val got = (0 until out.getJSONArray("items").length()).map { out.getJSONArray("items").getJSONObject(it).getString("title") }
        assertEquals(20, got.size)
        assertEquals("A30", got.first())
        assertEquals("B40", got[10])
        assertEquals(30, out.getInt("offset"))
    }

    @Test fun letterWithNoTitlesGivesAnEmptyPage() {
        val lb = browse { url -> if (url.contains("/library/sections/1/all")) page(3, "A1", "A2", "A3") else sections }
        val out = lb.browse("1", mapOf("letter" to "Z"))
        assertEquals(0, out.getJSONArray("items").length())
        assertEquals(0, out.getInt("total"))
    }

    @Test fun letterOnAnUntypedLibraryIsEmpty() {
        val lb = browse { url -> if (url.contains("/all")) page(3, "A1") else """{"MediaContainer":{"Directory":[{"key":"3","type":"photo","title":"Pics"}]}}""" }
        assertEquals(0, lb.browse("3", mapOf("letter" to "A")).getJSONArray("items").length())
    }
}
