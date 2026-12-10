package com.servermanagerportal.mediaplayer.owp

import org.junit.Assert.*
import org.junit.Test

class WatchTogetherLobbyTest {
    private val labels = mapOf("title" to "Join", "busyTitle" to "Connecting", "connecting" to "Please wait")

    @Test fun noPartyShowsJoinForm() {
        val d = WatchTogetherSession.lobby(null, labels)
        assertEquals("", d.getJSONObject("join").getString("code"))
        assertFalse(d.has("room"))
        assertEquals("Join", d.getString("title"))
    }

    @Test fun errorOffersRetry() {
        val d = WatchTogetherSession.lobby(null, labels, "no relay")
        assertEquals("no relay", d.getString("error"))
        assertTrue(d.getBoolean("canRetry"))
    }

    @Test fun noPlayerAttachedBeforeStart() {
        assertNull(WatchTogetherSession.party)
        WatchTogetherSession.playerGone()
    }

    @Test fun failuresReadAsTheirMessage() {
        val e = java.util.concurrent.CompletionException(PartyException("room_not_found", "no such room"))
        assertEquals("no such room", WatchTogetherSession.describeError(e))
        assertEquals("boom", WatchTogetherSession.describeError(RuntimeException("boom")))
    }

    @Test fun leavingWithoutAPartyIsHarmless() {
        WatchTogetherSession.leaveRoom()
        assertTrue(WatchTogetherSession.lobbyNow(labels).has("join"))
    }

    @Test fun refsNameTheirItem() {
        val own = WatchTogetherSession.itemOfRef("6cda09de:846419")!!
        assertEquals("846419", own.getString("ratingKey"))
        assertEquals("6cda09de", own.getString("serverId"))
        assertEquals("7", WatchTogetherSession.itemOfRef(org.json.JSONObject().put("ratingKey", "7"))!!.getString("ratingKey"))
        assertNull(WatchTogetherSession.itemOfRef("nocolon"))
        assertNull(WatchTogetherSession.itemOfRef("a:"))
        assertNull(WatchTogetherSession.itemOfRef(null))
    }

    @Test fun commandsNeedARoom() {
        val e = assertThrows(PartyException::class.java) { WatchTogetherSession.command("pause") }
        assertEquals("not_in_room", e.code)
        assertThrows(PartyException::class.java) { WatchTogetherSession.command("dance") }
    }
}
