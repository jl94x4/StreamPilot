package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemPageTest {
    private fun obj(vararg p: Pair<String, Any>) = JSONObject().also { o -> p.forEach { (k, v) -> o.put(k, v) } }

    private val extras = obj(
        "accent" to "247 198 0", "backdrop" to "http://x/b.jpg", "logo" to "", "title" to "A Film", "premiere" to "", "tagline" to "Tagline here",
        "chips" to JSONArray().put(obj("l" to "2018")).put(obj("l" to "1h 44m")).put(obj("l" to "PG")),
        "pills" to JSONArray().put(obj("k" to "rt", "s" to "85%")).put(obj("k" to "imdb", "s" to "7.1")),
        "summary" to "A story.",
        "actions" to JSONArray().put(obj("key" to "play:1", "label" to "Play", "primary" to true)).put(obj("key" to "watched:1", "label" to "Mark watched")),
        "tech" to JSONArray().put("4K").put("HDR"),
        "rails" to JSONArray().put(obj("title" to "Top Cast", "kind" to "cast", "cards" to JSONArray().put(obj("key" to "9", "img" to "u", "title" to "Actor", "sub" to "Role"))))
            .put(obj("title" to "Related", "kind" to "poster", "cards" to JSONArray().put(obj("key" to "55", "img" to "u2", "title" to "Other", "sub" to "2001", "watched" to true)))),
    )

    @Test fun theMoviePageHasTheBlocksAndKeys() {
        val p = ItemPage().page(extras)
        val t = p.toString()
        assertFalse(p.has("backdrop")) // the picture and fades come from the native details surface
        for (k in listOf("act~play:1", "act~watched:1", "cast~9", "rel~55")) assertTrue(k, t.contains("\"key\":\"$k\""))
        assertTrue(t.contains("\"type\":\"dchips\"") && t.contains("2018") && t.contains("1h 44m") && t.contains("PG"))
        assertTrue(t.contains("\"type\":\"dpills\"") && t.contains("85%") && t.contains("\"url\":\"imdb\""))
        assertTrue(t.contains("A Film") && t.contains("Tagline here") && t.contains("A story.") && t.contains("4K") && t.contains("HDR"))
        assertTrue(p.getBoolean("reset"))
    }

    @Test fun aLogoReplacesTheTitleAndFocusIsPassedOn() {
        val p = ItemPage().page(JSONObject(extras.toString()).put("logo", "http://x/logo.png").put("focusKey", "act~play:1"))
        val t = p.toString()
        assertTrue(t.contains("\"fit\":\"contain\""))
        assertFalse(t.contains("\"text\":\"A Film\""))
        assertEquals("act~play:1", p.getString("focus"))
    }

    @Test fun anEmptyRailIsLeftOut() {
        val e = JSONObject(extras.toString()).put("rails", JSONArray().put(obj("title" to "Nothing", "kind" to "poster", "cards" to JSONArray())))
        assertFalse(ItemPage().page(e).toString().contains("Nothing"))
    }

    @Test fun anEpisodePageHasTabsHeadingAndAnEpisodeRailThatReportsFocus() {
        val e = JSONObject(extras.toString()).put("heading", "Pilot").put("keep", true)
            .put("tabs", JSONArray().put(obj("key" to "show:1", "label" to "Show", "active" to false)).put(obj("key" to "season:2", "label" to "Season 1", "active" to true)))
            .put("episodes", JSONArray().put(obj("key" to "11", "img" to "u", "label" to "E1", "watched" to true)).put(obj("key" to "12", "img" to "u", "label" to "E2")))
        val p = ItemPage().page(e)
        val t = p.toString()
        for (k in listOf("tab~show:1", "tab~season:2", "ep~11", "ep~12")) assertTrue(k, t.contains("\"key\":\"$k\""))
        assertTrue(t.contains("Pilot") && t.contains("\"notify\":true"))
        assertFalse(p.has("reset"))
        assertTrue(t.indexOf("4K   HDR") < t.indexOf("ep~11") && t.indexOf("ep~11") < t.indexOf("act~play:1"))
    }
}
