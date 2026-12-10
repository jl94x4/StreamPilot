package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class StudioScreenTest {
    @Test fun theStudiosTitlesUnderTheStudioHeading() {
        var seen = ""
        val out = StudioScreen({ key, q, alt ->
            seen = key + "|" + q["name"] + "|" + q["section"] + "|" + q["type"] + "|" + alt.joinToString(",")
            JSONObject().put("studio", JSONObject().put("name", "A24"))
                .put("items", JSONArray().put(JSONObject().put("ratingKey", "1").put("title", "X").put("type", "movie")))
        }, { PlayerSettingsModel.defaults() }).load("A24", "A24", "srv::6", "movie", listOf("A24 Films"), "Studio")
        assertEquals("A24|A24|srv::6|movie|A24 Films", seen)
        assertEquals(1, out.getInt("count"))
        assertEquals("A24", out.getJSONObject("title").getString("text"))
        assertEquals("STUDIO", out.getJSONObject("title").getJSONObject("eyebrow").getString("text"))
    }
}
