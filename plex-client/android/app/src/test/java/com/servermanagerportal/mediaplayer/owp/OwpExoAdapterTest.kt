package com.servermanagerportal.mediaplayer.owp

import org.junit.Assert.*
import org.junit.Test

class OwpExoAdapterTest {
    private class Fake(var snap: PlayerSnapshot) : OwpPlayback {
        val log = ArrayList<String>()
        override val snapshot get() = snap
        override fun setPlayWhenReady(play: Boolean, done: (Throwable?) -> Unit) { log.add("pwr=$play"); done(null) }
        override fun seekTo(positionMs: Long, done: (Throwable?) -> Unit) { log.add("seek=$positionMs"); done(null) }
        override fun setSpeed(speed: Double, done: (Throwable?) -> Unit) { log.add("speed=$speed"); done(RuntimeException("x")) }
    }
    private fun snap(pos: Long, at: Long, play: Boolean = true, buf: Boolean = false, speed: Double = 1.0, dur: Long = 0) =
        PlayerSnapshot(pos, at, play, buf, false, speed, dur, true)

    @Test fun extrapolatesOnlyWhilePlaying() {
        var now = 1000L
        val f = Fake(snap(5000, 1000, speed = 2.0))
        val a = OwpExoAdapter(f) { now }
        now = 1500
        assertEquals(6000.0, a.positionMs, 0.0)
        f.snap = snap(5000, 1000, play = false); assertEquals(5000.0, a.positionMs, 0.0)
        f.snap = snap(5000, 1000, buf = true); assertEquals(5000.0, a.positionMs, 0.0)
        assertFalse(a.buffering.not() && false)
        assertTrue(a.buffering)
        assertNull(a.durationMs)
        f.snap = snap(0, 0, dur = 90000); assertEquals(90000.0, a.durationMs!!, 0.0)
    }

    @Test fun commandsMarkRemoteWindowAndReportErrors() {
        var now = 0L
        val f = Fake(snap(0, 0, play = false))
        val a = OwpExoAdapter(f) { now }
        assertFalse(a.applyingRemote)
        var err: Throwable? = null
        a.seek(12345.9) { }
        assertEquals(listOf("seek=12345"), f.log)
        assertTrue(a.applyingRemote)
        now = 599; assertTrue(a.applyingRemote)
        now = 601; assertFalse(a.applyingRemote)
        a.setRate(1.5) { err = it }
        assertNotNull(err)
        assertTrue(a.paused)
        assertEquals(700.0, a.seekAccuracyMs, 0.0)
    }
}
