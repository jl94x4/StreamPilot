package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class LibraryScreenTest {
    private val zone = ZoneId.of("UTC")
    private fun screen(items: List<JSONObject>, type: String = "movie", seen: MutableList<Map<String, String>> = ArrayList()) =
        LibraryScreen({ _, q -> seen.add(q); JSONObject().put("title", "Movies").put("type", type).put("total", 120).put("offset", 36).put("items", JSONArray(items)) },
            { PlayerSettingsModel.defaults() }, Locale.UK, zone = zone)

    private fun item(vararg kv: Pair<String, Any>) = JSONObject().put("ratingKey", "1").put("title", "A").put("type", "movie").also { o -> kv.forEach { o.put(it.first, it.second) } }

    @Test fun theWindowKeepsItsOffsetAndTotal() {
        val seen = ArrayList<Map<String, String>>()
        val out = screen(listOf(item(), item("ratingKey" to "2")), seen = seen).page("srv::6", mapOf("start" to "36", "size" to "24", "sort" to "titleSort"))
        assertEquals(36, out.getInt("offset")); assertEquals(120, out.getInt("total")); assertEquals(2, out.getInt("count"))
        assertEquals("24", seen[0]["size"])
    }

    @Test fun yearThenTheSortedValue() {
        val s = screen(emptyList())
        val bitrate = item("year" to 2001, "mediaInfo" to JSONArray().put(JSONObject().put("bitrate", 88900)))
        assertEquals("88.9 Mbps", s.sortNote("mediaBitrate:desc", bitrate))
        assertEquals("2001 · 88.9 Mbps", screen(listOf(bitrate)).page("k", mapOf("sort" to "mediaBitrate:desc")).getJSONArray("cards").getJSONObject(0).getString("sub"))
        assertEquals("2001", screen(listOf(bitrate)).page("k", mapOf("sort" to "titleSort")).getJSONArray("cards").getJSONObject(0).getString("sub"))
    }

    @Test fun sizeRuntimeResolutionRatingsAndDates() {
        val s = screen(emptyList())
        val media = JSONObject().put("parts", JSONArray().put(JSONObject().put("size", 2.5e9)).put(JSONObject().put("size", 0.2e9))).put("durationMs", 5_400_000).put("videoResolution", "1080p")
        val it = item("mediaInfo" to JSONArray().put(media), "audienceRating" to 7.84, "addedAt" to 1_764_720_000_000L, "viewCount" to 3, "originallyAvailableAt" to "2020-02-14")
        assertEquals("2.7 GB", s.sortNote("mediaSize", it))
        assertEquals("1h 30m", s.sortNote("duration", it))
        assertEquals("1080p", s.sortNote("mediaHeight", it))
        assertEquals("★ 7.8", s.sortNote("audienceRating", it))
        assertEquals("3 Dec 2025", s.sortNote("addedAt", it))
        assertEquals("14 Feb 2020", s.sortNote("originallyAvailableAt", it))
        assertEquals("3 plays", s.sortNote("viewCount", it))
        assertEquals("", s.sortNote("titleSort", it))
        assertEquals("", s.sortNote("rating", it))
    }

    @Test fun smallFilesAndOneMinute() {
        assertEquals("1 MB", LibraryScreen.fileSizeLabel(10.0)); assertEquals("1.50 TB", LibraryScreen.fileSizeLabel(1.5e12)); assertEquals("1m", LibraryScreen.runtimeLabel(60_000.0))
    }

    @Test fun musicLibrariesAreSquareWithNoPremiereNote() {
        val out = screen(listOf(item("type" to "artist")), type = "artist").page("k", emptyMap())
        assertEquals(true, out.getBoolean("square"))
    }

    @Test fun aMusicGridGetsALayoutWithASquarePicture() {
        // the native Music library needs one (its first open failed with "No value for layout"): the movie columns, the picture as tall as it is wide
        val out = screen(listOf(item("type" to "artist")), type = "artist").page("k", emptyMap(), JSONObject().put("menuOpen", false))
        val layout = out.getJSONObject("layout")
        assertEquals(true, layout.getBoolean("square"))
        assertEquals(layout.getDouble("cardW"), layout.getDouble("posterH"), 0.0001)
    }
}
