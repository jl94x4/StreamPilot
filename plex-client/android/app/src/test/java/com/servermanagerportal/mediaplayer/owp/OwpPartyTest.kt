package com.servermanagerportal.mediaplayer.owp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Replays the scripted sessions the TypeScript WatchParty ran (scripts/owp-party-fixtures.mjs) through the Kotlin port, entry by entry. */
class OwpPartyTest {
    private class Timer(val due: Long, val order: Int, val task: () -> Unit) { var live = true }
    private class Sock(val index: Int, val events: OwpSocketEvents) { var open = false; val pings = ArrayList<Long>() }

    private class Harness(val log: JSONArray) : OwpEnv {
        var now = 0L
        private val posted = ArrayDeque<() -> Unit>()
        private val timers = ArrayList<Timer>()
        private var seq = 0
        val sockets = ArrayList<Sock>()
        override fun nowMs() = now
        override fun later(delayMs: Long, task: () -> Unit): () -> Unit { val t = Timer(now + maxOf(0, delayMs), seq++, task); timers.add(t); return { t.live = false } }
        override fun post(task: () -> Unit) { posted.addLast(task) }
        /** Runs what was posted (the SDK's microtasks), including what that posts in turn. */
        fun drain() { while (posted.isNotEmpty()) posted.removeFirst()() }
        override fun connect(url: String, events: OwpSocketEvents): OwpSocket {
            val s = Sock(sockets.size, events)
            sockets.add(s)
            log.put(JSONArray().put("connect").put(now).put(s.index).put(url))
            return object : OwpSocket {
                override val isOpen get() = s.open
                override fun send(text: String): Boolean {
                    val m = JSONObject(text)
                    if (m.getString("type") == "ping") s.pings.add(m.getLong("id"))
                    log.put(JSONArray().put("sent").put(now).put(s.index).put(m)); return true
                }
                override fun close(code: Int) { log.put(JSONArray().put("wsclose").put(now).put(s.index).put(code)); s.open = false }
            }
        }
        fun advance(ms: Long) {
            var t = 0L
            while (t < ms) {
                t += 50
                now += 50
                while (true) {
                    val next = timers.filter { it.live && it.due <= now }.minWithOrNull(compareBy({ it.due }, { it.order })) ?: break
                    next.live = false
                    next.task()
                }
                drain()
            }
        }
    }

    private val fx = JSONArray(javaClass.getResourceAsStream("/owp/party.json")!!.readBytes().toString(Charsets.UTF_8))

    private fun orNull(v: Any?): Any = v ?: JSONObject.NULL

    private fun summary(s: OwpPartyState): JSONObject = JSONObject()
        .put("connection", s.connection).put("peerId", orNull(s.peerId)).put("endReason", orNull(s.endReason))
        .put("rev", orNull(s.room?.rev)).put("epoch", orNull(s.room?.epoch)).put("phase", orNull(s.room?.phase))
        .put("host", s.isHost).put("ctl", s.canControl)
        .put("match", s.match?.let { JSONObject().put("state", it.state).put("deltaMs", orNull(it.deltaMs)) } ?: JSONObject.NULL)
        .put("player", s.player).put("offsetMs", s.offsetMs)
        .put("media", orNull(s.media?.getString("title")))
        .put("choice", s.choice?.let { JSONObject().put("id", "").put("ref", orNull(it.tag)).put("d", orNull(it.durationMs?.toLong())) } ?: JSONObject.NULL)
        .put("n", orNull(s.room?.participants?.size))

    private fun summary(e: OwpEvent): JSONObject = when (e) {
        is OwpEvent.ParticipantJoined -> JSONObject().put("type", "participantJoined").put("peerId", e.participant.peerId)
        is OwpEvent.ParticipantLeft -> JSONObject().put("type", "participantLeft").put("peerId", e.participant.peerId)
        is OwpEvent.Action -> JSONObject().put("type", "action").put("kind", e.kind).put("by", orNull(e.byPeerId)).put("byMe", e.byMe).put("rev", e.room.rev)
        is OwpEvent.Error -> JSONObject().put("type", "error").put("code", e.error.code).put("re", orNull(e.error.re))
        is OwpEvent.Ended -> JSONObject().put("type", "ended").put("reason", e.reason).put("error", orNull(e.error?.code))
    }

    private fun code(t: Throwable?): String = (if (t is java.util.concurrent.CompletionException) t.cause else t).let { (it as? PartyException)?.code ?: "Error" }

    private fun run(scn: JSONObject): JSONArray {
        val log = JSONArray()
        val env = Harness(log)
        val opts = scn.getJSONObject("opts")
        val http = ArrayList<String>().also { l -> opts.optJSONArray("http")?.let { a -> for (i in 0 until a.length()) l.add(a.getString(i)) } }
        val relays = if (opts.getString("relays") == "public")
            OwpRelays.public(httpGet = { url -> log.put(JSONArray().put("http").put(env.now).put(url)); if (http.isEmpty()) "" else http.removeAt(0) }, clock = { env.now }, runner = { it() })
        else OwpRelays.at(opts.getString("base"))
        val party = OwpParty(relays, "Test/1.0", "Ann", env, random = { 0.5 })
        party.onState { log.put(JSONArray().put("state").put(env.now).put(summary(it))) }
        party.onEvent { log.put(JSONArray().put("event").put(env.now).put(summary(it))) }
        var n = 0
        // The SDK's promises settle after the step's own code (microtasks); entries are queued and written at the step's end.
        val queued = ArrayList<JSONArray>()
        fun settled(what: String, f: java.util.concurrent.CompletableFuture<*>) {
            f.whenComplete { v, ex ->
                queued.add(JSONArray().put("settled").put(env.now).put(what).put(if (ex == null) "ok" else code(ex)).put(if (ex == null && v is String) v else JSONObject.NULL))
            }
        }
        val steps = scn.getJSONArray("steps")
        for (i in 0 until steps.length()) {
            val a = steps.getJSONArray(i)
            when (val op = a.getString(0)) {
                "create" -> settled("create#" + n++, party.create())
                "join" -> settled("join#" + n++, party.join(a.getString(1), a.length() > 2 && a.optBoolean(2)))
                "open" -> env.sockets[a.getInt(1)].let { it.open = true; it.events.onOpen() }
                "fail" -> env.sockets[a.getInt(1)].let { it.open = false; it.events.onFailure(); it.events.onClosed(1006) }
                "recv" -> env.sockets[a.getInt(1)].let { s ->
                    if (s.open) { val v = a.get(2); s.events.onText(if (v is String) v else v.toString()) }
                }
                "serverClose" -> env.sockets[a.getInt(1)].let { it.open = false; it.events.onClosed(a.getInt(2)) }
                "pongLast" -> env.sockets[a.getInt(1)].let { s ->
                    if (s.pings.isNotEmpty() && s.open) s.events.onText(JSONObject().put("type", "pong").put("id", s.pings.last()).put("serverTime", env.now + a.getLong(2)).toString())
                }
                "advance" -> env.advance(a.getLong(1))
                "cmd" -> {
                    val name = a.getString(1)
                    var result: Any? = null
                    var error: String? = null
                    try {
                        when (name) {
                            "play" -> party.play(); "pause" -> party.pause(); "clearMedia" -> party.clearMedia(); "end" -> party.end(); "leave" -> party.leave()
                            "acceptMismatch" -> party.acceptMismatch(); "declineMismatch" -> party.declineMismatch()
                            "seek" -> party.seek(a.getLong(2)); "setRate" -> party.setRate(a.getDouble(2)); "setOffset" -> party.setOffset(a.getLong(2))
                            "setMedia" -> party.setMedia(a.getJSONObject(2), a.getString(3), a.getLong(4))
                            "setControl" -> party.setControl(a.getString(2)); "transferHost" -> party.transferHost(a.getString(2)); "kick" -> party.kick(a.getString(2))
                            "lock" -> party.lock(a.getBoolean(2))
                            "roomPositionMs" -> result = party.roomPositionMs()
                            else -> fail("unknown command $name")
                        }
                    } catch (e: PartyException) { error = e.code } catch (e: IllegalStateException) { error = "Error" }
                    log.put(JSONArray().put("cmd").put(env.now).put(name).put(if (error != null) JSONObject().put("error", error) else JSONObject().put("ok", orNull(result))))
                }
                else -> fail("unknown step $op")
            }
            env.drain()
            queued.forEach { log.put(it) }
            queued.clear()
        }
        log.put(JSONArray().put("final").put(env.now).put(summary(party.state)))
        party.close()
        env.drain()
        queued.forEach { log.put(it) }
        return log
    }

    private fun normalized(a: JSONArray): List<String> = (0 until a.length()).map { OwpJson.stringify(a.get(it), true) }

    @Test fun scenariosMatchTheSdk() {
        assertTrue(fx.length() >= 40)
        val bad = ArrayList<String>()
        for (k in 0 until fx.length()) {
            val scn = fx.getJSONObject(k)
            val name = scn.getString("name")
            val want = scn.getJSONArray("log")
            val got = try { run(scn) } catch (e: Throwable) { bad.add("$name: threw $e\n" + e.stackTrace.take(6).joinToString("\n")); continue }
            fun line(a: JSONArray, i: Int) = if (i < a.length()) OwpJson.stringify(a.get(i), true) else "<end>"
            for (i in 0 until maxOf(want.length(), got.length())) {
                if (line(want, i) != line(got, i)) {
                    bad.add("$name entry $i\n  want ${line(want, i)}\n  got  ${line(got, i)}\n  after ${if (i > 0) line(want, i - 1) else "-"}")
                    break
                }
            }
        }
        if (bad.isNotEmpty()) fail("${bad.size} of ${fx.length()} scenarios differ:\n" + bad.joinToString("\n"))
    }
}
