package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSelectionTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private fun store(): Mem = Mem().also {
        it.put(MirroredPlexState.KEY_SERVERS, """{"servers":[
            {"id":"a","name":"A","uri":"https://a:1","accessToken":"ta"},
            {"id":"b","name":"B","uri":"https://b:1","accessToken":"tb"}],"enabledIds":[]}""")
    }

    private fun ids(vararg v: String) = JSONObject().put("enabledIds", JSONArray(v.toList()))

    @Test fun choosingOneServerTurnsTheOtherOffAndMovesThePrimary() {
        val s = store(); var changed = 0
        val out = ServerSelection(s) { changed++ }.save(ids("b"))
        assertEquals(listOf(true, false).reversed(), out.getJSONArray("servers").let { a -> (0 until a.length()).map { a.getJSONObject(it).getBoolean("enabled") } })
        assertEquals("b", JSONObject(s.get(MirroredPlexState.KEY_SERVER)!!).getString("id"))
        assertEquals(1, changed)
    }

    @Test fun unknownIdsAreDroppedAndEmptyMeansAll() {
        val s = store()
        val out = ServerSelection(s).save(ids("zzz"))
        assertTrue((0 until 2).all { out.getJSONArray("servers").getJSONObject(it).getBoolean("enabled") })
        assertEquals(0, JSONObject(s.get(MirroredPlexState.KEY_SERVERS)!!).getJSONArray("enabledIds").length())
        assertEquals("a", JSONObject(s.get(MirroredPlexState.KEY_SERVER)!!).getString("id"))
    }

    @Test fun aMissingListIsTheSameAsEmpty() {
        val out = ServerSelection(store()).save(JSONObject())
        assertEquals(2, out.getJSONArray("servers").length())
    }
}
