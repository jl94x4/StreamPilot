package com.servermanagerportal.mediaplayer

import com.servermanagerportal.mediaplayer.data.PicksEngine
import com.servermanagerportal.mediaplayer.data.PicksShelves
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PicksShelvesTest {
    private val now = System.currentTimeMillis()
    private fun item(key: String, rating: Double = 8.0, critic: Double = 0.0, addedDays: Int = 500, cast: List<String> = emptyList(), watched: Boolean = false, minutes: Int = 110) =
        JSONObject().put("ratingKey", key).put("title", key).put("type", "movie").put("durationMs", minutes * 60_000.0).put("audienceRating", rating).put("criticRating", critic)
            .put("addedAt", now - addedDays * 86_400_000.0).put("watched", watched).put("viewCount", if (watched) 1 else 0).put("cast", JSONArray(cast)).put("genres", JSONArray(listOf("Drama")))

    private fun build(pool: List<JSONObject>, history: List<JSONObject> = emptyList(), hour: Int = 14) =
        PicksShelves.build(pool, history, PicksEngine.Taste.EMPTY, LocalDate.of(2027, 5, 11), hour, now)

    @Test fun anOldHighlyRatedUnplayedTitleLandsOnTheDustShelfAndShelvesStayUnderMinimum() {
        val shelves = build((1..6).map { item("m$it", addedDays = 800) })
        assertNotNull(shelves.firstOrNull { it.id == "dust" })
        assertTrue(build(listOf(item("a"), item("b"))).isEmpty())
    }

    @Test fun criticsGotTheseWrongNeedsAudiencesWellAboveCritics() {
        val shelf = build((1..5).map { item("w$it", rating = 8.6, critic = 5.0, addedDays = 5) }).first { it.id == "wrong" }
        assertEquals(5, shelf.items.size)
    }

    @Test fun anActorWatchedThreeTimesGetsAShelfOfTheirUnwatchedFilms() {
        val seen = (1..3).map { item("h$it", watched = true, cast = listOf("Ada Quinn")) }
        val pool = (1..4).map { item("n$it", addedDays = 5, cast = listOf("Ada Quinn")) }
        val shelves = build(pool, seen)
        assertEquals("More with Ada Quinn", shelves.first { it.id.startsWith("actor:") }.title)
    }

    @Test fun duelContendersAreEightDistinctTitlesAndRoundsCountDown() {
        val ranked = (1..20).map { PicksEngine.Pick(item("d$it"), 1.0, "") }
        val c = PicksShelves.contenders(ranked, 8, 1)
        assertEquals(8, c.map { it.optString("ratingKey") }.toSet().size)
        assertEquals(3, PicksShelves.rounds(8))
        assertEquals(1, PicksShelves.rounds(2))
    }
}
