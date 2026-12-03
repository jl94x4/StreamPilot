package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The two small stores `PlayerMemoryTest`'s recording does not cover (read the way `playerMemory.ts` / `plexDirect.ts` do). */
class PlayerMemoryStoresTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private fun memory(vararg rows: Pair<String, String>) = PlayerMemory(Mem().also { m -> rows.forEach { m.put(it.first, it.second) } }, "")

    @Test fun playbackDefaultsWhenNothingIsSaved() {
        val p = memory().localPlayback()
        assertEquals(1.0, p.volume, 0.0); assertFalse(p.muted); assertEquals(1.0, p.speed, 0.0)
    }

    @Test fun playbackValuesAreClamped() {
        val p = memory(PlayerMemory.LOCAL_PLAYBACK to """{"volume":4,"muted":true,"speed":9}""").localPlayback()
        assertEquals(1.0, p.volume, 0.0); assertTrue(p.muted); assertEquals(3.0, p.speed, 0.0)
        val q = memory(PlayerMemory.LOCAL_PLAYBACK to """{"volume":-2,"speed":0.01}""").localPlayback()
        assertEquals(0.0, q.volume, 0.0); assertEquals(0.25, q.speed, 0.0)
    }

    @Test fun playbackJunkReadsAsDefaultsAndZeroSpeedToo() {
        val p = memory(PlayerMemory.LOCAL_PLAYBACK to """{"volume":"loud","muted":"yes","speed":0}""").localPlayback()
        assertEquals(1.0, p.volume, 0.0); assertFalse(p.muted); assertEquals(1.0, p.speed, 0.0)
        assertEquals(1.0, memory(PlayerMemory.LOCAL_PLAYBACK to "not json").localPlayback().volume, 0.0)
    }

    @Test fun tmdbKeyIsTrimmedAndTheMaskIsIgnored() {
        assertEquals("abc123", memory(PlayerMemory.TMDB_API_KEY to "  abc123 ").tmdbApiKey())
        assertEquals("", memory(PlayerMemory.TMDB_API_KEY to "********").tmdbApiKey())
        assertEquals("", memory().tmdbApiKey())
    }
}
