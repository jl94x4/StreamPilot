package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitleAutoSyncTest {
    @Test fun readsCueStarts() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHello\n\n2\n00:00:05,500 --> 00:00:06,000\nWorld\n"
        assertEquals(listOf(1000L, 5500L), SubtitleAutoSync.parseSrtCueStartsMs(srt))
    }

    @Test fun shortMillisArePadded() {
        assertEquals(listOf(1500L), SubtitleAutoSync.parseSrtCueStartsMs("00:00:01,5 --> 00:00:02,000"))
    }

    @Test fun findsAClearOffset() {
        val cues = listOf(1000L, 5000L, 9000L, 13000L, 17000L)
        assertEquals(800, SubtitleAutoSync.computeOffsetMs(cues, cues.map { it + 800 }))
    }

    @Test fun tooFewCuesGivesZero() {
        assertEquals(0, SubtitleAutoSync.computeOffsetMs(listOf(1000L, 2000L), listOf(1000L, 2000L, 3000L, 4000L)))
    }

    @Test fun noMatchGivesZero() {
        val cues = listOf(1000L, 5000L, 9000L, 13000L, 17000L)
        assertEquals(0, SubtitleAutoSync.computeOffsetMs(cues, listOf(100000L, 200000L, 300000L, 400000L)))
    }
}
