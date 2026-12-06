package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ItemHubTest {
    private val t: (String, Map<String, Any?>) -> String = { k, v -> k + v.toString() }
    private val env = ItemChips.Env(t, "en", "iso", LocalDate.of(2026, 12, 6))

    @Test fun spoilersOnlyForUnwatchedEpisodesOfMarkedShows() {
        val shows = JSONArray("""["10"]""")
        assertEquals(true, ItemHub.hideSpoilers(shows, JSONObject("""{"type":"episode","grandparentRatingKey":"10"}""")))
        assertEquals(false, ItemHub.hideSpoilers(shows, JSONObject("""{"type":"episode","watched":true,"grandparentRatingKey":"10"}""")))
        assertEquals(false, ItemHub.hideSpoilers(shows, JSONObject("""{"type":"episode","grandparentRatingKey":"11"}""")))
        assertEquals(false, ItemHub.hideSpoilers(shows, JSONObject("""{"type":"season"}""")))
    }

    @Test fun episodeChips() {
        val item = JSONObject("""{"contentRating":"TV-14"}""")
        val hub = JSONObject("""{"type":"episode","parentIndex":1,"index":3,"originallyAvailableAt":"2020-02-03","durationMs":1500000,"audienceRating":8.1}""")
        val c = ItemHub.chips(item, hub, env)
        assertEquals(listOf("S1 · E3", "TV-14", "2020-02-03", "25m", "8.1"), (0 until c.length()).map { c.getJSONObject(it).getString("l") })
    }

    @Test fun tabsAndSeasonLabels() {
        val seasons = listOf(JSONObject("""{"ratingKey":"2","index":0}"""), JSONObject("""{"ratingKey":"3","index":1}"""))
        val tabs = ItemHub.tabs("1", seasons, "3", t)
        assertEquals(listOf("show:1", "season:2", "season:3"), (0 until tabs.length()).map { tabs.getJSONObject(it).getString("key") })
        assertEquals("common.specials{}", tabs.getJSONObject(1).getString("label"))
        assertEquals(true, tabs.getJSONObject(2).getBoolean("active"))
    }

    @Test fun castPutsGuestsFirstWithoutDuplicates() {
        val hub = JSONObject("""{"guestStars":[{"name":"Ann"}],"cast":[{"name":"ann"},{"name":"Bob","role":"X"}]}""")
        val c = ItemHub.cast(hub)
        assertEquals(listOf("Ann", "Bob"), (0 until c.length()).map { c.getJSONObject(it).getString("title") })
    }
}
