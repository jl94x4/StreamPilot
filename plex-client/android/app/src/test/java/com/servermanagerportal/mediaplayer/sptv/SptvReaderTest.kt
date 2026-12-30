package com.servermanagerportal.mediaplayer.sptv

import com.servermanagerportal.mediaplayer.data.PlexRequests
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SptvReaderTest {
    private fun container(total: Int, vararg meta: JSONObject, extra: JSONObject.() -> Unit = {}) =
        JSONObject().put("MediaContainer", JSONObject().put("size", meta.size).put("totalSize", total).put("Metadata", JSONArray(meta.toList())).also { extra(it) })

    private fun ep(key: Int, season: Int, index: Int, dur: Long = 1_800_000, views: Int = 0, show: String = "The Show") =
        JSONObject().put("ratingKey", key.toString()).put("type", "episode").put("title", "Ep $index").put("grandparentTitle", show).put("parentIndex", season).put("index", index)
            .put("duration", dur).put("addedAt", 1_700_000_000L + key).put("viewCount", views)

    private fun movie(key: Int, dur: Long = 6_000_000) = JSONObject().put("ratingKey", key.toString()).put("type", "movie").put("title", "Film $key").put("duration", dur).put("addedAt", 1_600_000_000L)

    private class Fake(val answer: (String) -> JSONObject?) : SptvPlexApi {
        val calls = ArrayList<String>()
        override fun get(serverId: String, pathAndQuery: String): JSONObject? { calls.add(pathAndQuery); return answer(pathAndQuery) }
    }

    private fun reader(api: SptvPlexApi) = SptvReader(api) { }

    @Test fun episodesAreSortedAndSpecialsAndBrokenEntriesLeftOut() {
        val data = container(6, ep(5, 2, 1), ep(2, 1, 2, views = 1), ep(1, 1, 1), ep(9, 0, 1), ep(7, 1, 3, dur = 0), ep(4, 2, 2))
        val items = SptvParse.episodes(data, "srvA")
        assertEquals(listOf("1", "2", "5", "4"), items.map { it.key })
        assertEquals(listOf(1 to 1, 1 to 2, 2 to 1, 2 to 2), items.map { it.season to it.episode })
        assertEquals("srvA", items[0].serverId); assertEquals("The Show", items[0].showTitle)
        assertEquals(listOf(false, true, false, false), items.map { it.watched })
        assertEquals(1_700_000_001L * 1000, items[0].addedAtMs)
    }

    @Test fun aLongShowIsReadInPagesOfFiveHundredThroughAllLeavesOnly() {
        val api = Fake { path ->
            val start = Regex("X-Plex-Container-Start=(\\d+)").find(path)!!.groupValues[1].toInt()
            val n = minOf(500, 1200 - start)
            container(1200, *(0 until n).map { ep(start + it + 1, 1 + (start + it) / 20, 1 + (start + it) % 20) }.toTypedArray())
        }
        val items = reader(api).episodes("srv", "77")!!
        assertEquals(1200, items.size)
        assertEquals(3, api.calls.size)
        assertTrue(api.calls.all { it.startsWith("/library/metadata/77/allLeaves?") && !it.contains("/sections/") })
        assertTrue(api.calls.all { PlexRequests.guardSectionAll(it) == it })
    }

    @Test fun aReadThatFailsPartWayGivesNothingNotAHalfList() {
        var n = 0
        val api = Fake { path -> if (n++ == 0) container(900, *(1..500).map { ep(it, 1, it) }.toTypedArray()) else null }
        assertNull(reader(api).episodes("srv", "77"))
        assertNull(reader(Fake { null }).episodes("srv", "77"))
    }

    @Test fun filmPoolsUseTheFiltersAndStayWithinWhatTheServerProtectionAllows() {
        val api = Fake { container(2, movie(1), movie(2)) }
        val items = reader(api).movies(SourceRef(SourceKind.MOVIE_FILTER, "srv", "3", query = "genre=12&year>=1990"))!!
        assertEquals(listOf("1", "2"), items.map { it.key })
        val call = api.calls.single()
        assertTrue(call, call.startsWith("/library/sections/3/all?type=1&genre=12&year>=1990"))
        assertTrue(call.contains("X-Plex-Container-Size=80"))
        assertNotNull(PlexRequests.guardSectionAll(call))
    }

    @Test fun collectionsAndPlaylistsSkipWhatIsNotAFilm() {
        val mixed = container(3, movie(1), ep(2, 1, 1), movie(3))
        assertEquals(listOf("1", "3"), reader(Fake { mixed }).movies(SourceRef(SourceKind.COLLECTION, "srv", "55"))!!.map { it.key })
        val api = Fake { mixed }
        assertEquals(3, reader(api).movies(SourceRef(SourceKind.PLAYLIST, "srv", "66"))!!.size) // a playlist also holds episodes
        assertTrue(api.calls.single().startsWith("/playlists/66/items?"))
    }

    @Test fun aCollectionOrFilteredSectionOfShowsBecomesOneSourcePerShow() {
        val shows = container(2, JSONObject().put("ratingKey", "10").put("type", "show").put("title", "A"), JSONObject().put("ratingKey", "11").put("type", "show").put("title", "B"), movie(3))
        val got = reader(Fake { shows }).showsIn(SourceRef(SourceKind.COLLECTION, "srvA", "9"))!!
        assertEquals(listOf("10", "11"), got.map { it.key })
        assertEquals(listOf("A", "B"), got.map { it.title })
        assertTrue(got.all { it.kind == SourceKind.SHOW && it.serverId == "srvA" })
        val api = Fake { shows }
        reader(api).showsIn(SourceRef(SourceKind.MOVIE_FILTER, "srvA", "2", query = "genre=5"))
        assertTrue(api.calls.single().startsWith("/library/sections/2/all?type=2&genre=5"))
    }

    @Test fun movieSectionsAndExtras() {
        val sections = JSONObject().put("MediaContainer", JSONObject().put("Directory", JSONArray()
            .put(JSONObject().put("key", "1").put("type", "movie")).put(JSONObject().put("key", "2").put("type", "show")).put(JSONObject().put("key", "3").put("type", "movie"))))
        assertEquals(listOf("1", "3"), reader(Fake { sections }).movieSections("srv"))
        val ex = container(3, JSONObject().put("ratingKey", "90").put("type", "clip").put("title", "Trailer").put("duration", 120_000),
            JSONObject().put("ratingKey", "91").put("type", "clip").put("title", "Zero").put("duration", 0), JSONObject().put("ratingKey", "92").put("type", "movie").put("duration", 5000))
        assertEquals(listOf("90"), reader(Fake { ex }).extras("srv", "5")!!.map { it.key })
    }

    private fun showTrack(key: String) = Track("srv:$key", source = SourceRef(SourceKind.SHOW, "srv", key, "Show $key"))

    @Test fun theLibraryReadsOnceThenAnswersFromTheSavedList() {
        val api = Fake { container(2, ep(1, 1, 1), ep(2, 1, 2)) }
        val lib = PlexSptvLibrary(reader(api), MemBlobs(), "p")
        assertEquals(2, lib.items(showTrack("1")).size)
        assertEquals(2, lib.items(showTrack("1")).size)
        assertEquals(1, api.calls.size)
        assertTrue(lib.items(Track("noSource")).isEmpty())
    }

    @Test fun aListIsRefreshedAfterADayAndKeptWhenTheServerDoesNotAnswer() {
        var now = 1_000_000_000L
        var up = true
        var count = 2
        val api = Fake { if (!up) null else container(count, *(1..count).map { ep(it, 1, it) }.toTypedArray()) }
        val lib = PlexSptvLibrary(reader(api), MemBlobs(), "p") { now }
        val ch = Channel("c", "C", 1, listOf(showTrack("1")), seed = 1)
        assertEquals(2, lib.items(ch.tracks[0]).size)
        now += 3_600_000; count = 3
        assertEquals(0, lib.refresh(ch)); assertEquals(2, lib.items(ch.tracks[0]).size) // not yet a day old: no new request
        assertEquals(1, api.calls.size)
        now += 24 * 3_600_000L
        up = false
        assertEquals(1, lib.refresh(ch)); assertEquals(2, lib.items(ch.tracks[0]).size) // the old list stays
        up = true
        assertEquals(0, lib.refresh(ch)); assertEquals(3, lib.items(ch.tracks[0]).size)
    }

    @Test fun fillerPoolIsBuiltFromRandomFilmsExtrasKeptDedupedAndCapped() {
        val api = Fake { path ->
            when {
                path == "/library/sections" -> JSONObject().put("MediaContainer", JSONObject().put("Directory", JSONArray().put(JSONObject().put("key", "1").put("type", "movie"))))
                path.contains("sort=random") -> container(3, movie(100), movie(101), movie(102))
                path.startsWith("/library/metadata/") && path.endsWith("/extras") -> {
                    val k = path.substringAfter("/library/metadata/").substringBefore("/").toInt()
                    container(2, JSONObject().put("ratingKey", (k * 10).toString()).put("type", "clip").put("title", "T$k").put("duration", 90_000),
                        JSONObject().put("ratingKey", "long$k").put("type", "clip").put("title", "Long").put("duration", 3_600_000))
                }
                else -> null
            }
        }
        var now = 5_000_000_000L
        val lib = PlexSptvLibrary(reader(api), MemBlobs(), "p") { now }
        val ch = Channel("c", "C", 1, emptyList(), seed = 1)
        assertEquals(0, lib.fillers(ch).size)
        assertEquals(3, lib.refreshFillers(listOf("srv")))
        assertEquals(listOf("1000", "1010", "1020"), lib.fillers(ch).map { it.key }) // the hour-long clip is no break
        assertEquals(3, lib.refreshFillers(listOf("srv"), force = true)) // the same ones again: no duplicates
        assertEquals(10, api.calls.size)
    }

    @Test fun aWellFilledFreshPoolIsNotAskedForAgain() {
        val blobs = MemBlobs()
        val items = (1..45).map { Item("f$it", "srv", "T$it", "", 0, 0, 60_000) }
        blobs.write("p:fillers", JSONObject().put("at", 100L).put("items", JSONArray(items.map { SptvJson.item(it) })).toString())
        val api = Fake { null }
        val lib = PlexSptvLibrary(reader(api), blobs, "p") { 200L }
        assertEquals(45, lib.refreshFillers(listOf("srv")))
        assertTrue(api.calls.isEmpty())
    }

    @Test fun anUnreachableServerLeavesTheFillerPoolAsItWas() {
        val blobs = MemBlobs()
        val lib = PlexSptvLibrary(reader(Fake { null }), blobs, "p") { 1L }
        assertEquals(0, lib.refreshFillers(listOf("srv")))
        assertEquals(0, lib.fillers(Channel("c", "C", 1, emptyList(), seed = 1)).size)
    }

    @Test fun libraryFeedsTheEngineEndToEnd() {
        val api = Fake { path ->
            when {
                path.contains("/library/metadata/1/allLeaves") -> container(6, *(1..6).map { ep(it, 1, it, show = "One") }.toTypedArray())
                path.contains("/library/metadata/2/allLeaves") -> container(4, *(11..14).map { ep(it, 1, it - 10, show = "Two") }.toTypedArray())
                else -> null
            }
        }
        val lib = PlexSptvLibrary(reader(api), MemBlobs(), "p")
        val ch = Channel("c", "C", 1, listOf(showTrack("1").copy(order = Order.SEQ_FROM_START), showTrack("2").copy(order = Order.SEQ_FROM_START)), fillers = false, seed = 3)
        val now = 1_800_000_000_000L
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), now).state
        assertTrue(s.endMs - now >= SptvEngine.HORIZON_MS)
        assertEquals(setOf("One", "Two"), s.programmes.map { it.showTitle }.toSet())
        assertEquals("srv", s.programmes.first().serverId)
        assertEquals(2, api.calls.size) // one read per show, however long the guide
        val round = SptvJson.channel(JSONObject(SptvJson.channel(ch).toString()))
        assertEquals(ch, round)
    }

    @Test fun aHugePoolIsSampledFromPagesAcrossTheWholeListNotJustTheStart() {
        val total = 5000
        val api = Fake { path ->
            val start = Regex("Container-Start=(\\d+)").find(path)!!.groupValues[1].toInt()
            container(total, *(start until minOf(total, start + 80)).map { movie(it + 1) }.toTypedArray())
        }
        val items = SptvReader(api, java.util.Random(5)) { }.movies(SourceRef(SourceKind.MOVIE_FILTER, "srv", "3"))!!
        assertEquals(800, items.size)
        assertTrue("reaches beyond the first 800", items.any { it.key.toInt() > 2000 })
        assertEquals(800, items.map { it.key }.toSet().size)
    }

    @Test fun aSmallPoolIsReadWithoutAnExtraFirstRequest() {
        val api = Fake { container(2, movie(1), movie(2)) }
        reader(api).movies(SourceRef(SourceKind.MOVIE_FILTER, "srv", "3"))
        assertEquals(1, api.calls.size)
    }

    @Test fun aPlaylistKeepsItsOrderAndHoldsFilmsAndEpisodes() {
        val data = JSONObject("""{"MediaContainer":{"Metadata":[
            {"ratingKey":"2","type":"movie","title":"Film","duration":6000000},
            {"ratingKey":"1","type":"episode","title":"Pilot","grandparentTitle":"Show","parentIndex":2,"index":3,"duration":1800000},
            {"ratingKey":"3","type":"track","title":"Song","duration":1000},
            {"ratingKey":"4","type":"movie","title":"No length","duration":0}]}}""")
        val items = SptvParse.playlist(data, "s")
        assertEquals(listOf("2", "1"), items.map { it.key })
        assertEquals(2, items[1].season); assertEquals(3, items[1].episode); assertEquals("Show", items[1].showTitle)
    }
}
