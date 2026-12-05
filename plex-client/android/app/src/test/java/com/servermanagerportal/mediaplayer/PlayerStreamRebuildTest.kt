package com.servermanagerportal.mediaplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rebuild plan the page's `onStreamChange` followed, and the `/play` query it sent. */
class PlayerStreamRebuildTest {
    @Test fun seekAndTrackSwitchesAreNotRebuilt() {
        assertNull(PlayerStreamRebuild.attempts("original", false, "seek"))
        assertNull(PlayerStreamRebuild.attempts("720-4", true, "tracks"))
    }

    @Test fun aCappedQualityStaysOnHlsWithTheReusedSession() {
        val plan = PlayerStreamRebuild.attempts("720-4", true, null)!!
        assertEquals(listOf(PlayerStreamRebuild.Attempt(true, false, 0)), plan)
    }

    @Test fun directPlayPickingAQualityUsesTheDefaultDelivery() {
        assertEquals(listOf(PlayerStreamRebuild.Attempt(false, false, 0)), PlayerStreamRebuild.attempts("1080-12", false, null))
    }

    @Test fun backToOriginalFromHlsStartsFreshThenRetriesThenRemuxes() {
        val plan = PlayerStreamRebuild.attempts("original", true, null)!!
        assertEquals(PlayerStreamRebuild.Attempt(false, true, 0), plan[0])
        assertEquals(listOf(250L, 600L), plan.filter { it.waitMs > 0 }.map { it.waitMs })
        assertTrue(plan.last().hls && plan.last().freshSession)
        assertEquals(4, plan.size)
    }

    @Test fun anUnseekableFileGoesStraightToHlsWithoutTheDirectRetries() {
        val plan = PlayerStreamRebuild.attempts("original", false, "unseekable")!!
        assertEquals(listOf(PlayerStreamRebuild.Attempt(true, false, 0), PlayerStreamRebuild.Attempt(true, true, 0)), plan)
    }

    @Test fun theQueryCarriesTheTracksOffsetAndSession() {
        val q = PlayerStreamRebuild.playQuery(61000, "", 1, "a42", "s7", "srv", true, "abc-1")
        for (want in listOf("client=android", "offsetMs=61000", "qualityId=original", "mediaIndex=1", "audioStreamId=42", "subtitleStreamId=7", "server=srv", "delivery=hls", "sessionId=abc-1", "canPlayNativeHls=1"))
            assertTrue("$want in $q", q.split('&').contains(want))
        val off = PlayerStreamRebuild.playQuery(0, "1080-12", 0, "", "", null, false, null)
        assertTrue(off.contains("subtitleStreamId=0") && !off.contains("audioStreamId") && !off.contains("delivery") && !off.contains("sessionId"))
    }
}
