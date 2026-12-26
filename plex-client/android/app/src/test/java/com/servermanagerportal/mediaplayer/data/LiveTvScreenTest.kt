package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTvScreenTest {
    private val strings = mapOf("liveTv" to "Live TV", "guide" to "Guide", "onNow" to "On Now", "empty" to "No DVR", "onNowEmpty" to "Nothing on now.")

    private fun keys(node: Any?, out: MutableList<String> = ArrayList()): List<String> {
        when (node) {
            is JSONObject -> { node.optString("key").takeIf { it.isNotEmpty() }?.let { out.add(it) }; node.keys().forEach { keys(node.opt(it), out) } }
            is JSONArray -> for (i in 0 until node.length()) keys(node.opt(i), out)
        }
        return out
    }

    private val data = JSONObject()
        .put("now", JSONArray().put(JSONObject().put("k", 0).put("title", "News").put("sub", "30 min left").put("img", "x").put("progress", 0.5)))
        .put("next", JSONArray().put(JSONObject().put("k", 1).put("title", "Film").put("sub", "Starts 21:00").put("img", "y")))

    @Test fun onNowShowsPostersForBothShelves() {
        val p = LiveTvScreen().page(data, strings, JSONObject().put("vw", 224).put("tab", "onnow"))
        assertEquals(listOf("lt-back", "tab~guide", "tab~onnow", "air~0", "air~1"), keys(p))
    }

    @Test fun theTvTabsAreOffered() {
        val tabs = JSONArray().put(JSONObject().put("id", "guide").put("label", "Local")).put(JSONObject().put("id", "pluto").put("label", "Pluto TV"))
            .put(JSONObject().put("id", "onnow").put("label", "On Now"))
        val p = LiveTvScreen().page(data, strings, JSONObject().put("vw", 224).put("tab", "onnow").put("tabs", tabs))
        assertEquals(listOf("lt-back", "tab~guide", "tab~pluto", "tab~onnow", "air~0", "air~1"), keys(p))
    }

    @Test fun errorAndEmptyShowTheMessage() {
        val err = LiveTvScreen().page(JSONObject(), strings, JSONObject().put("state", "error").put("message", "Boom"))
        assertTrue(err.toString().contains("Boom"))
        assertEquals(listOf("lt-back"), keys(err))
        val empty = LiveTvScreen().page(JSONObject(), strings, JSONObject())
        assertTrue(empty.toString().contains("No DVR"))
    }
}
