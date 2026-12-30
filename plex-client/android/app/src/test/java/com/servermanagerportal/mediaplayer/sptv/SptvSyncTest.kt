package com.servermanagerportal.mediaplayer.sptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SptvSyncTest {
    private fun ch(id: String, ms: Long, name: String = id, number: Int = 1) =
        Channel(id, name, number, listOf(Track("A", Order.SEQ_FROM_START)), seed = 1L, updatedMs = ms)

    private fun snap(vararg c: Channel, gone: Map<String, Long> = emptyMap()) = SptvSnapshot(c.toList(), gone)

    @Test fun newerSideWinsAndMissingChannelsTravel() {
        val mine = snap(ch("a", 10, "old"), ch("only-mine", 5, number = 2))
        val theirs = snap(ch("a", 20, "new"), ch("only-theirs", 7, number = 3))
        val p = SptvSync.merge(mine, theirs)
        assertEquals(setOf("a", "only-theirs"), p.saveHere.map { it.id }.toSet())
        assertEquals("new", p.saveHere.first { it.id == "a" }.name)
        assertEquals(listOf("only-mine"), p.sendBack.map { it.id })
        // the other side, comparing the same way, takes only-mine and keeps a
        val q = SptvSync.merge(theirs, mine)
        assertEquals(listOf("only-mine"), q.saveHere.map { it.id })
        assertTrue(q.sendBack.map { it.id }.containsAll(listOf("a", "only-theirs")))
    }

    @Test fun equalTimesChangeNothing() {
        val p = SptvSync.merge(snap(ch("a", 10)), snap(ch("a", 10)))
        assertTrue(p.saveHere.isEmpty() && p.sendBack.isEmpty() && p.deleteHere.isEmpty() && p.goneBack.isEmpty())
    }

    @Test fun deleteWinsOnlyIfNewerAndDoesNotComeBack() {
        // deleted there after my last edit: gone here too
        val p = SptvSync.merge(snap(ch("a", 10)), snap(gone = mapOf("a" to 30L)))
        assertEquals(mapOf("a" to 30L), p.deleteHere)
        // edited here after it was deleted there: the edit survives and goes back
        val q = SptvSync.merge(snap(ch("a", 50)), snap(gone = mapOf("a" to 30L)))
        assertEquals(listOf("a"), q.sendBack.map { it.id })
        assertTrue(q.deleteHere.isEmpty())
        // deleted here and still listed there (older): the delete is sent back
        val r = SptvSync.merge(snap(gone = mapOf("a" to 40L)), snap(ch("a", 10)))
        assertEquals(mapOf("a" to 40L), r.goneBack)
        assertTrue(r.saveHere.isEmpty())
    }

    @Test fun messagesRoundTripAndAreSigned() {
        val s = snap(ch("a", 10, "Name"), gone = mapOf("z" to 99L))
        val body = SptvSync.encode(s, "profile", "dev1")
        val back = SptvSync.decode(body)
        assertEquals("Name", back.channels.single().name)
        assertEquals(10L, back.channels.single().updatedMs)
        assertEquals(mapOf("z" to 99L), back.gone)
        val key = SptvSync.hex(ByteArray(32) { it.toByte() })
        val sig = SptvSync.sign(key, body)
        assertTrue(SptvSync.verify(key, body, sig))
        assertFalse(SptvSync.verify(key, body + " ", sig))
        assertFalse(SptvSync.verify(SptvSync.hex(ByteArray(32) { 1 }), body, sig))
    }

    @Test fun pairingProofAndMaskedKey() {
        val secret = ByteArray(32) { (it * 7).toByte() }
        val masked = SptvSync.mask(secret, "123456", "nonce")
        assertFalse(masked.contentEquals(secret))
        assertArrayEquals(secret, SptvSync.mask(masked, "123456", "nonce"))
        assertFalse(SptvSync.mask(masked, "654321", "nonce").contentEquals(secret))
        assertEquals(SptvSync.proof("123456", "n", "id"), SptvSync.proof("123456", "n", "id"))
        assertFalse(SptvSync.proof("123456", "n", "id") == SptvSync.proof("123457", "n", "id"))
    }

    @Test fun storeStampsDeletesAndRemembersPeers() {
        val m = HashMap<String, String>()
        val kv = object : KeyValueWriter { override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value }; override fun remove(key: String) { m.remove(key) } }
        val st = SptvStore(kv, "p")
        st.save(ch("a", 0), now = 1000)
        assertEquals(1000L, st.channels().single().updatedMs)
        st.save(ch("a", 777), stamp = false)
        assertEquals(777L, st.channels().single().updatedMs) // arrived from another device: keeps its own time
        st.delete("a", now = 2000)
        assertTrue(st.channels().isEmpty())
        assertEquals(mapOf("a" to 2000L), st.gone())
        st.save(ch("a", 0), now = 3000) // made again: no longer deleted
        assertTrue(st.gone().isEmpty())
        st.savePeer(SptvPeer("d1", "Phone", "00ff"))
        st.savePeer(SptvPeer("d1", "Phone 2", "00ff"))
        assertEquals(listOf("Phone 2"), st.peers().map { it.name })
        st.forgetPeer("d1")
        assertTrue(st.peers().isEmpty())
    }

    @Test fun changedRecipeNeedsFreshGuideButRenumberingDoesNot() {
        val a = ch("a", 1)
        assertFalse(SptvSync.needsFreshGuide(a, a.copy(updatedMs = 9, name = "x", number = 4, favorite = true, hidden = true)))
        assertTrue(SptvSync.needsFreshGuide(a, a.copy(tracks = listOf(Track("B", Order.SEQ_FROM_START)))))
    }

    @Test fun peersRememberWhetherTheyAreTvs() {
        val m = HashMap<String, String>()
        val kv = object : KeyValueWriter { override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value }; override fun remove(key: String) { m.remove(key) } }
        val st = SptvStore(kv, "p")
        st.savePeer(SptvPeer("t1", "Living room", "aa", tv = true))
        st.savePeer(SptvPeer("p1", "Phone", "bb"))
        assertEquals(listOf(true, false), st.peers().map { it.tv })
        st.forgetPeer("p1")
        assertTrue(st.peers().single().tv)
    }
}
