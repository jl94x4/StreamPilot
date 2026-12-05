package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class InsightDetailsTest {
    private fun at(y: Int, m: Int, d: Int, h: Int) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private val now = at(2026, 12, 4, 12)
    private val s = mapOf("insightsHours" to "Hours", "insightsMovies" to "Movies", "insightsRewatches" to "Rewatches", "insightsHoursShort" to "{count}h",
        "insightsPlaysShort" to "{count} plays", "insightsEpisodesShort" to "{count} eps", "insightsTitlesShort" to "{count} titles",
        "insightsDetHoursLead" to "{days} days, {films} films", "insightsDetFilms" to "Films", "insightsDetSeries" to "Series", "insightsDetAveragePerTitle" to "Per title",
        "insightsDetWhereTime" to "Where", "insightsDetMostRewatched" to "Most rewatched", "insightsDetRewatchLead" to "{count} again", "insightsDetExtraPlays" to "Extra",
        "insightsFact_oldest" to "Oldest", "insightsDetOldestList" to "Oldest list", "insightsFact_peakHour" to "Peak hour", "insightsDetByHour" to "By hour",
        "insightsGenres" to "Genres", "insightsDetGenresLead" to "{count} genres", "insightsDetGenreCount" to "Genres", "insightsDetTopGenre" to "Top", "insightsDetAllGenres" to "All",
        "insightsDetMostIn" to "Most in {name}")

    private fun movie(key: String, year: Int, minutes: Int, viewed: Long, plays: Int = 1, genres: List<String> = listOf("Drama")) =
        JSONObject().put("ratingKey", key).put("serverId", "s1").put("type", "movie").put("title", "M$key").put("year", year).put("durationMs", minutes * 60_000)
            .put("lastViewedAt", viewed).put("viewCount", plays).put("genres", JSONArray(genres))

    private val items = listOf(movie("1", 1994, 120, at(2026, 12, 1, 20), genres = listOf("Drama", "Crime")), movie("2", 2004, 90, at(2026, 11, 3, 20), plays = 3), movie("3", 1950, 60, at(2026, 12, 2, 9)))
    private val ins = WatchInsights.build(items, now, "en", ZoneOffset.UTC)
    private val d = InsightDetails(s, "en", ZoneOffset.UTC)

    @Test fun insightsKeepEveryTitleTheHoursAndTheBusiestMonth() {
        assertEquals(3, ins.all.size)
        assertEquals(1, ins.hourly[9]); assertEquals(2, ins.hourly[20])
        assertEquals("2026-12", ins.busiestMonthKey)
    }

    @Test fun hoursSheetListsWhereTheTimeWent() {
        val x = d.build("hours", ins)
        assertEquals("Hours", x.title)
        // 120 + 3x90 + 60 = 450m = 7.5h
        assertEquals("7.5h", x.stats[0].second)
        assertEquals("M2", x.sections[0].rows[0].label); assertEquals("4.5h", x.sections[0].rows[0].value); assertEquals("3 plays", x.sections[0].rows[0].sub)
        assertEquals("s1:2", x.sections[0].rows[0].id)
    }

    @Test fun rewatchesAndGenres() {
        val r = d.build("rewatches", ins)
        assertEquals("1 again", r.lead); assertEquals("2", r.stats[1].second)
        val g = d.build("genres", ins)
        assertEquals("Drama", g.stats[1].second)
        assertEquals("Most in Drama", g.sections[1].title)
    }

    @Test fun factsAndTheHourChart() {
        val o = d.build("fact:oldest", ins)
        assertEquals("Oldest", o.title); assertEquals("M3", o.sections[0].rows[0].label)
        assertTrue(o.lead.startsWith("1950"))
        val w = d.build("when", ins)
        assertEquals(24, w.sections[0].columns!!.size)
        assertTrue(w.sections[0].columns!![20].hot)
        assertEquals("20:00", w.stats[2].second)
    }

    @Test fun thePageHasTheRowsAsFocusableBoxes() {
        val page = d.page(d.build("hours", ins), "247 198 0")
        val txt = page.toString()
        assertNotNull(page.optBoolean("reset"))
        assertTrue(page.getBoolean("reset"))
        assertTrue(txt.contains("\"key\":\"row~0~s1:2\""))
        assertTrue(txt.contains("WHERE"))
        val w = d.page(d.build("when", ins), "247 198 0").toString()
        assertTrue(w.contains("\"key\":\"cols~0\"") && w.contains("\"key\":\"info~1~0\""))
    }

    @Test fun phonePageHasABackBoxAndNoCentredPanel() {
        val page = d.page(d.build("hours", ins), "247 198 0", org.json.JSONObject().put("phone", true).put("vw", 195))
        assertTrue(page.toString().contains("detail-back"))
        assertTrue(page.getDouble("padL") == 8.0 && page.getDouble("vw") == 195.0)
    }
}
