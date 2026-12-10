package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstRunScreenTest {
    private val strings = mapOf("eyebrow" to "Almost there", "headline1" to "Make Home", "headline2" to "yours.", "of" to "of", "onHome" to "on Home", "continue" to "Continue to Home",
        "heartAll" to "Heart all", "clearAll" to "Clear all", "servers" to "Plex servers", "libraries" to "Home libraries", "empty" to "No libraries")

    private fun keys(node: Any?, out: MutableList<String> = ArrayList()): List<String> {
        when (node) {
            is JSONObject -> { node.optString("key").takeIf { it.isNotEmpty() }?.let { out.add(it) }; node.keys().forEach { keys(node.opt(it), out) } }
            is JSONArray -> for (i in 0 until node.length()) keys(node.opt(i), out)
        }
        return out
    }

    private fun lib(title: String, shown: Boolean) = JSONObject().put("title", title).put("sub", "Movies").put("type", "movie").put("shown", shown)

    @Test fun librariesAndServersAreTappable() {
        val data = JSONObject().put("servers", JSONArray().put(JSONObject().put("id", "a").put("name", "A").put("enabled", true)).put(JSONObject().put("id", "b").put("name", "B").put("enabled", false)))
            .put("libs", JSONArray().put(lib("Films", true)).put(lib("Shows", false)))
        val p = FirstRunScreen().page(data, strings, JSONObject().put("vw", 224))
        assertEquals(listOf("fr-continue", "fr-all", "fr-server~a", "fr-server~b", "fr-lib~0", "fr-lib~1"), keys(p))
        assertTrue(p.toString().contains("1 of 2 on Home") && p.toString().contains("Heart all"))
    }

    @Test fun allShownOffersClearAllAndLoadingHidesLists() {
        val all = FirstRunScreen().page(JSONObject().put("libs", JSONArray().put(lib("Films", true)).put(lib("Shows", true))), strings, JSONObject())
        assertTrue(all.toString().contains("Clear all"))
        val loading = FirstRunScreen().page(JSONObject().put("loading", true), strings, JSONObject())
        assertEquals(listOf("fr-continue"), keys(loading))
    }
}
