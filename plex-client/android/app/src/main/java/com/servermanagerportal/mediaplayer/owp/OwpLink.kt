package com.servermanagerportal.mediaplayer.owp

import org.json.JSONObject
import java.util.concurrent.CompletableFuture

/** One open or opening WebSocket as the link sees it. */
interface OwpSocket {
    val isOpen: Boolean
    fun send(text: String): Boolean
    fun close(code: Int)
}

/** What a socket tells the link; callable from any thread. */
interface OwpSocketEvents {
    fun onOpen()
    fun onText(text: String)
    /** A binary frame: the link ignores it but it does not count as silence. */
    fun onBinary()
    /** The socket closed with a status code (1006 when it dropped without one). */
    fun onClosed(code: Int)
    /** The socket failed before it opened. */
    fun onFailure()
}

/** Sockets, the monotonic clock and timers, so the link can run on a fake of each in tests. */
interface OwpEnv {
    fun nowMs(): Long
    /** May throw; the link then fails as unreachable. */
    fun connect(url: String, events: OwpSocketEvents): OwpSocket
    /** Runs [task] once after [delayMs]; the result cancels it. */
    fun later(delayMs: Long, task: () -> Unit): () -> Unit
    /** Runs [task] as soon as the current piece of work is done, before any later timer or event (a microtask). */
    fun post(task: () -> Unit)
}

/**
 * One WebSocket to a relay with its own clock (a port of link.js, SDK.md 5): opened within the connect timeout, pings at
 * open, +500 and +1000, then every 5000 ms from open; closed with status 1000 after 15 s without any message.
 * [onClose] runs once when the link fails, the relay closes it or it falls silent; [close] ends it without calling it.
 * Every entry point takes one lock, so a transport may call from its own threads.
 */
class OwpLink(val url: String, private val env: OwpEnv, private val lock: Any = Any()) {
    val clock = OwpClock()
    /** Completes when the socket opens; fails with `unreachable` when it fails or takes longer than the connect timeout. */
    val opened = CompletableFuture<Unit>()
    @Volatile var onMessage: (JSONObject) -> Unit = {}
    @Volatile var onClose: (Int?) -> Unit = {}
    @Volatile var onPong: () -> Unit = {}

    private var ws: OwpSocket? = null
    private var openedAt = 0L
    private var pings = 0
    private var done = false
    private var cancelOpen: () -> Unit = {}
    private var cancelPing: () -> Unit = {}
    private var cancelSilence: () -> Unit = {}

    private val events = object : OwpSocketEvents {
        override fun onOpen() {
            synchronized(lock) {
                cancelOpen()
                if (done) return
                openedAt = env.nowMs()
                armSilence()
                ping()
                opened.complete(Unit)
            }
        }
        override fun onText(text: String) { synchronized(lock) { receive(text) } }
        override fun onBinary() {}
        override fun onClosed(code: Int) { synchronized(lock) { cancelOpen(); finish(code) } }
        override fun onFailure() { synchronized(lock) { cancelOpen(); finish(null) } }
    }

    init {
        synchronized(lock) {
            cancelOpen = env.later(CONNECT_TIMEOUT_MS) { synchronized(lock) { finish(null) } }
            try {
                ws = env.connect(url, events)
            } catch (e: Exception) {
                cancelOpen()
                env.post { synchronized(lock) { finish(null) } }
            }
        }
    }

    val isOpen: Boolean get() = synchronized(lock) { !done && ws?.isOpen == true }

    /** Sends one message; false when the socket isn't open. */
    fun send(msg: JSONObject): Boolean {
        synchronized(lock) {
            val socket = ws
            if (done || socket == null || !socket.isOpen) return false
            socket.send(OwpJson.stringify(msg))
            return true
        }
    }

    /** Closes the socket without calling [onClose]. */
    fun close(code: Int = 1000) {
        synchronized(lock) {
            if (done) return
            stop()
            try { ws?.close(code) } catch (e: Exception) { /* a socket that never opened may throw; it is gone either way */ }
            failOpened()
        }
    }

    private fun stop() {
        done = true
        cancelPing()
        cancelSilence()
    }

    /** Whoever waits on [opened] hears of the failure last, after the socket is closed and [onClose] has run (the SDK's promise settles after the same code). */
    private fun failOpened() { opened.completeExceptionally(PartyException("unreachable", "could not connect to $url")) }

    private fun finish(code: Int?) {
        if (done) return
        stop()
        try { ws?.close(1000) } catch (e: Exception) { /* already closing */ }
        onClose(code)
        failOpened()
    }

    private fun armSilence() {
        cancelSilence()
        cancelSilence = env.later(SILENCE_MS) { synchronized(lock) { finish(null) } }
    }

    private fun ping() {
        if (done) return
        val id = ++pings
        clock.ping("n$id", env.nowMs())
        if (!done && ws?.isOpen == true) ws!!.send(OwpJson.stringify(JSONObject().put("type", "ping").put("id", id)))
        val due = if (pings < BURST) pings * BURST_SPACING_MS else (pings - BURST + 1) * PING_INTERVAL_MS
        cancelPing = env.later(maxOf(0L, openedAt + due - env.nowMs())) { synchronized(lock) { ping() } }
    }

    private fun receive(text: String) {
        if (done) return
        armSilence()
        val msg = try { OwpJson.parse(text) } catch (e: IllegalArgumentException) { return }
        if (msg !is JSONObject || msg.opt("type") !is String) return
        if (msg.getString("type") == "pong") {
            val id = msg.opt("id")
            val serverTime = msg.opt("serverTime")
            val key = when (id) {
                is String -> "s$id"
                is Number -> id.toDouble().let { d -> "n" + if (d == Math.floor(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString() }
                else -> return
            }
            if (!OwpJson.isInt(serverTime, 0)) return
            clock.pong(key, OwpJson.long(serverTime), env.nowMs())
            onPong()
            return
        }
        onMessage(msg)
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val SILENCE_MS = 15_000L
        const val BURST = 3
        const val BURST_SPACING_MS = 500L
        const val PING_INTERVAL_MS = 5000L
    }
}
