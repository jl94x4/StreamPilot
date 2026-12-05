package com.servermanagerportal.mediaplayer.owp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

// Expected values come from running the TypeScript SDK (openwatchparty 1.1.0) on the same inputs.
class OwpBasicsTest {
    @Test fun codesNormaliseAndFormat() {
        assertEquals("K7MQ2X", RoomCode.normalize("k7m-q2x"))
        assertEquals("K7M-Q2X", RoomCode.format("k7mq2x"))
        assertEquals("K7MQ2X", RoomCode.normalize(" k7 m–q2x "))
        for (bad in listOf("K7MQ2", "K7MQ2XX", "K7MQ20", "K7MQ2I")) {
            try { RoomCode.normalize(bad); fail(bad) } catch (e: PartyException) { assertEquals("invalid_code", e.code) }
        }
    }

    @Test fun routeFindsTheRelayHoldingTheFirstSymbol() {
        val relays = listOf("23456", "789AB")
        assertEquals("789AB", RoomCode.route("8XXXXX", relays) { it })
        assertNull(RoomCode.route("ZXXXXX", relays) { it })
    }

    @Test fun clockMatchesTheSdk() {
        val k = OwpClock()
        k.ping("a", 1000); assertEquals("accepted", k.pong("a", 5600, 1100))
        k.ping("b", 2000); assertEquals("accepted", k.pong("b", 6700, 2040))
        assertEquals(4680L, k.best()!!.offsetMs); assertEquals(40L, k.best()!!.rttMs)
        k.ping("c", 3000); assertEquals("stepped", k.pong("c", 9000, 3010))
        assertEquals(5995L, k.best()!!.offsetMs); assertEquals(10L, k.best()!!.rttMs)
        assertEquals("ignored", k.pong("zz", 1, 2))
    }

    @Test fun clockIgnoresASlowRoundTripAndForgetsOldPings() {
        val k = OwpClock()
        k.ping("a", 0); assertEquals("ignored", k.pong("a", 10, 1500))
        k.ping("old", 0); k.ping("new", 20_000); assertEquals("ignored", k.pong("old", 5, 20_010))
    }

    @Test fun pickMatchesTheSdk() {
        val p = RelayPick.decide(listOf(
            RelayPick.Relay("a", listOf(RelayPick.Answer(10, 40), RelayPick.Answer(60, 30), RelayPick.Answer(90, 50))),
            RelayPick.Relay("b", listOf(RelayPick.Answer(12, 45), RelayPick.Answer(70, 35), RelayPick.Answer(95, 900))),
            RelayPick.Relay("c", emptyList(), 100)))
        assertEquals(100L, p.decidedAtMs)
        assertEquals(listOf(30L, 35L, null), p.rtts.map { it.rttMs })
        assertEquals(listOf("a", "b"), p.picks); assertEquals(listOf("a", "b"), p.order); assertNull(p.error)
        val none = RelayPick.decide(listOf(RelayPick.Relay("a", emptyList()), RelayPick.Relay("b", emptyList())))
        assertEquals(2000L, none.decidedAtMs); assertEquals("unreachable", none.error); assertEquals(emptyList<String>(), none.picks)
        assertEquals(listOf("only"), RelayPick.decide(listOf(RelayPick.Relay("only", emptyList()))).picks)
    }

    @Test fun timelineMatchesTheSdk() {
        assertEquals(2500L, Timeline.roomPosition(RoomState("playing", 1000, 500, 1.5), 60000, 1500))
        assertEquals(7L, Timeline.roomPosition(RoomState("paused", 7, 0, 1.0), 9, 100))
        assertEquals(1200L, Timeline.roomPosition(RoomState("playing", 1000, 500, 1.0), 1200, 5000))
        assertEquals(false, Timeline.isRunning(RoomState("playing", 0, 500, 1.0), 400))
        assertEquals(true, Timeline.isRunning(RoomState("playing", 0, 500, 1.0), 500))
    }

    @Test fun textChecksMatchTheSdk() {
        assertEquals("must be 1–5 characters", OwpText.check("", 5))
        assertEquals("must be 1–5 characters", OwpText.check("abcdef", 5))
        assertEquals("must not hold control or bidi control characters", OwpText.check("a\u0001", 5))
        assertNull(OwpText.check("ok", 5))
        assertEquals("must not hold unpaired surrogates", OwpText.check("a\uD800", 5))
        assertEquals("must be <app>/<version>", OwpText.checkClient("App"))
        assertNull(OwpText.checkClient("App/1"))
        assertEquals("must be <app>/<version>", OwpText.checkClient("/1"))
    }
}
