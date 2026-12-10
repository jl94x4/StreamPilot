package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InsightsScreenTest {
    private val strings = mapOf("navInsights" to "Insights", "insightsBasedOn" to "Based on {count} titles.", "insightsSelectHint" to "Select a box.", "insightsHours" to "Hours watched",
        "insightsEmpty" to "Nothing yet", "insightsGenres" to "Your genres", "insightsHoursShort" to "{count} h", "insightsWhen" to "When you watch", "insightsFacts" to "Facts",
        "insightsFact_oldest" to "Oldest", "insightsTopRated" to "Top rated", "insightsRecent" to "Recently watched")

    private fun movie(k: String) = JSONObject().put("ratingKey", k).put("type", "movie").put("title", "T$k").put("year", 1999).put("durationMs", 3_600_000).put("genres", JSONArray(listOf("Drama")))
        .put("lastViewedAt", 1_764_000_000_000L).put("viewCount", 1).put("userRating", 8.0).put("img", "http://x/$k.jpg").put("watched", true)

    @Test fun emptyHistoryGivesTheEmptyMessage() {
        val p = InsightsScreen().page(emptyList(), strings, "en", JSONObject())
        assertTrue(p.toString().contains("Nothing yet"))
        assertEquals(61.0, p.getDouble("padL"), 0.0)
    }

    @Test fun aPageHasTilesCardsFactsAndRails() {
        val groups = JSONArray().put(JSONObject().put("label", "This week").put("cards", JSONArray().put(JSONObject().put("key", "1").put("img", "u").put("title", "T1"))))
        val p = InsightsScreen().page(listOf(movie("1"), movie("2")), strings, "en", JSONObject().put("groups", groups)).toString()
        for (k in listOf("tile~hours", "tile~titles", "card~genres", "card~when", "fact~oldest", "rail~1", "rail~2")) assertTrue(k, p.contains("\"key\":\"$k\""))
        assertTrue(p.contains("Based on 2 titles. Select a box."))
        assertTrue(p.contains("Recently watched") && p.contains("This week"))
    }

    @Test fun historyGroupsLikeTheWebPage() {
        val zone = java.time.ZoneOffset.UTC
        fun ms(y: Int, m: Int, d: Int, h: Int) = java.time.ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()
        val now = ms(2026, 12, 20, 12)
        fun at(k: String, t: Long) = JSONObject().put("ratingKey", k).put("title", "T$k").put("lastViewedAt", t)
        val words = mapOf("historyToday" to "Today", "historyYesterday" to "Yesterday", "historyThisWeek" to "This week", "historyThisMonth" to "This month")
        val items = listOf(at("old", ms(2026, 9, 3, 9)), at("a", ms(2026, 12, 20, 1)), at("b", ms(2026, 12, 19, 23)), at("c", ms(2026, 12, 15, 5)), at("d", ms(2026, 12, 2, 5)), at("z", 0))
        val g = InsightsScreen().groupHistory(items, words, "en", now, zone)
        assertEquals(listOf("Today", "Yesterday", "This week", "This month", "September 2026"), (0 until g.length()).map { g.getJSONObject(it).getString("label") })
        assertEquals("a", g.getJSONObject(0).getJSONArray("cards").getJSONObject(0).getString("key"))
        // c (15 Dec) is inside the six days before today
        assertEquals(1, g.getJSONObject(2).getJSONArray("cards").length())
    }
}
