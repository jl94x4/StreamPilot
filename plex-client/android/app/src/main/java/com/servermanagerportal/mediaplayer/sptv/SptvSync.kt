package com.servermanagerportal.mediaplayer.sptv

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A device this one syncs with: its id, a name to show and the shared secret agreed when pairing. */
data class SptvPeer(val id: String, val name: String, val key: String, val tv: Boolean = false)

/** What a device holds: its channels and the ones it deleted (id to when). */
data class SptvSnapshot(val channels: List<Channel>, val gone: Map<String, Long>)

/**
 * Keeping channels the same on two devices. Each channel carries when it was last changed; a deleted one is remembered with when. For every channel
 * the newer side wins. Only recipes travel (never a guide, a login or watch history). Messages are signed with the secret agreed when pairing.
 */
object SptvSync {
    /** What each side must do after comparing. */
    class Plan(val saveHere: List<Channel>, val deleteHere: Map<String, Long>, val sendBack: List<Channel>, val goneBack: Map<String, Long>)

    private class Version(val ms: Long, val channel: Channel?)

    private fun version(s: SptvSnapshot, id: String): Version? {
        val c = s.channels.firstOrNull { it.id == id }
        val g = s.gone[id]
        return when {
            c != null && (g == null || c.updatedMs >= g) -> Version(c.updatedMs, c)
            g != null -> Version(g, null)
            else -> null
        }
    }

    /** Compares [mine] with [theirs]: what to take from them, and what to send them. The same time on both means nothing to do. */
    fun merge(mine: SptvSnapshot, theirs: SptvSnapshot): Plan {
        val saveHere = ArrayList<Channel>(); val deleteHere = HashMap<String, Long>()
        val sendBack = ArrayList<Channel>(); val goneBack = HashMap<String, Long>()
        val ids = (mine.channels.map { it.id } + mine.gone.keys + theirs.channels.map { it.id } + theirs.gone.keys).toSet()
        for (id in ids) {
            val a = version(mine, id); val b = version(theirs, id)
            when {
                a == null && b == null -> Unit
                b != null && (a == null || b.ms > a.ms) -> if (b.channel != null) saveHere.add(b.channel) else deleteHere[id] = b.ms
                a != null && (b == null || a.ms > b.ms) -> if (a.channel != null) sendBack.add(a.channel) else goneBack[id] = a.ms
            }
        }
        return Plan(saveHere, deleteHere, sendBack, goneBack)
    }

    /** True when two copies of a channel differ in more than where and how it is listed, so the guide made from the old one no longer fits. */
    fun needsFreshGuide(old: Channel, new: Channel): Boolean {
        fun core(c: Channel) = c.copy(updatedMs = 0, name = "", number = 0, favorite = false, hidden = false)
        return core(old) != core(new)
    }

    // ---- messages ----

    fun encode(s: SptvSnapshot, scope: String, from: String): String = JSONObject().put("scope", scope).put("from", from)
        .put("channels", JSONArray(s.channels.map { SptvJson.channel(it) }))
        .put("gone", JSONObject().also { o -> s.gone.forEach { (k, v) -> o.put(k, v) } }).toString()

    fun decode(body: String): SptvSnapshot {
        val o = JSONObject(body)
        val a = o.optJSONArray("channels") ?: JSONArray()
        val g = o.optJSONObject("gone") ?: JSONObject()
        return SptvSnapshot((0 until a.length()).map { SptvJson.channel(a.getJSONObject(it)) }, g.keys().asSequence().associateWith { g.getLong(it) })
    }

    fun encodePlan(p: Plan, scope: String, from: String): String = encode(SptvSnapshot(p.sendBack, p.goneBack), scope, from)

    // ---- signing and pairing ----

    fun hmac(key: ByteArray, text: String): ByteArray = Mac.getInstance("HmacSHA256").also { it.init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(text.toByteArray(Charsets.UTF_8))
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    fun sign(secretHex: String, body: String): String = hex(hmac(unhex(secretHex), body))
    fun verify(secretHex: String, body: String, sig: String): Boolean = MessageDigest.isEqual(sign(secretHex, body).toByteArray(), sig.lowercase().toByteArray())

    /** What the pairing device sends to show it knows the code shown on the other one. */
    fun proof(code: String, nonce: String, id: String) = hex(hmac(code.toByteArray(), "pair|$nonce|$id"))

    /** The new secret, hidden for the trip with a key made from the code (only the device that knows the code can read it). Applying it twice undoes it. */
    fun mask(secret: ByteArray, code: String, nonce: String): ByteArray {
        val pad = hmac(code.toByteArray(), "key|$nonce")
        return ByteArray(secret.size) { (secret[it].toInt() xor pad[it % pad.size].toInt()).toByte() }
    }
}
