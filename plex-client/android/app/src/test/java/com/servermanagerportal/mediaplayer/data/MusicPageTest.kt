package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class MusicPageTest {
    private val today = LocalDate.of(2026, 12, 20)

    @Test fun aLongBioEndsOnASentence() {
        val s = "First sentence here. ".repeat(40)
        val out = MusicPage.shortSummary(s)
        assertTrue(out.length <= 520)
        assertTrue(out.endsWith("."))
        assertEquals("Short bio.", MusicPage.shortSummary("  Short   bio. "))
    }

    @Test fun durationsReadLikeThePage() {
        assertEquals("3m", MusicPage.duration(200_000.0))
        assertEquals("1h 4m", MusicPage.duration(3_840_000.0))
        assertEquals("", MusicPage.duration(0.0))
    }

    @Test fun aPersonIsBornAndAGroupIsFormed() {
        val person = JSONObject().put("kind", "person").put("begin", "1971-06-16").put("beginArea", "New York")
        assertEquals(listOf("Born 16 June 1971 in New York (55)"), MusicPage.factChips(person, 1991, today = today).filter { it.startsWith("Born") })
        val group = JSONObject().put("kind", "group").put("begin", "1962").put("end", "1970")
        assertEquals(listOf("Formed 1962 · split 1970"), MusicPage.factChips(group, 1963, today = today))
        assertEquals(listOf("Active since 1999"), MusicPage.factChips(JSONObject(), 1999, today = today))
    }

    @Test fun anAlbumTurningARoundAgeIsNamed() {
        val a = listOf(JSONObject().put("title", "Camino").put("originallyAvailableAt", "2001-07-17").put("year", 2001))
        assertEquals("Camino turned 25 on 17 July", MusicPage.anniversary(a, today = today))
        assertEquals("Turned 25 on 17 July", MusicPage.anniversary(a, own = true, today = today))
        assertNull(MusicPage.anniversary(listOf(JSONObject().put("title", "x").put("year", 2003)), today = today))
    }

    @Test fun rowsAreNumberedAndMultiDiscGetsHeadings() {
        val t = { k: String, v: Map<String, Any?> -> k + v.values.joinToString(",") }
        val tracks = listOf(
            JSONObject().put("ratingKey", "1").put("title", "A").put("index", 1).put("parentIndex", 1).put("viewCount", 2).put("durationMs", 180000),
            JSONObject().put("ratingKey", "2").put("title", "B").put("index", 1).put("parentIndex", 2).put("durationMs", 60000))
        val rows = MusicPage.trackRows(tracks, false, t)
        assertEquals("mediaPlayerPage.discNumber1", rows.getJSONObject(0).optString("disc"))
        assertEquals("mediaPlayerPage.discNumber2", rows.getJSONObject(1).optString("disc"))
        assertEquals("mediaPlayerPage.playCount_plural2", rows.getJSONObject(0).optString("plays"))
        val ranked = MusicPage.trackRows(tracks, true, t)
        assertEquals("2", ranked.getJSONObject(1).optString("num"))
        assertEquals("", ranked.getJSONObject(0).optString("disc"))
    }
}
