package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerGetCacheTest {
    private var clock = 1000L
    private val cache = PlayerGetCache { clock }
    private val p = "/api/media-player"

    @Test fun onlyTheFourReadRoutesAreCached() {
        assertTrue(cache.cacheable("$p/home", "GET", emptyMap()))
        assertFalse(cache.cacheable("$p/home", "GET", mapOf("full" to "1")))
        assertTrue(cache.cacheable("$p/home-hero", "GET", emptyMap()))
        assertTrue(cache.cacheable("$p/libraries", "GET", emptyMap()))
        assertTrue(cache.cacheable("$p/libraries/3/studios", "GET", emptyMap()))
        assertFalse(cache.cacheable("$p/libraries/3", "GET", emptyMap()))
        assertFalse(cache.cacheable("$p/libraries", "POST", emptyMap()))
    }

    @Test fun anAnswerLivesFortyFiveSeconds() {
        cache.write("k", JSONObject().put("a", 1))
        clock += 45_000
        assertEquals(1, cache.read("k")!!.getInt("a"))
        clock += 1
        assertNull(cache.read("k"))
    }

    @Test fun callersCannotChangeTheStoredAnswer() {
        val data = JSONObject().put("a", 1)
        cache.write("k", data)
        data.put("a", 2)
        cache.read("k")!!.put("a", 3)
        assertEquals(1, cache.read("k")!!.getInt("a"))
    }

    @Test fun keepsFortyAndDropsTheOldest() {
        for (i in 0..40) cache.write("k$i", JSONObject())
        assertNull(cache.read("k0"))
        assertNotNull(cache.read("k1"))
        assertNotNull(cache.read("k40"))
    }

    @Test fun theRightWritesEmptyIt() {
        assertTrue(cache.clears("$p/scrobble/watched", "POST"))
        assertTrue(cache.clears("$p/timeline", "POST"))
        assertTrue(cache.clears("$p/home-hero-config", "PUT"))
        assertTrue(cache.clears("$p/servers", "POST"))
        assertFalse(cache.clears("$p/servers", "GET"))
        assertFalse(cache.clears("$p/rate", "POST"))
    }
}
