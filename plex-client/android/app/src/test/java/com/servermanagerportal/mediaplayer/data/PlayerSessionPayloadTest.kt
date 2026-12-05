package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The player session: title block, cards and settings fields, checked against the strings the page produced. */
class PlayerSessionPayloadTest {
    private val episode = JSONObject("""{"ratingKey":"9","type":"episode","title":"Pilot","showTitle":"Show","parentIndex":1,"index":8,"durationMs":7140000,"originallyAvailableAt":"2024-03-05","grandparentRatingKey":"7","parentRatingKey":"8","chapters":[{"startMs":0,"title":"A"}]}""")
    private val movie = JSONObject("""{"ratingKey":"5","type":"movie","title":"1 Night","year":2016,"durationMs":5400000,"contentRating":"R"}""")

    @Test fun durations() {
        assertEquals("1 hour 59 minutes", PlayerSessionPayload.durationLong(7140000.0))
        assertEquals("1 minute", PlayerSessionPayload.durationLong(60000.0))
        assertEquals("1h 59m", PlayerSessionPayload.durationShort(7140000.0))
        assertEquals("", PlayerSessionPayload.durationShort(0.0))
    }

    @Test fun datesFollowTheUsersFormat() {
        assertEquals("March 5, 2024", PlayerSessionPayload.date("2024-03-05", "long"))
        assertEquals("5th March 2024", PlayerSessionPayload.date("2024-03-05", "ordinal"))
        assertEquals("05/03/2024", PlayerSessionPayload.date("2024-03-05", "numericDMY"))
        assertEquals("2024-03-05", PlayerSessionPayload.date("2024-03-05", "iso"))
        assertEquals("", PlayerSessionPayload.date("nope", "long"))
    }

    @Test fun episodeTitleBlock() {
        assertEquals("S1 · E8 · Pilot · 1 hour 59 minutes\nMarch 5, 2024", PlayerSessionPayload.metaWithDate(episode, "long"))
        val p = PlayerSessionPayload.metaParts(episode, "weekday")!!
        assertEquals("S1 · E8", p.getString("code")); assertEquals("Pilot", p.getString("name"))
        assertEquals(listOf("1h 59m", "March 5, 2024"), (0 until 2).map { p.getJSONArray("details").getString(it) })
    }

    @Test fun movieTitleBlock() {
        assertEquals("1 Night · 1 hour 30 minutes\n2016", PlayerSessionPayload.metaWithDate(movie, "long"))
        assertEquals("[\"2016\",\"1h 30m\",\"R\"]", PlayerSessionPayload.metaParts(movie, "long")!!.getJSONArray("details").toString())
    }

    @Test fun upNextCard() {
        val c = PlayerSessionPayload.card(JSONObject("""{"ratingKey":"10","type":"episode","title":"Two","parentIndex":2,"index":5,"durationMs":2520000,"summary":"x"}"""))
        assertEquals("S2 · E5 · 42m", c.getString("meta"))
        assertEquals("", PlayerSessionPayload.card(null).getString("ratingKey"))
    }

    @Test fun buildCarriesPlayAnswerAndSettings() {
        val play = JSONObject().put("item", episode).put("qualityId", "original").put("audioStreamId", "11").put("mediaIndex", 1)
            .put("playbackMode", "directPlay").put("audioTracks", JSONArray("""[{"id":"11","label":"English","language":"English","languageTag":"en","codec":"ac3","channels":6}]"""))
            .put("subtitles", JSONArray("""[{"id":"12","label":"English (SRT)","language":"English","embeddedOrdinal":0}]"""))
        val settings = PlayerSettingsModel.defaults().put("skipIntroMode", "auto")
        val out = PlayerSessionPayload.build(play, settings, PlayerSessionPayload.Extras(autoplayNext = true))
        assertEquals("7", out.getString("showKey")); assertEquals(1, out.getInt("mediaIndex"))
        assertTrue(out.getBoolean("autoSkipIntro")); assertTrue(out.getBoolean("autoplayNext")); assertTrue(!out.getBoolean("music"))
        assertEquals("en", out.getJSONArray("audioTracks").getJSONObject(0).getString("languageTag"))
        assertEquals("English", out.getJSONArray("subtitles").getJSONObject(0).getString("languageTag"))
        assertEquals("S1 · E8 · Pilot · 1 hour 59 minutes\nMarch 5, 2024", out.getString("meta"))
        assertEquals(1, out.getJSONArray("chapters").length())
    }
}
