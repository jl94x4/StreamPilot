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

    @Test fun aPlaylistOfEpisodesGetsStillsLandscapeCardsAndEpisodeCaptions() {
        val rows = JSONArray()
            .put(JSONObject().put("ratingKey", "e1").put("title", "Big Brother").put("showTitle", "Only Fools and Horses").put("type", "episode").put("parentIndex", 1).put("index", 1)
                .put("thumb", "https://pms/photo/:/transcode?url=%2Flibrary%2Fmetadata%2Fe1%2Fthumb&width=300&height=450"))
            .put(JSONObject().put("ratingKey", "e2").put("title", "Dates").put("showTitle", "Only Fools and Horses").put("type", "episode").put("thumb", ""))
        val out = CollectionScreen({ _, _ -> JSONObject() }, { PlayerSettingsModel.defaults() }).fromItems(Js.list(rows), "Bed", "Playlists", false)
        val cards = out.getJSONArray("cards")
        assertEquals("S1 · E1 · Big Brother", cards.getJSONObject(0).getString("title"))
        assertEquals("Only Fools and Horses", cards.getJSONObject(0).getString("sub"))
        assertEquals("Dates", cards.getJSONObject(1).getString("title"))
        assertEquals("Only Fools and Horses", cards.getJSONObject(1).getString("sub"))
        assertTrue(cards.getJSONObject(0).getString("img").contains("width=426") && cards.getJSONObject(0).getString("img").contains("height=240"))
        assertEquals(59.5, out.getJSONObject("layout").getDouble("posterH"), 0.0)
    }

    @Test fun aMixedPlaylistStaysPortrait() {
        val rows = JSONArray().put(JSONObject().put("ratingKey", "m").put("title", "Film").put("type", "movie"))
            .put(JSONObject().put("ratingKey", "e").put("title", "Ep").put("showTitle", "Show").put("type", "episode"))
        val out = CollectionScreen({ _, _ -> JSONObject() }, { PlayerSettingsModel.defaults() }).fromItems(Js.list(rows), "Mix", "Playlists", false)
        assertEquals(158.5, out.getJSONObject("layout").getDouble("posterH"), 0.0)
    }
}
