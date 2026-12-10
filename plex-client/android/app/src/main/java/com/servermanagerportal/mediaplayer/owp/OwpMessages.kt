package com.servermanagerportal.mediaplayer.owp

import org.json.JSONArray
import org.json.JSONObject

class OwpMatch(val state: String, val deltaMs: Long?) {
    fun toJson(): JSONObject = JSONObject().put("state", state).apply { if (deltaMs != null) put("deltaMs", deltaMs) }
}

class OwpParticipant(
    val peerId: String, val name: String, val client: String, val host: Boolean, val connected: Boolean,
    val player: String, val match: OwpMatch?, val offsetMs: Long,
) {
    fun toJson(): JSONObject = JSONObject().put("peerId", peerId).put("name", name).put("client", client).put("host", host)
        .put("connected", connected).put("player", player).put("match", match?.toJson() ?: JSONObject.NULL).put("offsetMs", offsetMs)
}

/** A room snapshot (`room` message or `joined.room`), checked against the schema. */
class OwpRoom(
    val rev: Long, val code: String, val epoch: Long, val phase: String, val positionMs: Long, val atMs: Long, val rate: Double,
    val control: String, val locked: Boolean, val waitingOn: List<String>, val participants: List<OwpParticipant>,
) {
    fun state() = RoomState(phase, positionMs, atMs, rate)

    fun toJson(): JSONObject = JSONObject().put("rev", rev).put("code", code).put("epoch", epoch).put("phase", phase)
        .put("positionMs", positionMs).put("atMs", atMs).put("rate", rate).put("control", control).put("locked", locked)
        .put("waitingOn", JSONArray(waitingOn)).put("participants", JSONArray(participants.map { it.toJson() }))
}

class OwpAction(val kind: String, val by: String?)
class OwpRoomMessage(val room: OwpRoom, val action: OwpAction?)
class OwpJoined(val code: String, val peerId: String, val token: String, val room: OwpRoom, val media: JSONObject?)

/** The checks of what the relay sends (a port of `messages.js`, SDK.md 8). Each parser returns null for a message that fails its schema. */
object OwpMessages {
    private val PEER_ID = Regex("^[A-Za-z0-9_-]{1,16}$")
    private val TOKEN = Regex("^[A-Za-z0-9_-]{43}$")
    private val CODE = Regex("^[${RoomCode.ALPHABET}]{6}$")

    /** The largest offset either way: 7 days (SDK.md 13). */
    const val MAX_OFFSET_MS = 604_800_000L

    private fun get(o: JSONObject, k: String): Any? = if (o.has(k)) o.get(k) else null

    private fun parseMatch(v: Any?): OwpMatch? {
        val o = v as? JSONObject ?: return null
        val state = get(o, "state")
        if (state != "searching" && state != "matched" && state != "mismatched" && state != "unavailable") return null
        if (!o.has("deltaMs")) return OwpMatch(state as String, null)
        return if (OwpJson.isInt(get(o, "deltaMs"))) OwpMatch(state as String, OwpJson.long(get(o, "deltaMs"))) else null
    }

    private fun parseParticipant(v: Any?): OwpParticipant? {
        val o = v as? JSONObject ?: return null
        val peerId = get(o, "peerId") as? String ?: return null
        if (!PEER_ID.matches(peerId)) return null
        val name = get(o, "name"); val client = get(o, "client")
        if (name !is String || OwpText.check(name, 32) != null || client !is String || OwpText.checkClient(client) != null) return null
        val host = get(o, "host") as? Boolean ?: return null
        val connected = get(o, "connected") as? Boolean ?: return null
        val offset = get(o, "offsetMs")
        if (!OwpJson.isInt(offset, -MAX_OFFSET_MS, MAX_OFFSET_MS)) return null
        val player = get(o, "player")
        if (player != "idle" && player != "loading" && player != "ready" && player != "buffering") return null
        var match: OwpMatch? = null
        if (!(o.has("match") && o.isNull("match"))) {
            match = parseMatch(get(o, "match")) ?: return null
        }
        return OwpParticipant(peerId, name, client, host, connected, player as String, match, OwpJson.long(offset))
    }

    fun parseRoom(v: Any?): OwpRoom? {
        val o = v as? JSONObject ?: return null
        val rev = get(o, "rev"); val code = get(o, "code"); val epoch = get(o, "epoch"); val phase = get(o, "phase")
        val positionMs = get(o, "positionMs"); val atMs = get(o, "atMs"); val rate = get(o, "rate")
        val control = get(o, "control"); val locked = get(o, "locked"); val waitingOn = get(o, "waitingOn"); val participants = get(o, "participants")
        if (!OwpJson.isInt(rev, 1) || code !is String || !CODE.matches(code) || !OwpJson.isInt(epoch, 0) ||
            (phase != "idle" && phase != "paused" && phase != "waiting" && phase != "playing") ||
            !OwpJson.isInt(positionMs, 0, OwpMedia.MAX_DURATION_MS) || !OwpJson.isInt(atMs, 0) ||
            rate !is Number || !(rate.toDouble() >= 0.5 && rate.toDouble() <= 2.0) ||
            (control != "host" && control != "everyone") || locked !is Boolean ||
            waitingOn !is JSONArray || participants !is JSONArray || participants.length() == 0) return null
        if (phase == "idle" && OwpJson.long(positionMs) != 0L) return null
        if (phase != "waiting" && waitingOn.length() > 0) return null
        val waiting = LinkedHashSet<String>()
        for (i in 0 until waitingOn.length()) {
            val p = waitingOn.opt(i)
            if (p !is String || !PEER_ID.matches(p) || !waiting.add(p)) return null
        }
        val list = ArrayList<OwpParticipant>()
        for (i in 0 until participants.length()) list.add(parseParticipant(participants.opt(i)) ?: return null)
        if (list.count { it.host } != 1) return null
        return OwpRoom(OwpJson.long(rev), code, OwpJson.long(epoch), phase as String, OwpJson.long(positionMs), OwpJson.long(atMs),
            rate.toDouble(), control as String, locked, waiting.toList(), list)
    }

    /** A `room` message's snapshot and `action`; null when either fails. Its `media` is the party's to check, on a new epoch only. */
    fun parseRoomMessage(m: JSONObject): OwpRoomMessage? {
        val room = parseRoom(m) ?: return null
        if (!m.has("action")) return OwpRoomMessage(room, null)
        val action = m.get("action") as? JSONObject ?: return null
        if (!action.has("by")) return null
        val kind = get(action, "kind")
        if (kind !is String || kind.isEmpty()) return null
        val by = if (action.isNull("by")) null else (get(action, "by") as? String)?.takeIf { PEER_ID.matches(it) } ?: return null
        return OwpRoomMessage(room, OwpAction(kind, by))
    }

    /** A `joined` checked against its schema, room and media included; null when it fails. */
    fun parseJoined(m: JSONObject): OwpJoined? {
        val code = get(m, "code"); val you = get(m, "you") as? JSONObject; val serverTime = get(m, "serverTime")
        if (code !is String || !CODE.matches(code) || you == null || !OwpJson.isInt(serverTime, 0)) return null
        val peerId = get(you, "peerId"); val token = get(you, "token")
        if (peerId !is String || !PEER_ID.matches(peerId) || token !is String || !TOKEN.matches(token)) return null
        val room = parseRoom(get(m, "room"))
        // media: null is "no media"; a descriptor must pass the receive check; absent or anything else fails.
        val mediaRaw = if (m.has("media")) m.get("media") else return null
        val media: JSONObject? = if (mediaRaw == JSONObject.NULL) null else (OwpMedia.received(mediaRaw) ?: return null)
        return if (room == null) null else OwpJoined(code, peerId, token, room, media)
    }

    /** An `error` as (code, message, re); null when the message fails its schema. */
    fun parseRelayError(m: JSONObject): Triple<String, String, String?>? {
        val code = get(m, "code"); val message = get(m, "message")
        if (code !is String || code.isEmpty() || message !is String) return null
        if (!m.has("re")) return null
        val re = if (m.isNull("re")) null else (get(m, "re") as? String ?: return null)
        return Triple(code, message, re)
    }
}
