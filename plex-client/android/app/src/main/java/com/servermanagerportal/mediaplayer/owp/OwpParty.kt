package com.servermanagerportal.mediaplayer.owp

import org.json.JSONObject
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

/** What the UI shows, as one value (SDK.md 16.1); a new object on every change. */
class OwpPartyState(
    val connection: String, val peerId: String?, val room: OwpRoom?, val media: JSONObject?, val match: OwpMatch?,
    val choice: Candidate?, val mismatch: OwpMismatch?, val candidates: List<OwpCandidateEntry>, val offsetMs: Long, val player: String,
    val endReason: String?, val me: OwpParticipant?, val isHost: Boolean, val canControl: Boolean,
)

sealed class OwpEvent {
    class ParticipantJoined(val participant: OwpParticipant) : OwpEvent()
    class ParticipantLeft(val participant: OwpParticipant) : OwpEvent()
    class Action(val kind: String, val byPeerId: String?, val by: OwpParticipant?, val byMe: Boolean, val room: OwpRoom) : OwpEvent()
    class Error(val error: PartyException) : OwpEvent()
    class Ended(val reason: String, val error: PartyException?) : OwpEvent()
    /** The resolver failed or took too long; the walk goes on with no candidates. */
    class ResolveFailed(val error: Throwable) : OwpEvent()
    /** The bound player refused to start (a browser wanting a gesture, say). */
    class PlayBlocked(val error: Throwable) : OwpEvent()
}

/** An AbortSignal: listeners run once, in order, when it aborts. */
class OwpSignal {
    @Volatile var aborted = false
        private set
    private val listeners = ArrayList<() -> Unit>()
    fun abort() {
        if (aborted) return
        aborted = true
        val run = listeners.toList()
        listeners.clear()
        run.forEach { it() }
    }
    /** Runs [f] when the signal aborts; the result removes it. */
    fun listen(f: () -> Unit): () -> Unit { listeners.add(f); return { listeners.remove(f) } }
}

/**
 * One participant's session in a room (a port of party.js, SDK 1.1.0, SDK.md 16.2): create, join, resume after a drop,
 * the room state, status reports and the host's commands.
 *
 * Matching (the resolver, the walk, `choose`, mismatch offers) and following the room with an attached player follow
 * the SDK's order of work; callbacks stand in for its promises, and [OwpEnv.post] for its microtasks.
 *
 * Threading: every entry point, timer and socket event takes [lock]. Pass the same lock to the environment's sockets if
 * they call back from their own threads (the links created here already share it). Listeners run under the lock, so a
 * listener should hand work to another thread rather than wait on one.
 */
class OwpParty(
    private val relays: OwpRelays,
    private val client: String,
    private val name: String,
    private val env: OwpEnv,
    private val random: () -> Double = { Math.random() },
    private val resolver: OwpResolver? = null,
) {
    private val lock = Any()
    private val stateListeners = LinkedHashSet<(OwpPartyState) -> Unit>()
    private val eventListeners = LinkedHashSet<(OwpEvent) -> Unit>()
    @Volatile var state: OwpPartyState
        private set
    private var closed = false

    private class Session(val url: String, val code: String, val peerId: String, val token: String)
    private class Own(val media: JSONObject, val ref: Any?, val positionMs: Long)
    private class Hold(val re: String, val cancel: () -> Unit)
    private class Reconnect(val abort: OwpSignal) {
        var attempt = 0
        var timer: (() -> Unit)? = null
        var link: OwpLink? = null
        var deadline: (() -> Unit)? = null
    }
    private class Answer(val joined: OwpJoined, val buffered: List<JSONObject>)
    private class Status(val epoch: Long, val player: String, val match: OwpMatch?, val offsetMs: Long)

    // Session.
    private var connection = "idle"
    private var endReason: String? = null
    private var attempt: OwpSignal? = null
    private var attemptLinks = ArrayList<OwpLink>()
    private var link: OwpLink? = null
    private var clock: OwpClock? = null
    private var session: Session? = null
    private var peerId: String? = null
    private var room: OwpRoom? = null
    private var media: JSONObject? = null
    private var epoch = 0L
    private var own: Own? = null
    private var isOwnMedia = false
    private var pendingSetMedia = false
    private var reconnect: Reconnect? = null
    private val lingering: MutableSet<OwpLink> = Collections.newSetFromMap(WeakHashMap())

    // Matching.
    private var match: OwpMatch? = null
    private var choice: Candidate? = null
    private var mismatch: OwpMismatch? = null
    private var candidates: List<OwpCandidateEntry> = NO_CANDIDATES
    private var matching: OwpSignal? = null
    private var choosing: OwpSignal? = null
    private var offsetMs = 0L

    // Player.
    private var adapter: OwpPlayerAdapter? = null
    private var adapterRef: Any? = null
    private var away = false
    private var bound = false
    private var blocked = false
    private var appliedRate = 1.0
    private var nudging = false
    private var lastSeekAt: Long? = null
    private val lanes = java.util.IdentityHashMap<OwpPlayerAdapter, Lane>()
    private var releasedIdle: CompletableFuture<Unit>? = null
    private var stepWanted = false
    private var player = "idle"

    private class Job(val run: (OwpPlayerAdapter, (Throwable?) -> Unit) -> Unit, val kind: String)
    private class Lane { val jobs = ArrayDeque<Job>(); var busy = false; var seeking = false }
    private sealed class Outcome {
        object Cancelled : Outcome()
        object Missed : Outcome()
        class Ok(val value: Any?) : Outcome()
        class Failed(val error: Throwable) : Outcome()
    }

    // Timers and status.
    private var tickTimer: (() -> Unit)? = null
    private var playTimer: (() -> Unit)? = null
    private var hold: Hold? = null
    private var sent: Status? = null
    private var sentAt = Long.MIN_VALUE / 2
    private var statusForce = false
    private var statusTimer: (() -> Unit)? = null
    private var heartbeatTimer: (() -> Unit)? = null

    init {
        OwpText.check(name, 32)?.let { throw PartyException("invalid_message", "name $it") }
        OwpText.checkClient(client)?.let { throw PartyException("invalid_message", "client $it: $client") }
        state = build()
    }

    fun onState(listener: (OwpPartyState) -> Unit): () -> Unit { synchronized(lock) { stateListeners.add(listener) }; return { synchronized(lock) { stateListeners.remove(listener) } } }
    fun onEvent(listener: (OwpEvent) -> Unit): () -> Unit { synchronized(lock) { eventListeners.add(listener) }; return { synchronized(lock) { eventListeners.remove(listener) } } }

    // -----------------------------------------------------------------------------------------------------------------
    // Create, join, leave

    /** Creates a room and joins it as host (SDK.md 6); completes with the room code. `relay_full` passes the create on to the next untried relay. */
    fun create(): CompletableFuture<String> {
        val result = CompletableFuture<String>()
        synchronized(lock) {
            val signal = try { begin() } catch (e: Exception) { result.completeExceptionally(e); return result }
            val untried = ArrayList(relays.list)
            fun fail(e: Throwable) { failAttempt(signal); result.completeExceptionally(e) }
            fun sayHello(link: OwpLink) {
                hello(link, JSONObject().put("type", "create").put("name", name).put("client", client), signal) { answer, err ->
                    if (answer != null) {
                        enter(link, answer, false)
                        result.complete(answer.joined.code)
                    } else {
                        val next = if (untried.isEmpty()) null else untried.removeAt(0)
                        if (err!!.code != "relay_full" || next == null) fail(err)
                        else {
                            link.close(1000)
                            open(next.url, signal) { l, e2 -> if (l == null) fail(e2!!) else sayHello(l) }
                        }
                    }
                }
            }
            val afterOpen = { first: Int, opened: OwpLink -> untried.removeAt(first); sayHello(opened) }
            if (untried.size == 1) open(untried[0].url, signal) { l, e -> if (l == null) fail(e!!) else afterOpen(0, l) }
            else race(untried, signal) { first, l, e -> if (l == null) fail(e!!) else afterOpen(first, l) }
        }
        return result
    }

    /** Joins a room by its code, as typed or pasted (SDK.md 4, 7.2). With [create] the relay makes the room when none has the code. `relay_full` ends the call. */
    fun join(code: String, create: Boolean = false): CompletableFuture<Unit> {
        val result = CompletableFuture<Unit>()
        synchronized(lock) {
            val normalized = try { usable(); RoomCode.normalize(code) } catch (e: Exception) { result.completeExceptionally(e); return result }
            val signal = try { begin() } catch (e: Exception) { result.completeExceptionally(e); return result }
            fun fail(e: Throwable) { failAttempt(signal); result.completeExceptionally(e) }
            var refreshed = false
            fun joined(at: String, then: (OwpLink?, Answer?, PartyException?) -> Unit) {
                open(at, signal) { l, e ->
                    if (l == null) { then(null, null, e); return@open }
                    val msg = JSONObject().put("type", "join").put("code", normalized).put("name", name).put("client", client)
                    if (create) msg.put("create", true)
                    hello(l, msg, signal) { answer, err ->
                        if (answer != null) then(l, answer, null)
                        else { if (!lingering.contains(l)) l.close(); then(null, null, err) }
                    }
                }
            }
            fun finish(l: OwpLink, a: Answer) { enter(l, a, false); result.complete(Unit) }
            fun start(relay: RelayInfo) {
                joined(relay.url) { l, a, e ->
                    if (e == null) { finish(l!!, a!!); return@joined }
                    if (e.code != "room_not_found" || refreshed) { fail(e); return@joined }
                    refreshing(signal) { cancelled ->
                        if (cancelled != null) { fail(cancelled); return@refreshing }
                        val moved = RoomCode.route(normalized, relays.list) { it.prefixes }
                        if (moved == null || moved.url == relay.url) { fail(e); return@refreshing }
                        joined(moved.url) { l2, a2, e2 -> if (e2 != null) fail(e2) else finish(l2!!, a2!!) }
                    }
                }
            }
            val relay = RoomCode.route(normalized, relays.list) { it.prefixes }
            if (relay != null) start(relay)
            else {
                refreshed = true
                refreshing(signal) { cancelled ->
                    if (cancelled != null) { fail(cancelled); return@refreshing }
                    val found = RoomCode.route(normalized, relays.list) { it.prefixes }
                    if (found == null) fail(PartyException("room_not_found", "no relay owns ${normalized[0]}")) else start(found)
                }
            }
        }
        return result
    }

    /** Leaves the room: sends `leave` and ends with `left`; while connecting it cancels the attempt instead. */
    fun leave() {
        synchronized(lock) {
            attempt?.let { a ->
                a.abort()
                for (l in attemptLinks) if (!lingering.contains(l)) l.close()
                attempt = null
                attemptLinks = ArrayList()
                connection = "idle"
                publish()
                return
            }
            if (connection == "connected") link?.send(JSONObject().put("type", "leave"))
            if (connection == "connected" || connection == "reconnecting") end("left", null)
        }
    }

    /** Leaves the room, if in one, and releases everything; the party can't be used again. */
    fun close(): CompletableFuture<Unit> {
        synchronized(lock) {
            if (!closed) {
                leave()
                releaseAdapter()
                closed = true
                stateListeners.clear()
                eventListeners.clear()
            }
            return releasedSettled()
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Player

    /**
     * Attaches the app's player together with [ref], the ref of the file it has open (normally `state.choice.ref`; as host
     * the ref passed to `setMedia`). The party follows the room with it only while `state.choice.ref == ref` and the media
     * matched (SDK.md 10.2). Attaching the same player again replaces its ref and keeps its commands.
     */
    fun attachPlayer(player: OwpPlayerAdapter, ref: Any?) {
        synchronized(lock) {
            usable()
            if (player !== adapter) {
                releaseAdapter()
                lastSeekAt = null
            }
            adapter = player
            adapterRef = ref
            away = false
            rebind()
            // A released adapter attached again is no longer released.
            settleReleased()
            changed()
            step()
        }
    }

    /** Tells the party the user left the player, so the room does not wait for this participant. Completes once no released adapter has a command left. */
    fun detachPlayer(player: OwpPlayerAdapter? = null): CompletableFuture<Unit> {
        synchronized(lock) {
            usable()
            if (player == null || player === adapter) {
                releaseAdapter()
                away = true
                changed()
            }
            return releasedSettled()
        }
    }

    /** Tells the party the player's state changed, so it reports and follows without waiting for the next tick. */
    fun playerChanged() { synchronized(lock) { usable(); changed(); step() } }

    // -----------------------------------------------------------------------------------------------------------------
    // Matching (the resolver-free parts)

    /** Plays the offered file of a mismatch. */
    fun acceptMismatch() {
        synchronized(lock) {
            usable()
            val offered = mismatch ?: return
            choice = offered.candidate
            match = OwpMatch("mismatched", offered.deltaMs)
            mismatch = null
            rebind()
            changed()
            step()
        }
    }

    /** Declines the offered file, so this participant does not play the media. */
    fun declineMismatch() {
        synchronized(lock) {
            usable()
            val offered = mismatch ?: return
            match = OwpMatch("unavailable", offered.deltaMs)
            mismatch = null
            choice = null
            rebind()
            changed()
        }
    }

    /**
     * Takes a file the user picked by hand as the new `choice`. Completes false, changing nothing, when there is no media,
     * the file has no known duration and no probe (or its probe fails), or a later `choose` or the end of matching cancels it.
     */
    fun choose(candidate: Candidate): CompletableFuture<Boolean> {
        val result = CompletableFuture<Boolean>()
        synchronized(lock) {
            try { usable() } catch (e: Exception) { result.completeExceptionally(e); return result }
            val current = media
            if (current == null) { result.complete(false); return result }
            // The latest call wins (SDK.md 9.6): an earlier one still probing is cancelled and completes false.
            choosing?.abort()
            choosing = null
            fun accept(duration: Double) {
                if (media !== current) { result.complete(false); return }
                cancelMatching()
                val delta = (duration - OwpJson.long(current.get("durationMs"))).toLong()
                choice = candidate
                mismatch = null
                match = OwpMatch(if (Math.abs(delta) <= OwpMatching.MATCH_TOLERANCE_MS) "matched" else "mismatched", delta)
                rebind()
                changed()
                step()
                result.complete(true)
            }
            var duration = candidate.durationMs
            if (!OwpMatching.durationCounts(duration)) {
                val probe = candidate.probe
                if (probe == null) { result.complete(false); return result }
                val ctl = OwpSignal()
                choosing = ctl
                runCancellable({ sig, done -> probe(sig) { v, e -> done(v, e) } }, ctl, null) { out ->
                    // Superseded after the probe answered, before this continuation ran.
                    if (out is Outcome.Cancelled || choosing !== ctl) { result.complete(false); return@runCancellable }
                    choosing = null
                    val value = (out as? Outcome.Ok)?.value as? Double
                    if (out !is Outcome.Ok || !OwpMatching.durationCounts(value)) result.complete(false) else accept(value!!)
                }
            } else accept(duration!!)
        }
        return result
    }

    /** Runs the resolver again for the current media: matching starts over without a choice; with one only `candidates` changes. */
    fun resolveAgain() {
        synchronized(lock) {
            usable()
            val m = media
            if (m == null || isOwnMedia) return
            cancelMatching()
            if (choice == null) {
                mismatch = null
                candidates = NO_CANDIDATES
                match = OwpMatch("searching", null)
                startMatching(m, true)
            } else startMatching(m, false)
            changed()
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Commands (SDK.md 12)

    fun play() { synchronized(lock) { member(); needMedia(); needControl(); link!!.send(JSONObject().put("type", "play")) } }

    fun pause() {
        synchronized(lock) {
            member(); needMedia(); needControl()
            val msg = JSONObject().put("type", "pause")
            val a = if (bound) adapter else null
            if (a != null) {
                val pos = Math.floor(a.positionMs)
                val local = pos - offsetMs
                if (pos.isNaN() || pos.isInfinite() || Math.abs(local) > OwpJson.MAX_SAFE) throw PartyException("invalid_message", "the player's position minus the offset is not an int")
                msg.put("positionMs", Math.max(0L, local.toLong()))
                enqueue(a, { x, d -> x.pause(d) })
            }
            link!!.send(msg)
            holdFor("pause")
        }
    }

    /** Moves the room to [positionMs] in the app's own file. */
    fun seek(positionMs: Long) {
        synchronized(lock) {
            member(); needMedia(); needControl()
            if (positionMs < 0 || positionMs > OwpJson.MAX_SAFE) throw PartyException("invalid_message", "positionMs must be an integer ≥ 0")
            val local = positionMs - offsetMs
            val a = adapter
            val seeks = a != null && bound
            if (seeks) {
                lastSeekAt = env.nowMs()
                enqueue(a!!, { x, d -> x.seek(positionMs.toDouble(), d) }, "seek")
            }
            link!!.send(JSONObject().put("type", "seek").put("positionMs", Math.max(0L, local)))
            holdFor("seek")
            // The queued local seek is an SDK seek: the player is loading until it has run (SDK.md 10.2 rule 5, 12).
            if (seeks) changed()
        }
    }

    /** Sets the room's rate, from 0.5 to 2.0. */
    fun setRate(rate: Double) {
        synchronized(lock) {
            member(); needMedia(); needControl()
            if (!(rate >= 0.5 && rate <= 2.0)) throw PartyException("invalid_message", "rate must be between 0.5 and 2.0")
            val a = adapter
            if (a != null && bound && a.canSetRate) {
                appliedRate = rate
                enqueue(a, { x, d -> x.setRate(rate, d) })
            }
            link!!.send(JSONObject().put("type", "rate").put("rate", rate))
            holdFor("rate")
        }
    }

    /** Sets this participant's offset (the local position is the room position plus the offset), within ±7 days. */
    fun setOffset(offsetMs: Long) {
        synchronized(lock) {
            usable()
            if (Math.abs(offsetMs) > OwpMessages.MAX_OFFSET_MS) throw PartyException("invalid_message", "offsetMs must be an integer from −${OwpMessages.MAX_OFFSET_MS} to ${OwpMessages.MAX_OFFSET_MS}")
            this.offsetMs = offsetMs
            changed()
            step()
        }
    }

    /** As host, shares the media this party plays, starting at [positionMs] of its own file; [ref] reopens that file. */
    fun setMedia(media: JSONObject, ref: Any?, positionMs: Long = 0) {
        synchronized(lock) {
            member(); needHost()
            val mine = OwpMedia.sendable(media)
            if (positionMs < 0 || positionMs > OwpJson.MAX_SAFE) throw PartyException("invalid_message", "positionMs must be an integer ≥ 0")
            own = Own(mine, ref, positionMs)
            pendingSetMedia = true
            rebind()
            link!!.send(JSONObject().put("type", "setMedia").put("media", mine).put("positionMs", positionMs))
            changed()
        }
    }

    fun clearMedia() { synchronized(lock) { member(); needHost(); link!!.send(JSONObject().put("type", "clearMedia")) } }

    fun setControl(mode: String) {
        synchronized(lock) {
            member(); needHost()
            if (mode != "host" && mode != "everyone") throw PartyException("invalid_message", "mode must be host or everyone")
            link!!.send(JSONObject().put("type", "setControl").put("mode", mode))
        }
    }

    fun transferHost(peerId: String) {
        synchronized(lock) { member(); needHost(); needParticipant(peerId); link!!.send(JSONObject().put("type", "transferHost").put("peerId", peerId)) }
    }

    fun kick(peerId: String) {
        synchronized(lock) { member(); needHost(); needParticipant(peerId); link!!.send(JSONObject().put("type", "kick").put("peerId", peerId)) }
    }

    fun lock(locked: Boolean) { synchronized(lock) { member(); needHost(); link!!.send(JSONObject().put("type", "lock").put("locked", locked)) } }

    /** As host, ends the room for everyone; the party ends with `ended` once the relay confirms. */
    fun end() { synchronized(lock) { member(); needHost(); link!!.send(JSONObject().put("type", "end")) } }

    /** The room's position now, in the reference file; null without media or a clock sample. */
    fun roomPositionMs(): Long? {
        synchronized(lock) {
            val now = relayNow()
            val m = media; val r = room
            if (m == null || r == null || now == null) return null
            return Timeline.roomPosition(r.state(), OwpJson.long(m.get("durationMs")), now)
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Connecting

    /** Runs [f] once the current piece of work is done: the SDK's promise continuations run after the code that settled them. */
    private fun post(f: () -> Unit) { env.post { synchronized(lock) { f() } } }

    private fun usable() { if (closed) throw IllegalStateException("this WatchParty is closed") }

    private fun begin(): OwpSignal {
        usable()
        if (attempt != null || connection == "connected" || connection == "reconnecting") throw PartyException("already_in_room", "the party is in a room or connecting")
        reset()
        endReason = null
        val signal = OwpSignal()
        attempt = signal
        attemptLinks = ArrayList()
        connection = "connecting"
        publish()
        return signal
    }

    private fun failAttempt(signal: OwpSignal) {
        if (attempt !== signal) return
        for (l in attemptLinks) if (!lingering.contains(l)) l.close()
        attempt = null
        attemptLinks = ArrayList()
        connection = "idle"
        publish()
    }

    private fun newLink(url: String): OwpLink = OwpLink(url, env, lock).also { attemptLinks.add(it) }

    private fun asParty(t: Throwable?): PartyException {
        val c = if (t is CompletionException) t.cause ?: t else t
        return c as? PartyException ?: PartyException("unreachable", c?.message ?: "failed")
    }

    /** Opens a link; [done] gets the link, or the cancellation / `unreachable` error. */
    private fun open(url: String, signal: OwpSignal, done: (OwpLink?, PartyException?) -> Unit) {
        val l = newLink(url)
        if (signal.aborted) { post { done(null, CANCELLED) }; return }
        var finished = false
        var remove: () -> Unit = {}
        remove = signal.listen { if (!finished) { finished = true; post { done(null, CANCELLED) } } }
        l.opened.whenComplete { _, ex ->
            post {
                if (!finished) {
                    finished = true
                    remove()
                    if (ex != null) done(null, asParty(ex)) else done(l, null)
                }
            }
        }
    }

    private fun refreshing(signal: OwpSignal, done: (PartyException?) -> Unit) {
        if (signal.aborted) { post { done(CANCELLED) }; return }
        var finished = false
        var remove: () -> Unit = {}
        remove = signal.listen { if (!finished) { finished = true; post { done(CANCELLED) } } }
        relays.refreshAsync {
            post {
                if (!finished) {
                    finished = true
                    remove()
                    done(null)
                }
            }
        }
    }

    /**
     * Connects to every relay at once (SDK.md 6): the first relay whose connection yields an accepted clock sample wins and
     * every other link closes. Fails with `unreachable` when none does within the connect timeout or all fail first.
     */
    private fun race(list: List<RelayInfo>, signal: OwpSignal, done: (Int, OwpLink?, PartyException?) -> Unit) {
        val links = list.map { newLink(it.url) }
        var cancelTimer: () -> Unit = {}
        var removeAbort: () -> Unit = {}
        var finished = false
        fun finish(winner: Int, error: PartyException?) {
            if (finished) return
            finished = true
            cancelTimer(); removeAbort()
            links.forEachIndexed { i, l ->
                l.onPong = {}
                l.onClose = {}
                if (i != winner) l.close(1000)
            }
            post { if (error != null) done(-1, null, error) else done(winner, links[winner], null) }
        }
        removeAbort = signal.listen { finish(-1, CANCELLED) }
        cancelTimer = env.later(OwpLink.CONNECT_TIMEOUT_MS) { synchronized(lock) { finish(-1, PartyException("unreachable", "no relay answered a ping within ${OwpLink.CONNECT_TIMEOUT_MS} ms")) } }
        var failed = 0
        links.forEachIndexed { i, l ->
            l.onPong = { if (l.clock.best() != null) finish(i, null) }
            l.onClose = { if (++failed == links.size) finish(-1, PartyException("unreachable", "every relay connection failed")) }
        }
    }

    /**
     * Sends `create`, `join` or `resume` and waits for `joined` or the refusal, within the connect timeout. Cancelled after
     * sending, it fails at once but keeps the socket until the answer: a late `joined` gets `leave`.
     */
    private fun hello(l: OwpLink, msg: JSONObject, signal: OwpSignal, done: (Answer?, PartyException?) -> Unit) {
        val re = msg.getString("type")
        val buffered = ArrayList<JSONObject>()
        var settled = false
        var cancelTimer: () -> Unit = {}
        var removeAbort: () -> Unit = {}
        fun settle(answer: Answer?, error: PartyException?) {
            if (settled) return
            settled = true
            cancelTimer(); removeAbort()
            l.onMessage = { buffered.add(it) }
            l.onClose = {}
            post { done(answer, error) }
        }
        fun cancel() {
            if (settled) return
            settled = true
            lingering.add(l)
            l.onMessage = { m ->
                val type = m.opt("type")
                if (type == "joined") l.send(JSONObject().put("type", "leave"))
                if (type == "joined" || (type == "error" && m.opt("re") == re)) { cancelTimer(); l.close(1000) }
            }
            l.onClose = { cancelTimer() }
            post { done(null, CANCELLED) }
        }
        cancelTimer = env.later(OwpLink.CONNECT_TIMEOUT_MS) {
            synchronized(lock) { if (settled) l.close(1000) else settle(null, PartyException("unreachable", "no answer to $re")) }
        }
        l.onClose = { settle(null, PartyException("unreachable", "the relay closed the connection before answering $re")) }
        l.onMessage = { m ->
            val type = m.opt("type")
            if (type == "joined") {
                val joined = OwpMessages.parseJoined(m)
                if (joined != null) settle(Answer(joined, buffered), null)
                else {
                    // A relay fault (SDK.md 8). A resume answered so stays resumable: no leave.
                    if (re != "resume") l.send(JSONObject().put("type", "leave"))
                    l.close(1000)
                    settle(null, PartyException("invalid_message", "the relay answered $re with a malformed joined"))
                }
            } else if (type == "error" && m.opt("re") == re) {
                relayError(m)?.let { settle(null, it) }
            }
        }
        if (!l.send(msg)) settle(null, PartyException("unreachable", "the connection to ${l.url} is closed"))
        else if (signal.aborted) cancel()
        else removeAbort = signal.listen { cancel() }
    }

    private fun relayError(m: JSONObject): PartyException? = OwpMessages.parseRelayError(m)?.let { PartyException(it.first, it.second, it.third) }

    /** Takes the link over as the party's connection (SDK.md 7.3). */
    private fun enter(l: OwpLink, answer: Answer, resumed: Boolean) {
        val joined = answer.joined
        attempt = null
        attemptLinks = ArrayList()
        link = l
        clock = l.clock
        l.onMessage = { m -> synchronized(lock) { receive(l, m) } }
        l.onClose = { code -> synchronized(lock) { dropped(l, code) } }
        l.onPong = {}
        session = Session(l.url, joined.code, joined.peerId, joined.token)
        peerId = joined.peerId
        val before = room
        room = joined.room
        var resend: JSONObject? = null
        if (!resumed || joined.room.epoch != epoch) {
            epoch = joined.room.epoch
            media = joined.media
            pendingSetMedia = false
            newEpoch()
        } else if (pendingSetMedia && own != null) {
            // The setMedia sent before the drop never reached the room (SDK.md 14): the host sends it again after the status.
            val host = joined.room.participants.any { it.peerId == joined.peerId && it.host }
            if (host) resend = JSONObject().put("type", "setMedia").put("media", own!!.media).put("positionMs", own!!.positionMs)
            else { pendingSetMedia = false; rebind() }
        }
        connection = "connected"
        sent = null
        sentAt = Long.MIN_VALUE / 2
        startTick()
        refreshPlayer()
        publish()
        if (resumed && before != null) for (e in participantEvents(before, joined.room)) emit(e)
        sendStatus()
        if (resend != null) l.send(resend)
        relays.connected()
        for (m in answer.buffered) receive(l, m)
        step()
    }

    private fun receive(l: OwpLink, msg: JSONObject) {
        if (l !== link) return
        when (msg.opt("type")) {
            "room" -> {
                val parsed = OwpMessages.parseRoomMessage(msg)
                val current = room
                if (parsed == null || current == null || parsed.room.rev <= current.rev) return
                var newMedia: Pair<JSONObject?, Boolean>? = null
                if (parsed.room.epoch != epoch) {
                    // The snapshot that starts an epoch carries its media; the party can't follow the room without it (SDK.md 8).
                    val raw = if (msg.has("media")) msg.get("media") else null
                    val m: Pair<JSONObject?, Boolean>? = when {
                        raw == null -> null
                        raw == JSONObject.NULL -> Pair(null, true)
                        else -> OwpMedia.received(raw)?.let { Pair(it, true) }
                    }
                    if (m == null) {
                        l.send(JSONObject().put("type", "leave"))
                        end("lost", PartyException("invalid_message", "the relay sent a new epoch without valid media"))
                        return
                    }
                    newMedia = m
                }
                acceptRoom(parsed.room, parsed.action, newMedia)
            }
            "error" -> relayError(msg)?.let { relayError(it) }
            "closed" -> {
                val reason = msg.opt("reason")
                if (reason !is String || reason.isEmpty()) return
                end(if (reason == "kicked") "kicked" else if (reason == "expired") "expired" else "ended", null)
            }
        }
    }

    /** An accepted snapshot; [newMedia] is the new epoch's (null when the epoch stays). */
    private fun acceptRoom(newRoom: OwpRoom, action: OwpAction?, newMedia: Pair<JSONObject?, Boolean>?) {
        val before = room
        room = newRoom
        if (newMedia != null) {
            epoch = newRoom.epoch
            media = newMedia.first
            pendingSetMedia = false
            newEpoch()
        }
        if (action != null) releaseHold()
        refreshPlayer()
        publish()
        for (e in participantEvents(before!!, newRoom)) emit(e)
        if (action != null) emit(actionEvent(action, newRoom, peerId))
        queueStatus()
        step()
    }

    private fun relayError(error: PartyException) {
        val re = error.re
        hold?.let { if (re == it.re) releaseHold() }
        if (re == "setMedia" && pendingSetMedia) { pendingSetMedia = false; rebind() }
        changed()
        emit(OwpEvent.Error(error))
        step()
    }

    private fun dropped(l: OwpLink, code: Int?) {
        if (l !== link) return
        link = null
        if (code == 4000) { end("replaced", null); return }
        connection = "reconnecting"
        stopStatus()
        val rc = Reconnect(OwpSignal())
        reconnect = rc
        rc.deadline = env.later(RESUME_MS) { synchronized(lock) { end("lost", PartyException("unreachable", "could not resume within $RESUME_MS ms")) } }
        publish()
        scheduleResume()
    }

    private fun scheduleResume() {
        val rc = reconnect ?: return
        rc.attempt++
        val delay = Math.min(BACKOFF_MAX_MS.toDouble(), BACKOFF_FIRST_MS * Math.pow(2.0, (rc.attempt - 1).toDouble())) * (0.5 + 0.5 * random())
        rc.timer = env.later(Math.floor(delay).toLong()) { synchronized(lock) { tryResume(rc) } }
    }

    private fun tryResume(rc: Reconnect) {
        val s = session!!
        val l = OwpLink(s.url, env, lock)
        rc.link = l
        fun failed(e: PartyException) {
            if (!lingering.contains(l)) l.close(1000)
            if (reconnect !== rc) return
            rc.link = null
            if (e.code == "resume_failed" || e.code == "client_blocked") { end("lost", e); return }
            // Any other refusal (rate_limited, unknown codes) is a failed attempt, retried within the window (SDK.md 14).
            scheduleResume()
        }
        l.opened.whenComplete { _, ex ->
            post {
                if (ex != null) { failed(asParty(ex)); return@post }
                if (reconnect !== rc) { failed(CANCELLED); return@post }
                // The old snapshot and clock stay in use until the new connection has both (SDK.md 14).
                resumeAt(l, s, rc.abort) { answer, err ->
                    if (err != null) failed(err)
                    else if (reconnect !== rc) failed(CANCELLED)
                    else {
                        rc.deadline?.invoke()
                        reconnect = null
                        enter(l, answer!!, true)
                    }
                }
            }
        }
    }

    /** Sends `resume` and waits for `joined` plus a first clock sample, both within the connect timeout of sending (SDK.md 14). */
    private fun resumeAt(l: OwpLink, s: Session, signal: OwpSignal, done: (Answer?, PartyException?) -> Unit) {
        val sentAt = env.nowMs()
        hello(l, JSONObject().put("type", "resume").put("code", s.code).put("peerId", s.peerId).put("token", s.token), signal) { answer, err ->
            if (err != null) { done(null, err); return@hello }
            lingering.add(l)
            firstSample(l, signal, sentAt + OwpLink.CONNECT_TIMEOUT_MS - env.nowMs()) { e ->
                lingering.remove(l)
                if (e != null) {
                    // A resume answered after the party ended or the attempt was cancelled leaves at once (SDK.md 7.2).
                    if (e === CANCELLED) l.send(JSONObject().put("type", "leave"))
                    l.close(1000)
                    done(null, e)
                } else done(answer, null)
            }
        }
    }

    /** Waits until the link's clock has a sample (SDK.md 14); fails with `unreachable` after [timeoutMs]. */
    private fun firstSample(l: OwpLink, signal: OwpSignal, timeoutMs: Long, done: (PartyException?) -> Unit) {
        if (l.clock.best() != null) { post { done(null) }; return }
        var finished = false
        var cancelTimer: () -> Unit = {}
        var removeAbort: () -> Unit = {}
        fun finish(error: PartyException?) {
            if (finished) return
            finished = true
            cancelTimer(); removeAbort()
            l.onPong = {}
            l.onClose = {}
            post { done(error) }
        }
        removeAbort = signal.listen { finish(CANCELLED) }
        cancelTimer = env.later(Math.max(0L, timeoutMs)) { synchronized(lock) { finish(PartyException("unreachable", "no clock sample within the connect timeout of sending resume")) } }
        l.onPong = { if (l.clock.best() != null) finish(null) }
        l.onClose = { finish(PartyException("unreachable", "the relay closed the connection")) }
    }

    /** Ends the party (SDK.md 7.4). */
    private fun end(reason: String, error: PartyException?) {
        if (connection == "ended" || connection == "idle") return
        // Releases the adapter while the room's rate is still known; a restore queued earlier still runs (SDK.md 11.2).
        releaseAdapter()
        reconnect?.let { rc ->
            reconnect = null
            rc.timer?.invoke()
            rc.deadline?.invoke()
            rc.abort.abort()
            rc.link?.let { if (!lingering.contains(it)) it.close(1000) }
        }
        link?.close(1000)
        link = null
        reset()
        connection = "ended"
        endReason = reason
        publish()
        emit(OwpEvent.Ended(reason, error))
    }

    /** Forgets the session: timers, matching and every room field. */
    private fun reset() {
        tickTimer?.invoke(); playTimer?.invoke()
        tickTimer = null
        playTimer = null
        releaseHold()
        stopStatus()
        cancelMatching()
        clock = null
        session = null
        peerId = null
        room = null
        media = null
        epoch = 0
        own = null
        isOwnMedia = false
        pendingSetMedia = false
        match = null
        choice = null
        mismatch = null
        candidates = NO_CANDIDATES
        offsetMs = 0
        away = false
        bound = false
        blocked = false
        nudging = false
        lastSeekAt = null
        player = "idle"
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Media and matching (SDK.md 9), without a resolver

    private fun newEpoch() {
        cancelMatching()
        val m = media
        val mine = own?.takeIf { m != null && OwpMedia.equal(m, it.media) }
        isOwnMedia = mine != null
        offsetMs = 0
        choice = null
        mismatch = null
        candidates = NO_CANDIDATES
        when {
            m == null -> { match = null; unbindAndPause() }
            // The party's own file is the choice (SDK.md 9.1): a former host opens it again like any guest.
            mine != null -> {
                choice = Candidate(durationMs = OwpJson.long(mine.media.get("durationMs")).toDouble(), tag = mine.ref, id = "")
                match = OwpMatch("matched", 0)
                unbind()
                rebind()
            }
            else -> { unbindAndPause(); match = OwpMatch("searching", null); startMatching(m, true) }
        }
    }

    /** Starts the resolver for [m], then the walk (SDK.md 9.5), or with [walk] false only the ranking. Without a resolver a walk ends `unavailable` at once. */
    private fun startMatching(m: JSONObject, walk: Boolean) {
        val r = resolver
        if (r == null) {
            candidates = NO_CANDIDATES
            if (walk) match = OwpMatch("unavailable", null)
            return
        }
        val ctl = OwpSignal()
        matching = ctl
        runMatching(r, m, walk, ctl)
    }

    /** Cancels the walk and any manual probe (SDK.md 9.1, 9.6). */
    private fun cancelMatching() {
        matching?.abort()
        matching = null
        choosing?.abort()
        choosing = null
    }

    private fun runMatching(r: OwpResolver, m: JSONObject, walk: Boolean, signal: OwpSignal) {
        runCancellable({ s, done -> r.resolve(m, s) { list, e -> done(list, e) } }, signal, RESOLVE_TIMEOUT_MS) { out ->
            var found: List<Candidate> = emptyList()
            when (out) {
                is Outcome.Cancelled -> return@runCancellable
                is Outcome.Missed -> emit(OwpEvent.ResolveFailed(java.util.concurrent.TimeoutException("the resolver took over $RESOLVE_TIMEOUT_MS ms")))
                is Outcome.Failed -> emit(OwpEvent.ResolveFailed(out.error))
                is Outcome.Ok -> @Suppress("UNCHECKED_CAST") (out.value as? List<Candidate>)?.let { found = it }
            }
            if (signal.aborted) return@runCancellable
            val ranked = OwpMatching.rank(m, found)
            val mdur = OwpJson.long(m.get("durationMs"))
            candidates = ranked.map { c -> OwpCandidateEntry(c, if (OwpMatching.durationCounts(c.durationMs)) (c.durationMs!! - mdur).toLong() else null) }
            if (!walk) { matching = null; publish(); return@runCancellable }
            publish()
            walkAsync(m, ranked, signal) { result ->
                if (signal.aborted) return@walkAsync
                matching = null
                val delta = result.deltaMs ?: 0L
                if (result.result == "matched") {
                    choice = result.choice
                    match = OwpMatch("matched", delta)
                } else if (result.result == "mismatch" && result.choice != null) {
                    mismatch = OwpMismatch(result.choice, delta)
                    match = OwpMatch("searching", delta)
                } else match = OwpMatch("unavailable", null)
                rebind()
                changed()
                step()
            }
        }
    }

    /** `walkCandidates` with probes that answer later: the same decisions in the same order (SDK.md 9.5). */
    private fun walkAsync(m: JSONObject, ranked: List<Candidate>, signal: OwpSignal, done: (OwpMatching.Walk) -> Unit) {
        val probed = ArrayList<Candidate>()
        var result = "unavailable"; var choice: Candidate? = null; var deltaMs: Long? = null
        var probes = 0; var spent = 0L; var budgetGone = false
        val mdur = OwpJson.long(m.get("durationMs"))
        fun next(index: Int) {
            if (index >= ranked.size) { done(OwpMatching.Walk(probed, result, choice, deltaMs)); return }
            val c = ranked[index]
            fun judged(duration: Double?) {
                if (duration == null) { next(index + 1); return }
                val delta = (duration - mdur).toLong()
                learned(index, delta, signal)
                if (Math.abs(delta) <= OwpMatching.MATCH_TOLERANCE_MS) { done(OwpMatching.Walk(probed, "matched", c, delta)); return }
                if (deltaMs == null || Math.abs(delta) < Math.abs(deltaMs!!)) { result = "mismatch"; choice = c; deltaMs = delta }
                next(index + 1)
            }
            if (OwpMatching.durationCounts(c.durationMs)) { judged(c.durationMs); return }
            val probe = c.probe
            if (c.hasProbe || probe != null) {
                if (probes == WALK_MAX_PROBES || budgetGone) { next(index + 1); return }
                val deadline = WALK_BUDGET_MS - spent
                val started = env.nowMs()
                runCancellable({ s, d -> if (probe == null) d(null, null) else probe(s) { v, e -> d(v, e) } }, signal, Math.max(0L, deadline) + 1) { out ->
                    if (out is Outcome.Cancelled) return@runCancellable
                    val took = env.nowMs() - started
                    if (out is Outcome.Missed || took > deadline) { budgetGone = true; next(index + 1); return@runCancellable }
                    val value = if (out is Outcome.Ok) out.value as? Double else null
                    spent += took
                    probes++
                    probed.add(c)
                    judged(if (OwpMatching.durationCounts(value)) value else null)
                }
            } else judged(null)
        }
        next(0)
    }

    private fun learned(i: Int, deltaMs: Long, signal: OwpSignal) {
        val entry = candidates.getOrNull(i)
        if (signal.aborted || entry == null || entry.deltaMs != null) return
        candidates = candidates.mapIndexed { j, r -> if (j == i) OwpCandidateEntry(r.candidate, deltaMs) else r }
        publish()
    }

    /**
     * Runs cancellable work with its own signal: [done] gets its value or error, `Missed` (after aborting it) when
     * [timeoutMs] passes first, or `Cancelled` when [parent] aborts.
     */
    private fun runCancellable(work: (OwpSignal, (Any?, Throwable?) -> Unit) -> Unit, parent: OwpSignal, timeoutMs: Long?, done: (Outcome) -> Unit) {
        if (parent.aborted) { post { done(Outcome.Cancelled) }; return }
        val child = OwpSignal()
        var settled = false
        var cancelTimer: () -> Unit = {}
        var removeAbort: () -> Unit = {}
        fun settle(finish: () -> Unit) {
            if (settled) return
            settled = true
            cancelTimer(); removeAbort()
            finish()
        }
        removeAbort = parent.listen { settle { child.abort(); post { done(Outcome.Cancelled) } } }
        if (timeoutMs != null) cancelTimer = env.later(timeoutMs) { synchronized(lock) { settle { child.abort(); post { done(Outcome.Missed) } } } }
        post {
            val finished = { v: Any?, e: Throwable? -> post { settle { post { done(if (e != null) Outcome.Failed(e) else Outcome.Ok(v)) } } } }
            try { work(child) { v, e -> synchronized(lock) { finished(v, e) } } } catch (e: Exception) { finished(null, e) }
        }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // The player (SDK.md 10.2, 11)

    /** Whether the attached adapter plays the current media's file (SDK.md 10.2). */
    private fun bindable(): Boolean {
        val state = match?.state
        return adapter != null && !away && media != null && !pendingSetMedia && choice != null && choice!!.ref == adapterRef &&
            (state == "matched" || state == "mismatched")
    }

    /** Re-evaluates binding after any of its inputs changed; binding and unbinding act only on a change. */
    private fun rebind() {
        val b = bindable()
        if (b == bound) return
        if (b) bind() else unbind()
    }

    /** Binds the attached adapter: nudging off, the room's rate applied. The caller runs a step afterwards. */
    private fun bind() {
        val a = adapter!!
        bound = true
        nudging = false
        val rate = room?.rate ?: 1.0
        appliedRate = rate
        if (a.canSetRate) enqueue(a, { x, d -> x.setRate(rate, d) })
    }

    private fun unbind() {
        bound = false
        blocked = false
        nudging = false
        playTimer?.invoke()
        playTimer = null
    }

    private fun unbindAndPause() {
        unbind()
        adapter?.let { a -> enqueue(a, { x, d -> x.pause(d) }) }
    }

    /** Releases the attached adapter (SDK.md 11.2): commands not started are dropped, a running one finishes, a nudged one gets the room's rate back once. */
    private fun releaseAdapter() {
        val a = adapter ?: return
        val wasNudging = nudging
        unbind()
        adapter = null
        adapterRef = null
        stepWanted = false
        lanes[a]?.let { lane -> val keep = lane.jobs.filter { it.kind == "restore" }; lane.jobs.clear(); lane.jobs.addAll(keep) }
        val rate = room?.rate
        if (wasNudging && rate != null && a.canSetRate) enqueue(a, { x, d -> x.setRate(rate, d) }, "restore")
    }

    private fun releasedSettled(): CompletableFuture<Unit> {
        if (!releasedBusy()) return CompletableFuture.completedFuture(Unit)
        return releasedIdle ?: CompletableFuture<Unit>().also { releasedIdle = it }
    }

    private fun releasedBusy() = lanes.entries.any { it.key !== adapter && it.value.busy }

    private fun settleReleased() {
        val idle = releasedIdle ?: return
        if (releasedBusy()) return
        idle.complete(Unit)
        releasedIdle = null
    }

    private fun enqueue(a: OwpPlayerAdapter, run: (OwpPlayerAdapter, (Throwable?) -> Unit) -> Unit, kind: String = "command") {
        var lane = lanes[a]
        if (lane == null) { lane = Lane(); lanes[a] = lane }
        lane.jobs.addLast(Job(run, kind))
        if (!lane.busy) drain(a, lane)
    }

    // Each adapter's commands run one at a time, in order (SDK.md 11.1); lanes of different adapters never wait for each
    // other. No step starts while the attached adapter's lane is busy.
    private fun drain(a: OwpPlayerAdapter, lane: Lane) {
        lane.busy = true
        fun next() {
            val job = lane.jobs.removeFirstOrNull()
            if (job == null) {
                lane.busy = false
                lanes.remove(a)
                if (a !== adapter) { settleReleased(); return }
                if (connection == "connected" || connection == "reconnecting") changed()
                if (stepWanted) { stepWanted = false; step() }
                return
            }
            lane.seeking = job.kind == "seek"
            val finished = { post { lane.seeking = false; next() } }
            // A failed command is corrected by a later step.
            var called = false
            try { job.run(a) { _ -> synchronized(lock) { if (!called) { called = true; finished() } } } } catch (e: Exception) { if (!called) { called = true; finished() } }
        }
        next()
    }

    private fun relayNow(): Long? = clock?.best()?.let { env.nowMs() + it.offsetMs }

    private fun seekAccuracyOf(a: OwpPlayerAdapter): Double { val v = a.seekAccuracyMs; return if (v >= 0 && v == Math.floor(v) && !v.isInfinite()) v else 0.0 }

    /** One reconciliation step (SDK.md 11.2) when the adapter is bound, the room has media and relay time is known. */
    private fun step() {
        playTimer?.invoke()
        playTimer = null
        val a = adapter
        val r = room
        val m = media
        if (!bound || a == null || r == null || m == null) return
        val now = relayNow() ?: return
        if (lanes[a]?.busy == true) { stepWanted = true; return }
        if (hold != null) return
        val local = env.nowMs()
        val out = OwpReconcile.step(OwpReconcile.Input(
            room = r.state(), durationMs = OwpJson.long(m.get("durationMs")).toDouble(), serverNowMs = now.toDouble(), offsetMs = offsetMs.toDouble(),
            player = OwpReconcile.Player(Math.floor(a.positionMs), a.paused, a.buffering, a.durationMs, a.canSetRate, appliedRate, seekAccuracyOf(a)),
            nudging = nudging, sinceSeekMs = lastSeekAt?.let { (local - it).toDouble() },
        ))
        nudging = out.nudging
        for (action in out.actions) when (action.kind) {
            "pause" -> enqueue(a, { x, d -> x.pause(d) })
            "setRate" -> { appliedRate = action.rate!!; enqueue(a, { x, d -> x.setRate(action.rate, d) }) }
            "seek" -> { lastSeekAt = local; enqueue(a, { x, d -> x.seek(action.positionMs!!, d) }, "seek") }
            "play" -> enqueue(a, { x, d -> play(x, d) })
        }
        // A start further away than the longest timer (SDK.md 2) gets that timer; the step it runs works out the rest.
        out.playInMs?.let { playTimer = env.later(it.toLong()) { synchronized(lock) { step() } } }
        changed()
    }

    private fun startTick() {
        if (tickTimer != null) return
        fun tick() {
            tickTimer = env.later(TICK_MS) { synchronized(lock) { tick() } }
            changed()
            step()
        }
        tickTimer = env.later(TICK_MS) { synchronized(lock) { tick() } }
    }

    /** The player state of SDK.md 10.2. */
    private fun computePlayer(): String {
        val a = adapter; val r = room; val m = media
        if (m == null || match?.state == "unavailable" || away) return "idle"
        if (!bound || a == null || r == null) return "loading"
        // A seek the party issued is in flight from the moment it is queued.
        val lane = lanes[a]
        if (!a.firstFrameShown || lane?.seeking == true || lane?.jobs?.any { it.kind == "seek" } == true) return "loading"
        val now = relayNow()
        // Without relay time the party can't tell where a playing room is.
        if (r.phase == "playing" && now == null) return "loading"
        val hold = OwpReconcile.holdPoint(r.state(), offsetMs.toDouble(), (now ?: 0L).toDouble(), a.durationMs)
        val heldLimit = OwpReconcile.seekThreshold(HELD_LOADING_MS.toDouble(), seekAccuracyOf(a))
        if (hold != null && Math.abs(Math.floor(a.positionMs) - hold.holdAtMs) > heldLimit) return "loading"
        if (blocked) return "loading"
        if (a.buffering) return if (hold == null && now != null && Timeline.isRunning(r.state(), now)) "buffering" else "loading"
        return "ready"
    }

    private fun refreshPlayer() {
        // Blocked ends once the player reads not paused or the room stops playing (SDK.md 10.2).
        if (blocked && (adapter?.paused != true || room?.phase != "playing")) blocked = false
        player = computePlayer()
    }

    /**
     * A step's play. A play that fails while the bound adapter then reads paused means the player refused to start: the
     * player is blocked, reported as loading, and the app hears it once (SDK.md 10.2).
     */
    private fun play(a: OwpPlayerAdapter, done: (Throwable?) -> Unit) {
        a.play { error ->
            synchronized(lock) {
                if (error != null) {
                    val refused = a === adapter && bound && a.paused && room?.phase == "playing"
                    if (refused && !blocked) {
                        blocked = true
                        changed()
                        emit(OwpEvent.PlayBlocked(error))
                    }
                }
                done(null)
            }
        }
    }

    /** Something the state or status shows changed: recompute, publish, report. */
    private fun changed() {
        refreshPlayer()
        publish()
        queueStatus()
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Status (SDK.md 10.3)

    private fun values() = Status(epoch, player, match, offsetMs)

    private fun statusDiffers(a: Status, b: Status): Boolean {
        val sameMatch = a.match === b.match || (a.match != null && b.match != null && a.match.state == b.match.state && a.match.deltaMs == b.match.deltaMs)
        return a.epoch != b.epoch || a.player != b.player || a.offsetMs != b.offsetMs || !sameMatch
    }

    private fun queueStatus(force: Boolean = false) {
        if (connection != "connected" || link == null) return
        if (force) statusForce = true
        val v = values()
        val prev = sent
        if (!statusForce && prev != null && !statusDiffers(v, prev)) return
        // A status for a new epoch goes out at once: the relay waits on it after setMedia.
        val newEpoch = prev != null && v.epoch != prev.epoch
        val wait = sentAt + STATUS_SPACING_MS - env.nowMs()
        if (wait > 0 && !newEpoch) {
            if (statusTimer == null) statusTimer = env.later(wait) { synchronized(lock) { statusTimer = null; queueStatus() } }
            return
        }
        sendStatus()
    }

    private fun sendStatus() {
        val l = link ?: return
        statusTimer?.invoke()
        statusTimer = null
        statusForce = false
        val v = values()
        val msg = JSONObject().put("type", "status").put("epoch", v.epoch).put("player", v.player)
            .put("match", v.match?.toJson() ?: JSONObject.NULL).put("offsetMs", v.offsetMs)
        l.clock.best()?.let { msg.put("rttMs", it.rttMs) }
        l.send(msg)
        sent = v
        sentAt = env.nowMs()
        heartbeatTimer?.invoke()
        heartbeatTimer = env.later(HEARTBEAT_MS) { synchronized(lock) { queueStatus(true) } }
    }

    private fun stopStatus() {
        statusTimer?.invoke(); heartbeatTimer?.invoke()
        statusTimer = null
        heartbeatTimer = null
        statusForce = false
    }

    // -----------------------------------------------------------------------------------------------------------------
    // Command checks and the command hold

    private fun member() {
        usable()
        if (connection != "connected" || link == null) throw PartyException("not_in_room", "not in a room")
    }

    private fun needMedia() { if (media == null) throw PartyException("invalid_message", "the room has no media") }
    private fun needControl() { if (!state.canControl) throw PartyException("forbidden", "only a controller may do this") }
    private fun needHost() { if (!state.isHost) throw PartyException("forbidden", "only the host may do this") }
    private fun needParticipant(peerId: String) {
        if (room?.participants?.any { it.peerId == peerId } != true) throw PartyException("invalid_message", "no participant $peerId")
    }

    private fun holdFor(re: String) {
        releaseHold()
        hold = Hold(re, env.later(HOLD_MS) { synchronized(lock) { hold = null; step() } })
    }

    private fun releaseHold() {
        hold?.let { it.cancel(); hold = null }
    }

    // -----------------------------------------------------------------------------------------------------------------
    // State and events

    private fun build(): OwpPartyState {
        val r = room
        val me = r?.participants?.firstOrNull { it.peerId == peerId }
        val isHost = me?.host == true
        return OwpPartyState(connection, peerId, r, media, match, choice, mismatch, candidates, offsetMs, player, endReason, me, isHost,
            isHost || (me != null && r?.control == "everyone"))
    }

    private fun publish() {
        val next = build()
        val prev = state
        fun same(a: Any?, b: Any?) = if (a is String || a is Number || a is Boolean) a == b else a === b
        val changed = !same(next.connection, prev.connection) || !same(next.peerId, prev.peerId) || !same(next.room, prev.room) ||
            !same(next.media, prev.media) || !same(next.match, prev.match) || !same(next.choice, prev.choice) || !same(next.mismatch, prev.mismatch) ||
            !same(next.candidates, prev.candidates) || !same(next.offsetMs, prev.offsetMs) || !same(next.player, prev.player) ||
            !same(next.endReason, prev.endReason) || !same(next.me, prev.me) || next.isHost != prev.isHost || next.canControl != prev.canControl
        if (!changed) return
        state = next
        for (l in stateListeners.toList()) try { l(next) } catch (e: Exception) { /* a listener that throws doesn't break the party */ }
    }

    private fun emit(event: OwpEvent) {
        for (l in eventListeners.toList()) try { l(event) } catch (e: Exception) { /* as above */ }
    }

    private fun actionEvent(action: OwpAction, room: OwpRoom, myPeerId: String?) = OwpEvent.Action(
        action.kind, action.by, room.participants.firstOrNull { it.peerId == action.by }, action.by != null && action.by == myPeerId, room)

    private fun participantEvents(before: OwpRoom, after: OwpRoom): List<OwpEvent> {
        val had = before.participants.map { it.peerId }.toSet()
        val has = after.participants.map { it.peerId }.toSet()
        return after.participants.filter { it.peerId !in had }.map { OwpEvent.ParticipantJoined(it) } +
            before.participants.filter { it.peerId !in has }.map { OwpEvent.ParticipantLeft(it) }
    }

    companion object {
        val CANCELLED = PartyException("cancelled", "cancelled by leave() or close()")
        private val NO_CANDIDATES: List<OwpCandidateEntry> = emptyList()
        private const val RESOLVE_TIMEOUT_MS = 30_000L
        private const val HELD_LOADING_MS = 500L
        private const val WALK_MAX_PROBES = 4
        private const val WALK_BUDGET_MS = 60_000L
        private const val HEARTBEAT_MS = 15_000L
        private const val STATUS_SPACING_MS = 250L
        private const val TICK_MS = 500L
        private const val HOLD_MS = 2000L
        private const val RESUME_MS = 300_000L
        private const val BACKOFF_FIRST_MS = 500L
        private const val BACKOFF_MAX_MS = 8000L
    }
}
