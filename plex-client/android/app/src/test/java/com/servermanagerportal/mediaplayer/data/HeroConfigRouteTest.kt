package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroConfigRouteTest {
    private class Mem(vararg pairs: Pair<String, String>) : KeyValueStore {
        val map = linkedMapOf(*pairs)
        override fun get(key: String) = map[key]
    }

    private fun cfg(raw: String?) = NativeSettings(Mem(*listOfNotNull(raw?.let { "p.plexClient.homeHeroConfig" to it }).toTypedArray()), "p.").heroConfig()

    @Test fun readsTheStoredConfigLikeReadHeroConfig() {
        val c = cfg("""{"mode":"seasonal_nye","seasonalInWindowOnly":true,"continueWatchingSeasonPoster":true,"extra":1}""")
        assertEquals("seasonal_nye", c.getString("mode")); assertTrue(c.getBoolean("seasonalInWindowOnly")); assertTrue(c.getBoolean("continueWatchingSeasonPoster"))
        assertEquals(3, c.length())
    }

    @Test fun unknownModeUnreadableAndMissingReadAsTheDefaults() {
        for (raw in listOf("""{"mode":"nope"}""", "not json", null)) {
            val c = cfg(raw)
            assertEquals("trending_week", c.getString("mode")); assertEquals(false, c.getBoolean("seasonalInWindowOnly")); assertEquals(false, c.getBoolean("continueWatchingSeasonPoster"))
        }
    }

    private fun put(stored: String?, body: String) = NativeSettings(Mem(*listOfNotNull(stored?.let { "p.plexClient.homeHeroConfig" to it }).toTypedArray()), "p.")
        .writeHeroConfig(org.json.JSONObject(body))

    @Test fun putKeepsTheStoredModeForAnUnknownOneAndSetsTheSwitchesOnlyOnTrue() {
        val r = put("""{"mode":"seasonal_nye","seasonalInWindowOnly":true}""", """{"mode":"nope","seasonalInWindowOnly":"true","continueWatchingSeasonPoster":true}""")
        assertEquals("seasonal_nye", r.getString("mode")); assertEquals(false, r.getBoolean("seasonalInWindowOnly")); assertTrue(r.getBoolean("continueWatchingSeasonPoster"))
        assertTrue(r.getBoolean("saved"))
    }

    @Test fun putHandsTheStoredKeyBackInWrites() {
        val r = put(null, """{"mode":"continue_watching"}""")
        assertEquals("continue_watching", r.getString("mode"))
        val stored = org.json.JSONObject(r.getJSONObject("_writes").getString("plexClient.homeHeroConfig"))
        assertEquals("continue_watching", stored.getString("mode")); assertEquals(3, stored.length())
    }
}
