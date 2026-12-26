package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PlayLogTest {
    private val hour = 60L * 60 * 1000
    private fun entry(key: String, at: Long, usedAt: Long = 0L, usedPos: Long = 0L) =
        PlayLog.Entry(key, "s", "Show", "Title", "S1 · E$key", 1000L, at, usedAt, usedPos)

    @Test fun newestFirstAndOlderThanADayDrops() {
        var list = PlayLog.record(emptyList(), entry("1", 0L), 0L)
        list = PlayLog.record(list, entry("2", 25 * hour), 25 * hour)
        assertEquals(listOf("2"), list.map { it.ratingKey })
    }

    @Test fun whatRanOnItsOwnDoesNotForgetAnEarlierPress() {
        var list = PlayLog.record(emptyList(), entry("1", hour, usedAt = hour, usedPos = 500L), hour)
        list = PlayLog.record(list, entry("2", 2 * hour), 2 * hour)
        list = PlayLog.record(list, entry("1", 3 * hour), 3 * hour)
        assertEquals(listOf("1", "2"), list.map { it.ratingKey })
        assertEquals(500L, list[0].usedPositionMs)
        assertEquals("1", PlayLog.lastUsed(list)?.ratingKey)
    }
}
