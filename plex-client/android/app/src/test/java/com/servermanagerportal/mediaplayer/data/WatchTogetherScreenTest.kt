package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchTogetherScreenTest {
    private val strings = mapOf("watchTogether" to "Watch Together", "inviteCode" to "Invite code", "copyCode" to "Copy code", "roster" to "In this room", "host" to "Host", "start" to "Start watching")

    private fun keys(node: Any?, out: MutableList<String> = ArrayList()): List<String> {
        when (node) {
            is JSONObject -> { node.optString("key").takeIf { it.isNotEmpty() }?.let { out.add(it) }; node.keys().forEach { keys(node.opt(it), out) } }
            is JSONArray -> for (i in 0 until node.length()) keys(node.opt(i), out)
        }
        return out
    }

    @Test fun roomShowsCodeRosterAndStart() {
        val data = JSONObject().put("title", "Film").put("room", JSONObject().put("code", "ABC123").put("roster", JSONArray()
            .put(JSONObject().put("name", "Sam").put("host", true)).put(JSONObject().put("name", "Pat"))))
        val p = WatchTogetherScreen().page(data, strings, JSONObject().put("vw", 224))
        assertEquals(listOf("wt-back", "wt-copy", "wt-start"), keys(p))
        assertTrue(p.toString().contains("ABC123") && p.toString().contains("Sam") && p.toString().contains("HOST"))
    }

    @Test fun errorOffersRetryOnlyWhenAllowed() {
        val withRetry = WatchTogetherScreen().page(JSONObject().put("error", "Boom").put("canRetry", true), strings, JSONObject())
        assertEquals(listOf("wt-back", "wt-retry"), keys(withRetry))
        val without = WatchTogetherScreen().page(JSONObject().put("error", "Boom"), strings, JSONObject())
        assertEquals(listOf("wt-back"), keys(without))
    }

    @Test fun settingUpListsTheStages() {
        val data = JSONObject().put("busy", true).put("busyTitle", "Setting up").put("stages", JSONArray()
            .put(JSONObject().put("label", "Starting").put("state", "done")).put(JSONObject().put("label", "Router").put("state", "active")))
        val p = WatchTogetherScreen().page(data, strings, JSONObject())
        assertTrue(p.toString().contains("Starting") && p.toString().contains("Router"))
        assertEquals(listOf("wt-back"), keys(p))
    }

    @Test fun joinFormShowsTheCodeFieldAndButton() {
        val p = WatchTogetherScreen().page(JSONObject().put("title", "Join").put("join", JSONObject().put("code", "XY12")), strings + ("join" to "Join"), JSONObject())
        assertEquals(listOf("wt-back", "wt-code", "wt-join"), keys(p))
        assertTrue(p.toString().contains("XY12"))
    }
}
