package com.servermanagerportal.mediaplayer

import com.servermanagerportal.mediaplayer.data.PicksEngine
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PicksEngineTest {
    private fun item(key: String, title: String, type: String = "movie", minutes: Int = 100, genres: List<String> = emptyList(), rating: Double = 7.5,
                     cert: String = "", year: Int = 2015, summary: String = "", watched: Boolean = false, leaf: Int = 0, viewedLeaf: Int = 0, addedDaysAgo: Int = 400): JSONObject =
        JSONObject().put("ratingKey", key).put("title", title).put("type", type).put("durationMs", minutes * 60_000.0).put("genres", JSONArray(genres))
            .put("audienceRating", rating).put("contentRating", cert).put("year", year).put("summary", summary).put("watched", watched).put("viewCount", if (watched) 1 else 0)
            .put("leafCount", leaf).put("viewedLeafCount", viewedLeaf).put("addedAt", System.currentTimeMillis() - addedDaysAgo * 86_400_000.0)

    private fun rank(pool: List<JSONObject>, mode: String, date: LocalDate = LocalDate.of(2027, 5, 12), hour: Int = 20, max: Int = 0, holiday: String = "", on: Boolean = true) =
        PicksEngine.rank(pool, PicksEngine.Taste.EMPTY, date, hour, PicksEngine.Options(mode, max, holiday = holiday, holidaysOn = on))

    @Test fun christmasRunsFromLateNovemberToTheTwentySixthAndHalloweenIsOctober() {
        assertEquals("christmas", PicksEngine.season(LocalDate.of(2026, 12, 18))!!.holiday.id)
        assertTrue(PicksEngine.season(LocalDate.of(2026, 12, 18))!!.now)
        assertEquals("halloween", PicksEngine.season(LocalDate.of(2026, 10, 20))!!.holiday.id)
        assertEquals("newyear", PicksEngine.season(LocalDate.of(2026, 12, 29))!!.holiday.id)
        assertEquals("newyear", PicksEngine.season(LocalDate.of(2027, 1, 1))!!.holiday.id)
    }

    @Test fun aHolidayStartingSoonIsOfferedWithItsDaysAway() {
        val s = PicksEngine.season(LocalDate.of(2026, 9, 25))!!
        assertEquals("halloween", s.holiday.id); assertFalse(s.now); assertEquals(6, s.daysAway)
        assertNull(PicksEngine.season(LocalDate.of(2027, 5, 12)))
    }

    @Test fun holidayPicksNeedAWordInTheTitleOrTheSummary() {
        val pool = listOf(item("1", "The Santa Clause", summary = "A dad becomes Santa"), item("2", "Heat", genres = listOf("Crime")), item("3", "Winter Sun", summary = "A quiet farm"))
        val r = rank(pool, "holiday", holiday = "christmas")
        assertEquals(listOf("1"), r.map { it.item.getString("ratingKey") })
    }

    @Test fun dateNightLeavesOutHorrorAndKidsFilms() {
        val pool = listOf(item("1", "Love Again", genres = listOf("Romance")), item("2", "Scream", genres = listOf("Horror")), item("3", "Frozen", genres = listOf("Animation", "Family"), cert = "PG"),
            item("4", "Heat", genres = listOf("Crime")))
        assertEquals(listOf("1"), rank(pool, "date").map { it.item.getString("ratingKey") })
    }

    @Test fun familyNightTakesKidsRatingsAndNotAdultOnes() {
        val pool = listOf(item("1", "Paddington", genres = listOf("Family", "Comedy"), cert = "PG"), item("2", "Saw", genres = listOf("Horror"), cert = "R"), item("3", "Deadpool", genres = listOf("Comedy", "Action"), cert = "R"))
        assertEquals(listOf("1"), rank(pool, "family").map { it.item.getString("ratingKey") })
    }

    @Test fun theTimeLimitKeepsWhatFitsAndLongAndEpicKeepsFilmsOverTwoHours() {
        val pool = listOf(item("1", "Short", minutes = 40), item("2", "Medium", minutes = 88), item("3", "Epic", minutes = 170))
        assertEquals(listOf("1"), rank(pool, "gems", max = 45).map { it.item.getString("ratingKey") })
        assertEquals(listOf("3"), rank(pool, "gems", max = -1).map { it.item.getString("ratingKey") })
        assertEquals(setOf("1", "2", "3"), rank(pool, "gems", max = 0).map { it.item.getString("ratingKey") }.toSet())
    }

    @Test fun almostFinishedListsShowsWithAFewEpisodesLeft() {
        val pool = listOf(item("1", "Nearly Done", type = "show", leaf = 10, viewedLeaf = 8), item("2", "Just Started", type = "show", leaf = 10, viewedLeaf = 1), item("3", "Untouched", type = "show", leaf = 10))
        val r = rank(pool, "finish")
        assertEquals(listOf("1"), r.map { it.item.getString("ratingKey") })
        assertTrue(r[0].why.contains("2 episodes left"))
    }

    @Test fun comfortRewatchesWantSomethingSeenBeforeAndNotSeenLately() {
        val old = item("1", "Old Favourite", watched = true, rating = 8.4).put("lastViewedAt", System.currentTimeMillis() - 400L * 86_400_000L)
        val recent = item("2", "Watched Yesterday", watched = true, rating = 8.4).put("lastViewedAt", System.currentTimeMillis() - 86_400_000L)
        val unseen = item("3", "Never Seen", rating = 8.4)
        assertEquals(listOf("1"), rank(listOf(old, recent, unseen), "comfort").map { it.item.getString("ratingKey") })
    }

    @Test fun forYouMixesTheHolidayInEveryThirdPlaceAndNeverLetsItTakeOver() {
        val christmas = (1..20).map { item("c$it", "Christmas Film $it", rating = 6.0) }
        val others = (1..20).map { item("o$it", "Drama $it", rating = 9.0) }
        val r = rank(christmas + others, "foryou", date = LocalDate.of(2026, 12, 10)).map { it.item.getString("ratingKey") }
        assertEquals(40, r.size)
        assertEquals(3, r.take(9).count { it.startsWith("c") })
        assertTrue(r.take(9).any { it.startsWith("o") })
    }

    @Test fun holidaySuggestionsCanBeSwitchedOff() {
        val pool = listOf(item("c1", "Christmas Film", rating = 9.0), item("o1", "Drama", rating = 7.0))
        val r = rank(pool, "foryou", date = LocalDate.of(2026, 12, 10), on = false)
        assertFalse(r.any { it.why.contains("Christmas pick") })
    }

    private fun rankWith(pool: List<JSONObject>, o: PicksEngine.Options) = PicksEngine.rank(pool, PicksEngine.Taste.EMPTY, LocalDate.of(2027, 5, 12), 20, o).map { it.item.getString("ratingKey") }

    @Test fun theExtraFiltersNarrowAnyMood() {
        val pool = listOf(
            item("1", "New Comedy", genres = listOf("Comedy"), rating = 8.2, cert = "PG", year = 2026),
            item("2", "Old Comedy", genres = listOf("Comedy"), rating = 6.1, cert = "R", year = 1985),
            item("3", "Grim Drama", type = "show", genres = listOf("Drama"), rating = 8.6, cert = "TV-MA", year = 2020, leaf = 10),
        )
        assertEquals(listOf("1"), rankWith(pool, PicksEngine.Options("foryou", genre = "comedy", minRating = 7.0)))
        assertEquals(listOf("1"), rankWith(pool, PicksEngine.Options("foryou", age = "family")))
        assertEquals(setOf("2", "3"), rankWith(pool, PicksEngine.Options("foryou", age = "adult")).toSet())
        assertEquals(listOf("2"), rankWith(pool, PicksEngine.Options("foryou", era = "classic")))
        assertEquals(listOf("1"), rankWith(pool, PicksEngine.Options("foryou", era = "recent3")))
        assertEquals(listOf("3"), rankWith(pool, PicksEngine.Options("foryou", types = "show")))
    }

    @Test fun theOrderOptionReSortsWhatPassed() {
        val pool = listOf(item("1", "A", minutes = 120, rating = 7.0), item("2", "B", minutes = 80, rating = 9.0), item("3", "C", minutes = 95, rating = 8.0))
        assertEquals(listOf("2", "3", "1"), rankWith(pool, PicksEngine.Options("foryou", sort = "rating")))
        assertEquals(listOf("2", "3", "1"), rankWith(pool, PicksEngine.Options("foryou", sort = "short")))
    }
}
