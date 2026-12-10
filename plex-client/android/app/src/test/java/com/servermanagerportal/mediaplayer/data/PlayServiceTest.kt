package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

/** `/play` against what the JS client produced for 19 titles and settings (fetch stubbed for the writes and the warm-up). */
class PlayServiceTest {
    private val fixture = JSONObject(PlayServiceTest::class.java.getResourceAsStream("/fixtures/play.json")!!.bufferedReader().use { it.readText() })
    private val server = fixture.getJSONArray("servers").getJSONObject(0).let {
        PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN", if (it.has("local") && !it.isNull("local")) it.getBoolean("local") else null)
    }
    private val state = object : PlexState {
        override fun clientId() = "3031ebbd-fa71-4c34-b2ff-f96137f3c7a9"
        override fun enabledServers() = listOf(server)
        override fun allServers() = listOf(server)
        override fun enabledIds() = listOf(server.id)
    }

    private fun query(route: String) = route.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }

    @Test fun everyTitleAndSettingMatchesTheJsClient() {
        val cases = fixture.getJSONArray("cases")
        assertTrue(cases.length() >= 19)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")
            val requests = case.getJSONArray("requests").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            val real = requests.filter { it.optBoolean("real") }.associate { it.getString("url") to it.getString("body") }
            val stubs = requests.filter { !it.optBoolean("real") && !it.getString("url").contains("/identity") }
            val events = mutableListOf<String>()
            val transport = PlexTransport { url, _, _ ->
                real[url] ?: stubs.firstOrNull { it.getString("url") == url }?.also { events.add("GET $url") }?.getString("body")
                    ?: throw PlexHttpException(404, "not recorded: $url")
            }
            val sender = PlexSender { method, url, _, _ -> events.add("$method $url") }
            ItemService.clearCaches()
            val client = PlexClient(state, transport)
            val items = ItemService(client, state, transport, { emptyList() })
            val route = case.getString("route")
            val sessionOverride = case.optJSONObject("result")?.optString("sessionId").orEmpty()
            val service = PlayService(client, state, items, transport, sender, PlaySettings.from(case.getJSONObject("settings")),
                newSession = { sessionOverride }, background = { it() })
            val key = route.substringBefore('?').substringAfterLast('/')
            var result: JSONObject? = null
            var error: String? = null
            try { result = service.play(key, query(route)) } catch (e: PlexHttpException) { error = e.message }
            assertEquals("$name error", if (case.isNull("error")) null else case.getString("error"), error)
            assertEquals("$name warm-up and selection requests", stubs.map { "${it.getString("method")} ${it.getString("url")}" }, events)
            if (error == null) assertNull("$name: " + Fixture.same(result, case.get("result")), Fixture.same(result, case.get("result")))
        }
    }

    @Test fun clampsTheResumePointLikeTheJs() {
        assertEquals(0L, PlayService.clampPlayOffsetMs(4999.0, 100000.0))
        assertEquals(0L, PlayService.clampPlayOffsetMs(90000.0, 100000.0))
        assertEquals(60000L, PlayService.clampPlayOffsetMs(60000.5, 100000.0))
        assertEquals("audioStreamID=7&subtitleStreamID=0&allParts=1", PlayService.partStreamSelectionQuery("7", "os:abc").toString())
    }
}
