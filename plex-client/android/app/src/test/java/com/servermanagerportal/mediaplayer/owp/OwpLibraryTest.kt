package com.servermanagerportal.mediaplayer.owp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replays the cases the app's real owpRoom.ts glue ran (scripts/owp-library-fixtures.mjs) through the Kotlin port: results and the questions asked of the library. */
class OwpLibraryTest {
    private val fx = JSONObject(javaClass.getResourceAsStream("/owp/library.json")!!.readBytes().toString(Charsets.UTF_8))
    private fun cases(k: String) = fx.getJSONArray(k).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun canon(v: Any?) = OwpJson.stringify(v, true)

    /** The scripted library of a case; records each call in the shape the script recorded it. */
    private class Fake(val lib: JSONObject, val calls: JSONArray) : OwpLibrary {
        override fun resolveLocal(guids: List<String>, tmdbId: Long?, year: Int?, title: String?, mediaType: String): JSONObject? {
            val q = JSONObject().put("guids", JSONArray(guids)).put("tmdbId", tmdbId ?: JSONObject.NULL).put("year", year ?: JSONObject.NULL)
            if (title != null) q.put("title", title)
            q.put("mediaType", mediaType)
            calls.put(JSONArray().put("local").put(q))
            if (lib.optBoolean("throwLocal")) throw RuntimeException("boom")
            val local = lib.optJSONArray("local") ?: JSONArray()
            for (i in 0 until local.length()) {
                val e = local.getJSONObject(i)
                val eg = e.optJSONArray("guids")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
                if (guids.any { it in eg } || (e.has("title") && title != null && e.getString("title").equals(title, true) && e.optString("type") == mediaType)) return JSONObject(e.getJSONObject("item").toString())
            }
            return null
        }
        override fun page(ratingKey: String, serverId: String?, core: Boolean): JSONObject {
            val opts = JSONObject()
            if (core) opts.put("core", true)
            opts.put("serverId", serverId ?: JSONObject.NULL)
            calls.put(JSONArray().put("page").put(ratingKey).put(opts))
            val p = lib.optJSONObject("pages")?.optJSONObject(ratingKey) ?: throw RuntimeException("no page")
            return JSONObject(p.toString())
        }
    }

    @Test fun describeMatchesTheApp() {
        var described = 0
        for (c in cases("describe")) {
            val calls = JSONArray()
            val got = OwpRoomGlue.describe(JSONObject(c.getJSONObject("item").toString()), Fake(c.getJSONObject("lib"), calls))
            val want = if (c.isNull("out")) null else c.getJSONObject("out")
            assertEquals(c.getString("name"), canon(want), canon(got))
            assertEquals(c.getString("name") + " calls", canon(c.getJSONArray("calls")), canon(calls))
            if (got != null) described++
        }
        assertTrue(described >= 15)
    }

    @Test fun resolverMatchesTheApp() {
        var hits = 0
        for (c in cases("resolve")) {
            val calls = JSONArray()
            val out = ArrayList<List<Candidate>>()
            OwpLibraryResolver(Fake(c.getJSONObject("lib"), calls), executor = { it() }).resolve(JSONObject(c.getJSONObject("media").toString()), OwpSignal()) { l, _ -> out.add(l!!) }
            val got = JSONArray().apply {
                out.single().forEach { cand -> put(JSONObject().put("id", cand.id).put("ref", cand.ref).apply { if (cand.durationMs != null) put("durationMs", cand.durationMs.toLong()) }) }
            }
            assertEquals(c.getString("name"), canon(c.getJSONArray("out")), canon(got))
            assertEquals(c.getString("name") + " calls", canon(c.getJSONArray("calls")), canon(calls))
            if (got.length() > 0) hits++
        }
        assertTrue(hits >= 5)
    }

    @Test fun anAbortedLookupSaysNothing() {
        val signal = OwpSignal()
        var called = false
        val lib = object : OwpLibrary {
            override fun resolveLocal(guids: List<String>, tmdbId: Long?, year: Int?, title: String?, mediaType: String): JSONObject? { signal.abort(); return null }
            override fun page(ratingKey: String, serverId: String?, core: Boolean) = JSONObject()
        }
        OwpLibraryResolver(lib, executor = { it() }).resolve(JSONObject().put("kind", "movie").put("title", "x"), signal) { _, _ -> called = true }
        assertTrue(!called)
    }
}
