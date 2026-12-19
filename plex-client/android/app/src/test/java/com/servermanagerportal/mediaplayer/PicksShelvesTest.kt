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
        val shelf = build((1..5).map { item("w$it", rating = 8.6, critic = 5.0, addedDays = 100) }).first { it.id == "wrong" }
        assertEquals(5, shelf.items.size)
    }

    @Test fun anActorWatchedThreeTimesGetsAShelfOfTheirUnwatchedFilms() {
        val seen = (1..3).map { item("h$it", watched = true, cast = listOf("Ada Quinn")) }
        val pool = (1..4).map { item("n$it", addedDays = 100, cast = listOf("Ada Quinn")) }
        val shelves = build(pool, seen)
        assertEquals("More with Ada Quinn", shelves.first { it.id.startsWith("actor:") }.title)
    }

    @Test fun duelsShareATheme_differEachTime_andSkipRecentTitles() {
        val pool = (1..40).map { item("d$it", addedDays = it) }
        val first = PicksShelves.duel(pool, emptyList(), PicksEngine.Taste.EMPTY, java.util.Random(1))!!
        assertEquals(8, first.items.map { it.optString("ratingKey") }.toSet().size)
        assertTrue(first.theme.isNotEmpty())
        val sets = (2..12).map { PicksShelves.duel(pool, emptyList(), PicksEngine.Taste.EMPTY, java.util.Random(it.toLong()))!!.items.map { i -> i.optString("ratingKey") }.toSet() }
        assertTrue(sets.toSet().size > 3)
        val avoid = first.items.map { it.optString("ratingKey") }.toSet()
        val next = PicksShelves.duel(pool, emptyList(), PicksEngine.Taste.EMPTY, java.util.Random(1), avoid)!!
        assertTrue(next.items.none { it.optString("ratingKey") in avoid })
        assertEquals(3, PicksShelves.rounds(8))
        assertEquals(1, PicksShelves.rounds(2))
    }

    @Test fun aFilteredDuelOnlyHoldsMatchingTitlesAndShrinksTheBracket() {
        val pool = (1..30).map { item("f$it", rating = if (it <= 5) 8.5 else 6.5) }
        val f = PicksShelves.DuelFilter(minRating = 8.0)
        assertEquals(5, PicksShelves.duelPool(pool, emptyList(), f).size)
        val d = PicksShelves.duel(pool, emptyList(), PicksEngine.Taste.EMPTY, java.util.Random(3), emptySet(), f)!!
        assertEquals(4, d.items.size)
        assertTrue(d.items.all { it.optDouble("audienceRating") >= 8.0 })
        assertEquals("Rated 8+", d.theme)
        assertTrue(PicksShelves.duel(pool, emptyList(), PicksEngine.Taste.EMPTY, java.util.Random(3), emptySet(), PicksShelves.DuelFilter(minRating = 9.0)) == null)
    }
}
