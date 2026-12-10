package com.servermanagerportal.mediaplayer.owp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Runs the link on a fake socket and a fake clock, and replays the scenarios the TypeScript Link logged (owp-fixtures.mjs). */
class OwpLinkTest {
    private class Timer(val due: Long, val order: Int, val task: () -> Unit) { var live = true }

    /** Two clocks like the Node run: a timer made while firing is due `now` plus its delay, with `now` already at the step's end. */
    private class FakeEnv(val log: JSONArray) : OwpEnv {
        var now = 0L
        private val posted = ArrayDeque<() -> Unit>()
        var socketOpen = false
        var events: OwpSocketEvents? = null
        private val timers = ArrayList<Timer>()
        private var seq = 0
        override fun nowMs() = now
        override fun later(delayMs: Long, task: () -> Unit): () -> Unit { val t = Timer(now + maxOf(0, delayMs), seq++, task); timers.add(t); return { t.live = false } }
        override fun post(task: () -> Unit) { posted.addLast(task) }
        fun drain() { while (posted.isNotEmpty()) posted.removeFirst()() }
        override fun connect(url: String, events: OwpSocketEvents): OwpSocket {
            this.events = events
            log.put(JSONArray().put("connect").put(now).put(url))
            return object : OwpSocket {
                override val isOpen get() = socketOpen
                override fun send(text: String): Boolean { log.put(JSONArray().put("sent").put(now).put(JSONObject(text))); return true }
                override fun close(code: Int) { log.put(JSONArray().put("wsclose").put(now).put(code)) }
            }
        }
        fun advance(ms: Long) {
            var left = ms
            while (left > 0) {
                val step = minOf(50L, left)
                left -= step
                now += step
                while (true) {
                    val next = timers.filter { it.live && it.due <= now }.minWithOrNull(compareBy({ it.due }, { it.order })) ?: break
                    next.live = false
                    next.task()
                }
                drain()
            }
        }
    }

    private val fx = JSONObject(javaClass.getResourceAsStream("/owp/fixtures.json")!!.readBytes().toString(Charsets.UTF_8)).getJSONObject("links")

    private fun replay(script: JSONArray): JSONArray {
        val log = JSONArray()
        val env = FakeEnv(log)
        val link = OwpLink("wss://x/v1/ws", env)
        link.onMessage = { m -> log.put(JSONArray().put("message").put(env.now).put(m)) }
        link.onClose = { c -> log.put(JSONArray().put("onClose").put(env.now).put(c ?: JSONObject.NULL)) }
        link.onPong = { log.put(JSONArray().put("onPong").put(env.now)) }
        for (n in 0 until script.length()) {
            val step = script.getJSONArray(n)
            when (step.getString(0)) {
                "advance" -> env.advance(step.getLong(1))
                "open" -> { env.socketOpen = true; env.events!!.onOpen() }
                "recv" -> env.events!!.onText(step.getString(1))
                "serverClose" -> { env.socketOpen = false; env.events!!.onClosed(step.getInt(1)) }
                "send" -> log.put(JSONArray().put("sendResult").put(env.now).put(link.send(step.getJSONObject(1))))
                "close" -> link.close(step.getInt(1))
                "bestOffset" -> {
                    val b = link.clock.best()
                    log.put(JSONArray().put("best").put(env.now).put(if (b == null) JSONObject.NULL else JSONObject().put("offsetMs", b.offsetMs).put("rttMs", b.rttMs)))
                }
                else -> fail("unknown step $step")
            }
        }
        val state = when {
            link.opened.isCompletedExceptionally -> try { link.opened.get(); "?" } catch (e: Exception) { (e.cause as PartyException).code }
            link.opened.isDone -> "open"
            else -> "pending"
        }
        log.put(JSONArray().put("opened").put(env.now).put(state))
        return log
    }

    @Test fun scenariosMatchTheSdk() {
        val names = fx.keys().asSequence().toList()
        assertTrue(names.size >= 9)
        for (name in names) {
            val c = fx.getJSONObject(name)
            assertEquals(name, OwpJson.stringify(c.getJSONArray("log"), true), OwpJson.stringify(replay(c.getJSONArray("script")), true))
        }
    }

    @Test fun strictParse() {
        for (ok in listOf("{}", "[]", " {\"a\":[1,2.5,-3e2,true,false,null,\"x\\u00e9\\n\"]} ", "0", "\"s\"")) OwpJson.parse(ok)
        for (bad in listOf("", "{'a':1}", "{a:1}", "[1,]", "{\"a\":1,}", "{\"a\":1} x", "01", "1.", "tru", "\"a\nb\"", "\"\\x\"", "nul", "[1 2]", "{\"a\" 1}", "\"\\u12G4\"")) {
            try { OwpJson.parse(bad); fail("accepted: $bad") } catch (e: IllegalArgumentException) { }
        }
    }

    @Test fun connectThrowingFailsAsUnreachable() {
        val log = JSONArray()
        val env = object : OwpEnv {
            val inner = FakeEnv(log)
            override fun nowMs() = inner.now
            override fun later(delayMs: Long, task: () -> Unit) = inner.later(delayMs, task)
            override fun post(task: () -> Unit) = inner.post(task)
            override fun connect(url: String, events: OwpSocketEvents): OwpSocket = throw IllegalStateException("no network")
        }
        var closed: Int? = -1
        val link = OwpLink("wss://x/v1/ws", env)
        link.onClose = { closed = it }
        env.inner.advance(50)
        assertNull(closed)
        assertTrue(link.opened.isCompletedExceptionally)
        assertFalse(link.isOpen)
    }
}
