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
}
