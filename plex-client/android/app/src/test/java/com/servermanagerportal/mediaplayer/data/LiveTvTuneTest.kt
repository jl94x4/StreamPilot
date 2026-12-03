package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Live TV tune / stop against the requests and replies recorded from the JS client (fetch stubbed, no tuner touched). */
class LiveTvTuneTest {
    private val fixture = JSONObject(LiveTvTuneTest::class.java.getResourceAsStream("/fixtures/ltune.json")!!.bufferedReader().use { it.readText() })
    private val server = fixture.getJSONArray("servers").getJSONObject(0).let { PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN") }
    /** The JS's client id shows up as the session id of a successful tune. */
    private val clientId = fixture.getJSONArray("cases").getJSONObject(0).getJSONObject("result").getString("sessionId")
    private val state = object : PlexState {
        override fun clientId() = clientId
        override fun enabledServers() = listOf(server)
        override fun allServers() = listOf(server)
        override fun enabledIds() = listOf(server.id)
    }

    @Test fun everyCaseSendsTheSameRequestsAndReturnsTheSameResult() {
        val cases = fixture.getJSONArray("cases")
        assertTrue(cases.length() >= 8)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")
            val recorded = case.getJSONArray("requests").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            var next = 0
            val seen = mutableListOf<String>()
            fun serve(method: String, url: String): String {
                seen.add("$method $url")
                val want = recorded.getOrNull(next++) ?: error("$name: unexpected request $method $url (so far ${seen})")
                assertEquals("$name #${next - 1}", "${want.getString("method")} ${want.getString("url")}", "$method $url")
                val status = want.getInt("status")
                if (status >= 400) throw PlexHttpException(status, plexErrorMessage(status, want.getString("body")))
                return want.getString("body")
            }
            val transport = PlexTransport { url, _, _ -> serve("GET", url) }
            val poster = PlexPoster { url, _, _ -> serve("POST", url) }
            val svc = LiveTvTune(PlexClient(state, transport), state, transport, poster)
            val route = case.getString("route")
            val body = case.optJSONObject("body") ?: JSONObject()
            var result: JSONObject? = null
            var error: String? = null
            try { result = if (route.endsWith("/tune")) svc.tune(body, null) else svc.stop(body, null) } catch (e: PlexHttpException) { error = e.message }
            assertEquals("$name error", if (case.isNull("error")) null else case.getString("error"), error)
            assertEquals("$name request count", recorded.size, next)
            if (error == null) assertNull("$name: " + Fixture.same(result, case.get("result")), Fixture.same(result, case.get("result")))
        }
    }

    @Test fun parsesTheNestedTuneReplyPlexSends() {
        val reply = JSONObject("""{"MediaContainer":{"MediaSubscription":[{"MediaGrabOperation":[{"Metadata":{"ratingKey":"9","key":"/livetv/sessions/s1/x","Media":[{"Part":[{"key":"/livetv/sessions/s1/0/index.m3u8"}]}]}}]}]}}""")
        val tune = LiveTvTune.parseLiveTvTune(reply)
        assertEquals("s1", tune.sessionId)
        assertEquals("9", tune.ratingKey)
        assertEquals("/livetv/sessions/s1/0/index.m3u8", LiveTvTune.livePlaybackPath(tune))
        assertEquals("", LiveTvTune.livePlaybackPath(LiveTvTune.parseLiveTvTune(null)))
    }
}
