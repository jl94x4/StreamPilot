package com.servermanagerportal.mediaplayer.data

import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerRepairTest {
    private fun server(id: String) = PlexServer(id, id, "http://$id", "t", null)

    @Before fun start() { ServerRepair.resetForTest() }
    @After fun reset() { ServerRepair.resetForTest() }

    @Test fun noHookMeansNothingChanged() {
        ServerRepair.hook = null
        assertFalse(ServerRepair.attempt(0))
    }

    @Test fun repairRunsAtMostOncePerGap() {
        var runs = 0
        ServerRepair.hook = { runs++; false }
        var clock = 1_000_000L
        ServerRepair.attempt(45_000) { clock }
        ServerRepair.attempt(45_000) { clock + 1000 }
        assertEquals(1, runs)
        ServerRepair.attempt(45_000) { clock + 60_000 }
        assertEquals(2, runs)
    }

    @Test fun anHttpErrorIsNotAnUnreachableServer() {
        assertFalse(ServerRepair.unreachable(PlexHttpException(401, "no")))
        assertTrue(ServerRepair.unreachable(java.net.SocketTimeoutException("x")))
        assertTrue(ServerRepair.unreachable(PlexHttpException(0, "blocked")))
    }

    @Test fun preflightRepairsOnlyWhenAServerDoesNotAnswer() {
        var runs = 0
        ServerRepair.hook = { runs++; true }
        assertFalse(ServerRepair.preflight(listOf(server("a"), server("b")), 200) { _, _ -> true })
        assertEquals(0, runs)
        assertTrue(ServerRepair.preflight(listOf(server("a"), server("b")), 200) { s, _ -> s.id == "a" })
        assertEquals(1, runs)
    }
}
