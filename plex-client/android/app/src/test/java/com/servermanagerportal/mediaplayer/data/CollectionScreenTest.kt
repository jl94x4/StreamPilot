package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionScreenTest {
    private fun page(vararg titles: String) = JSONObject().put("item", JSONObject().put("title", "Newly Released"))
        .put("children", JSONArray(titles.mapIndexed { i, t -> JSONObject().put("ratingKey", "k$i").put("title", t).put("type", "movie").put("year", 2026) }))

    @Test fun cardsAndTheTwoLineHeading() {
        var asked = ""
        val out = CollectionScreen({ key, q -> asked = key + "|" + q["section"]; page("A", "B") }, { PlayerSettingsModel.defaults() }).load("77", "srv::6")
        assertEquals("77|srv::6", asked)
        assertEquals(2, out.getInt("count"))
        val t = out.getJSONObject("title")
        assertEquals("Newly Released", t.getString("text"))
        assertEquals(19.15, t.getDouble("y"), 0.0)
        val e = t.getJSONObject("eyebrow")
        assertEquals("COLLECTIONS", e.getString("text"))
        assertEquals(11.65, e.getDouble("y"), 0.0)
        assertEquals("#F7C600", e.getString("color"))
    }

    @Test fun theGridStartsLowerThanTheWatchlistsAndKeepsItsColumns() {
        val out = CollectionScreen({ _, _ -> page("A") }, { PlayerSettingsModel.defaults() }).load("77", "", menuOpen = true)
        val l = out.getJSONObject("layout")
        assertEquals(48.9, l.getDouble("padT"), 0.0)
        assertEquals(7, l.getInt("cols"))
        assertEquals(8, out.getJSONObject("layouts").getJSONObject("closed").getInt("cols"))
    }

    @Test fun anEmptyCollectionHasNoCards() {
        val out = CollectionScreen({ _, _ -> page() }, { PlayerSettingsModel.defaults() }).load("77", "")
        assertEquals(0, out.getInt("count"))
        assertTrue(!out.getBoolean("music"))
    }
}
