package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class WatchInsightsTest {
    private fun at(y: Int, m: Int, d: Int, h: Int) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private val now = at(2026, 12, 4, 12)

    private fun movie(key: String, year: Int, minutes: Int, viewed: Long, plays: Int = 1, genres: List<String> = listOf("Drama"), studio: String = "A", rating: Double = 0.0) =
        JSONObject().put("ratingKey", key).put("type", "movie").put("title", "M$key").put("year", year).put("durationMs", minutes * 60_000)
            .put("lastViewedAt", viewed).put("viewCount", plays).put("genres", JSONArray(genres)).put("studio", studio).put("contentRating", "PG")
            .put("countries", JSONArray(listOf("UK"))).apply { if (rating > 0) put("userRating", rating) }

    private fun show(key: String, viewedEps: Int, total: Int, viewed: Long) =
        JSONObject().put("ratingKey", key).put("type", "show").put("title", "S$key").put("viewedLeafCount", viewedEps).put("leafCount", total)
            .put("durationMs", 30 * 60_000).put("lastViewedAt", viewed).put("year", 2015)

    private fun build(items: List<JSONObject>) = WatchInsights.build(items, now, "en", ZoneOffset.UTC)

    @Test fun totalsAndHours() {
        val r = build(listOf(movie("1", 1994, 120, at(2026, 12, 1, 20)), movie("2", 2004, 90, at(2026, 11, 3, 9), plays = 2), show("3", 10, 10, at(2026, 12, 2, 3)), show("4", 3, 8, at(2026, 10, 5, 14))))
        assertEquals(4, r.titles); assertEquals(2, r.movies); assertEquals(2, r.shows)
        assertEquals(13, r.episodes); assertEquals(1, r.rewatches)
        assertEquals(1, r.showsFinished); assertEquals(1, r.showsInProgress)
        // 120m + 2x90m + 13x30m = 690m = 11.5h
        assertEquals(11.5, r.hours, 0.0)
    }

    @Test fun unwatchedAndDuplicatesAreIgnored() {
        val a = movie("1", 2000, 100, at(2026, 12, 1, 10))
        val r = build(listOf(a, JSONObject(a.toString()), movie("2", 2000, 100, 0), JSONObject().put("type", "episode").put("ratingKey", "9").put("lastViewedAt", 5)))
        assertEquals(1, r.titles)
    }

    @Test fun whenYouWatch() {
        val r = build(listOf(movie("1", 2000, 60, at(2026, 12, 1, 20)), movie("2", 2000, 60, at(2026, 12, 8, 21)), movie("3", 2000, 60, at(2026, 12, 2, 6))))
        // Tue 1 Dec 2026, Tue 8 Dec, Wed 2 Dec
        assertEquals(2, r.weekdays[2]); assertEquals(1, r.weekdays[3]); assertEquals(2, r.peakWeekday)
        assertEquals(1, r.partsOfDay[0]); assertEquals(2, r.partsOfDay[2]); assertEquals(2, r.peakPart)
        assertEquals(12, r.months.size); assertEquals("2026-12", r.months.last().key); assertEquals("Dec", r.months.last().label); assertEquals(3, r.months.last().titles)
        assertEquals("2026-01", r.months.first().key)
    }

    @Test fun breakdownsAreRankedAndCapped() {
        val items = (1..8).map { movie("g$it", 1990 + it, 60, at(2026, 12, 1, 10), genres = listOf("G$it"), studio = "S${it % 3}") }
        val r = build(items)
        assertEquals(6, r.genres.size)
        assertEquals("1990s", r.decades.first().first); assertEquals(8, r.decades.sumOf { it.second })
        assertEquals("S1", r.studios.first().first) // S1: 3 titles (1,4,7), S2: 3 (2,5,8), S0: 2 -> first seen wins ties
        assertEquals("PG" to 8, r.certificates.first())
    }

    @Test fun favouritesAndFacts() {
        val r = build(listOf(movie("1", 1950, 100, at(2026, 12, 1, 10), plays = 3, rating = 9.0), movie("2", 2020, 200, at(2026, 12, 2, 10), rating = 7.5), show("3", 20, 20, at(2026, 12, 3, 10))))
        assertEquals("1", r.topRewatched[0].item.optString("ratingKey"))
        assertEquals("1", r.topRated[0].item.optString("ratingKey"))
        assertEquals("3", r.topShows[0].item.optString("ratingKey"))
        val f = r.facts.associateBy { it.id }
        assertEquals("1950", f.getValue("oldest").value); assertEquals("M1", f.getValue("oldest").detail)
        assertEquals("2020", f.getValue("newest").value)
        assertEquals("3h 20m", f.getValue("longest").value)
        assertEquals("S3", f.getValue("binge").value); assertEquals("20", f.getValue("binge").detail)
        assertEquals("December 2026", f.getValue("busiestMonth").value)
        assertEquals("8.3/10", f.getValue("avgRating").value)
        assertTrue(!f.containsKey("days")) // 18.3 hours: under a day, no fact
    }

    @Test fun noFactsFromNothing() {
        val r = build(emptyList())
        assertEquals(0, r.titles); assertNull(r.peakWeekday); assertEquals(emptyList<WatchInsights.Fact>(), r.facts)
    }

    @Test fun numberText() {
        assertEquals("2", WatchInsights.fmt(2.0)); assertEquals("2.5", WatchInsights.fmt(2.5))
    }

    @Test fun countryCodesCountAsTheirName() {
        assertEquals("United Kingdom", WatchInsights.countryName("Gbr"))
        assertEquals("United States of America", WatchInsights.countryName("USA"))
        assertEquals("Canada", WatchInsights.countryName("can"))
        assertEquals("Ireland", WatchInsights.countryName(" Ireland "))
        assertEquals("Xyz", WatchInsights.countryName("Xyz"))
    }
}
