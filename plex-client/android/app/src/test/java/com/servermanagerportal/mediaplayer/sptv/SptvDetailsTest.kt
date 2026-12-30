package com.servermanagerportal.mediaplayer.sptv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SptvDetailsTest {
    private class Blobs : SptvBlobs {
        val m = HashMap<String, String>()
        override fun read(name: String) = m[name]
        override fun write(name: String, text: String) { m[name] = text }
        override fun delete(name: String) { m.remove(name) }
    }

    private class Api(val answers: Map<String, String>) : SptvPlexApi {
        val asked = ArrayList<String>()
        override fun get(serverId: String, pathAndQuery: String): JSONObject? { asked.add(pathAndQuery); return answers[pathAndQuery]?.let { JSONObject(it) } }
    }

    private val episode = """{"MediaContainer":{"Metadata":[{"summary":"","contentRating":"gb/15","grandparentRatingKey":"9"}]}}"""
    private val show = """{"MediaContainer":{"Metadata":[{"summary":"The show.","contentRating":"TV-MA","Genre":[{"tag":"Drama"},{"tag":"Horror"},{"tag":"Other"}],"Role":[{"tag":"A"},{"tag":"B"},{"tag":"C"},{"tag":"D"}]}]}}"""

    @Test fun anEpisodeBorrowsItsShowsGenresCastAndSynopsis() {
        val api = Api(mapOf("/library/metadata/1" to episode, "/library/metadata/9" to show))
        val blobs = Blobs()
        val d = SptvDetails(api, blobs, "s", pause = {})
        assertEquals(1, d.fill(listOf("srv" to "1")))
        val got = d.cached("srv", "1")!!
        assertEquals("The show.", got.summary)
        assertEquals("15", got.rating)
        assertEquals(listOf("Drama", "Horror"), got.genres)
        assertEquals(listOf("A", "B", "C"), got.cast)
    }

    @Test fun whatIsSavedIsNotAskedForAgainAndAMissAddsNothing() {
        val api = Api(mapOf("/library/metadata/1" to episode, "/library/metadata/9" to show))
        val d = SptvDetails(api, Blobs(), "s", pause = {})
        d.fill(listOf("srv" to "1"))
        val before = api.asked.size
        assertEquals(0, d.fill(listOf("srv" to "1")))
        assertEquals(before, api.asked.size)
        assertEquals(0, d.fill(listOf("srv" to "404")))
        assertNull(d.cached("srv", "404"))
    }
}
