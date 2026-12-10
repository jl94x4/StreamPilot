package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoTest {
    private var clock = 0L
    private val memo = Memo(45_000L) { clock }
    private var builds = 0
    private fun build() = JSONObject().put("n", ++builds)

    @Test fun anAnswerIsBuiltOnceWhileItIsFresh() {
        assertEquals(1, memo.get("a", ::build).getInt("n"))
        clock += 45_000
        assertEquals(1, memo.get("a", ::build).getInt("n"))
        clock += 1
        assertEquals(2, memo.get("a", ::build).getInt("n"))
    }

    @Test fun aDifferentKeyOrAClearBuildsAgain() {
        memo.get("a", ::build)
        assertEquals(2, memo.get("b", ::build).getInt("n"))
        memo.clear()
        assertEquals(3, memo.get("b", ::build).getInt("n"))
    }

    @Test fun callersGetTheirOwnCopyAndAFailureIsNotKept() {
        memo.get("a", ::build).put("n", 99)
        assertEquals(1, memo.get("a", ::build).getInt("n"))
        memo.clear()
        try { memo.get("a") { error("down") } } catch (_: IllegalStateException) { }
        assertEquals(2, memo.get("a", ::build).getInt("n"))
    }

    @Test fun twoCallersAtOnceShareOneBuild() {
        val gate = java.util.concurrent.CountDownLatch(1)
        var slow = 0
        val results = java.util.Collections.synchronizedList(mutableListOf<Int>())
        val threads = (1..2).map { Thread { results.add(memo.get("w") { slow++; gate.await(); JSONObject().put("n", slow) }.getInt("n")) }.also { it.start() } }
        Thread.sleep(100); gate.countDown(); threads.forEach { it.join() }
        assertEquals(1, slow)
        assertEquals(listOf(1, 1), results.toList())
    }
}
