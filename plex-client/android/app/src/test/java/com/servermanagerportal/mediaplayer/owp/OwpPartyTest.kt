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
        var afterDrain: () -> Unit = {}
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
                afterDrain()
            }
        }
    }

    private class Spec(val rate: Boolean, val durationMs: Double?, val cmdDelayMs: Long = 0, val failPlay: Boolean = false, val seekAccuracyMs: Double = 0.0)
    private val specs = mapOf(
        "a1" to Spec(true, 10200000.0), "a2" to Spec(false, 10200000.0), "slow" to Spec(true, 10200000.0, cmdDelayMs = 700), "nodur" to Spec(true, null),
        "blocked" to Spec(true, 10200000.0, failPlay = true), "coarse" to Spec(true, 10200000.0, seekAccuracyMs = 1200.0),
    )

    /** The adapter of the fixture script: position moves with the fake clock; commands take effect at once and report after `cmdDelayMs`. */
    private class TestAdapter(val name: String, val sp: Spec, val env: Harness, val log: JSONArray) : OwpPlayerAdapter {
        var base = 0.0; var t0 = 0L; var isPaused = true; var rate = 1.0; var isBuffering = false; var frame = true
        fun pos() = if (isPaused) base else base + (env.now - t0) * rate
        override val positionMs get() = pos()
        override val paused get() = isPaused
        override val buffering get() = isBuffering
        override val durationMs get() = sp.durationMs
        override val firstFrameShown get() = frame
        override val seekAccuracyMs get() = sp.seekAccuracyMs
        override val canSetRate get() = sp.rate
        private fun cmd(vararg a: Any) { log.put(JSONArray().put("acmd").put(env.now).put(name).apply { a.forEach { put(it) } }) }
        private fun finish(done: (Throwable?) -> Unit, error: Throwable? = null) { if (sp.cmdDelayMs > 0) env.later(sp.cmdDelayMs) { done(error) } else done(error) }
        override fun play(done: (Throwable?) -> Unit) { cmd("play"); if (sp.failPlay) { finish(done, RuntimeException("blocked")); return }; base = pos(); t0 = env.now; isPaused = false; finish(done) }
        override fun pause(done: (Throwable?) -> Unit) { cmd("pause"); base = pos(); isPaused = true; finish(done) }
        override fun seek(positionMs: Double, done: (Throwable?) -> Unit) { cmd("seek", positionMs.toLong()); base = positionMs; t0 = env.now; finish(done) }
        override fun setRate(rate: Double, done: (Throwable?) -> Unit) { cmd("setRate", rate); base = pos(); t0 = env.now; this.rate = rate; finish(done) }
        fun set(o: JSONObject) {
            if (o.has("positionMs")) { base = o.getDouble("positionMs"); t0 = env.now }
            if (o.has("buffering")) isBuffering = o.getBoolean("buffering")
            if (o.has("firstFrame")) frame = o.getBoolean("firstFrame")
        }
    }

    private fun candidate(c: JSONObject, env: Harness, log: JSONArray): Candidate {
        val probe = c.optJSONObject("probe")
        val tag = c.getString("tag")
        return Candidate(
            durationMs = if (c.has("durationMs")) c.getDouble("durationMs") else null, sizeBytes = if (c.has("sizeBytes")) c.getDouble("sizeBytes") else null,
            oshash = c.optString("oshash").ifEmpty { null }, name = c.optString("name").ifEmpty { null }, tag = tag, id = tag, hasProbe = probe != null,
            probe = if (probe == null) null else { sig, done ->
                log.put(JSONArray().put("probeStart").put(env.now).put(tag))
                val cancel = env.later(probe.getLong("delayMs")) {
                    if (probe.optBoolean("error")) done(null, RuntimeException("probe")) else done(if (probe.isNull("value")) null else probe.getDouble("value"), null)
                }
                sig.listen { cancel(); log.put(JSONArray().put("probeAbort").put(env.now).put(tag)) }
            },
        )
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
        .put("choice", s.choice?.let { JSONObject().put("id", it.id).put("ref", orNull(it.tag)).put("d", orNull(it.durationMs?.toLong())) } ?: JSONObject.NULL)
        .put("n", orNull(s.room?.participants?.size))
        .put("cands", JSONArray().apply { s.candidates.forEach { put(JSONObject().put("t", it.candidate.id).put("d", orNull(it.deltaMs))) } })
        .put("mis", s.mismatch?.let { JSONObject().put("t", it.candidate.id).put("d", it.deltaMs) } ?: JSONObject.NULL)

    private fun summary(e: OwpEvent): JSONObject = when (e) {
        is OwpEvent.ParticipantJoined -> JSONObject().put("type", "participantJoined").put("peerId", e.participant.peerId)
        is OwpEvent.ParticipantLeft -> JSONObject().put("type", "participantLeft").put("peerId", e.participant.peerId)
        is OwpEvent.Action -> JSONObject().put("type", "action").put("kind", e.kind).put("by", orNull(e.byPeerId)).put("byMe", e.byMe).put("rev", e.room.rev)
        is OwpEvent.Error -> JSONObject().put("type", "error").put("code", e.error.code).put("re", orNull(e.error.re))
        is OwpEvent.Ended -> JSONObject().put("type", "ended").put("reason", e.reason).put("error", orNull(e.error?.code))
        is OwpEvent.ResolveFailed -> JSONObject().put("type", "resolveFailed").put("name", if (e.error is java.util.concurrent.TimeoutException) "TimeoutError" else "Error")
        is OwpEvent.PlayBlocked -> JSONObject().put("type", "playBlocked")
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
        val rs = opts.optJSONObject("resolver")
        val resolver = rs?.let { spec ->
            object : OwpResolver {
                override fun resolve(media: JSONObject, signal: OwpSignal, done: (List<Candidate>?, Throwable?) -> Unit) {
                    log.put(JSONArray().put("resolveStart").put(env.now).put(media.getString("title")))
                    if (spec.optBoolean("never")) { signal.listen { log.put(JSONArray().put("resolveAbort").put(env.now)) }; return }
                    val cancel = env.later(spec.getLong("delayMs")) {
                        if (spec.optBoolean("error")) done(null, RuntimeException("resolver"))
                        else done(spec.getJSONArray("candidates").let { a -> (0 until a.length()).map { candidate(a.getJSONObject(it), env, log) } }, null)
                    }
                    signal.listen { cancel(); log.put(JSONArray().put("resolveAbort").put(env.now)) }
                }
            }
        }
        val party = OwpParty(relays, "Test/1.0", "Ann", env, random = { 0.5 }, resolver = resolver)
        val adapters = HashMap<String, TestAdapter>()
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
        env.afterDrain = { queued.forEach { log.put(it) }; queued.clear() }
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
                "attach" -> party.attachPlayer(adapters.getOrPut(a.getString(1)) { TestAdapter(a.getString(1), specs[a.getString(1)]!!, env, log) }, a.getString(2))
                "detach" -> settled("detach#" + n++, if (a.isNull(1)) party.detachPlayer() else party.detachPlayer(adapters[a.getString(1)]))
                "adapterSet" -> adapters[a.getString(1)]!!.set(a.getJSONObject(2))
                "choose" -> settled("choose#" + n++, party.choose(candidate(a.getJSONObject(1), env, log)).thenApply { it.toString() })
                "advance" -> env.advance(a.getLong(1))
                "cmd" -> {
                    val name = a.getString(1)
                    var result: Any? = null
                    var error: String? = null
                    try {
                        when (name) {
                            "play" -> party.play(); "pause" -> party.pause(); "clearMedia" -> party.clearMedia(); "end" -> party.end(); "leave" -> party.leave()
                            "acceptMismatch" -> party.acceptMismatch(); "declineMismatch" -> party.declineMismatch()
                            "seek" -> party.seek(a.getLong(2)); "setRate" -> party.setRate(a.getDouble(2))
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
        party.close().whenComplete { _, _ -> log.put(JSONArray().put("closed").put(env.now)) }
        env.drain()
        queued.forEach { log.put(it) }
        queued.clear()
        env.advance(1000)
        queued.forEach { log.put(it) }
        return log
    }

    private fun normalized(a: JSONArray): List<String> = (0 until a.length()).map { OwpJson.stringify(a.get(it), true) }

    @Test fun scenariosMatchTheSdk() {
        assertTrue(fx.length() >= 80)
        val bad = ArrayList<String>()
        for (k in 0 until fx.length()) {
            val scn = fx.getJSONObject(k)
            val name = scn.getString("name")
            // recorded against SDK commands the native port left out (setOffset, resolveAgain, playerChanged): nothing to compare
            if (listOf("setOffset", "resolveAgain", "playerChanged").any { scn.toString().contains("\"$it\"") }) continue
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
