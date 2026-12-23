package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

/**
 * Replays the write routes against the requests the JS client made for the same calls (recorded with fetch stubbed,
 * so nothing reached a real Plex server): same method, same URL, same session header.
 */
class PlexWritesTest {
    private val fixture = JSONObject(
        PlexWritesTest::class.java.getResourceAsStream("/fixtures/writes.json")!!.bufferedReader().use { it.readText() },
    )
    private val server = fixture.getJSONArray("servers").getJSONObject(0).let { PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN") }
    private val state = object : PlexState {
        override fun clientId() = "fixture"
        override fun enabledServers() = listOf(server)
        override fun allServers() = listOf(server)
        override fun enabledIds() = listOf(server.id)
    }

    private class Sent(val method: String, val url: String, val session: Map<String, String>)

    private fun sessionOf(h: Map<String, String>) = h.filterKeys { it.contains("session", ignoreCase = true) }

    private fun query(route: String) = route.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }

    private fun runCase(case: JSONObject, sent: MutableList<Sent>, recorded: Map<String, String>): JSONObject {
        val transport = PlexTransport { url, headers, _ ->
            sent.add(Sent("GET", url, sessionOf(headers)))
            recorded[url] ?: """{"MediaContainer":{"size":0}}"""
        }
        val sender = PlexSender { method, url, headers, _ -> sent.add(Sent(method, url, sessionOf(headers))) }
        val client = PlexClient(state, transport)
        val writes = PlexWrites(client, state, transport, sender, accountToken = { "TOKEN" })
        val route = case.getString("route")
        val path = route.substringBefore('?')
        val q = query(route)
        val method = case.getString("method")
        val body = case.optJSONObject("body") ?: JSONObject()
        val tail = path.substringAfterLast('/')
        return when {
            path.endsWith("/timeline") -> writes.timeline(body)
            path.contains("/scrobble/") -> writes.scrobble("scrobble", tail, q["server"])
            path.contains("/unscrobble/") -> writes.scrobble("unscrobble", tail, q["server"])
            path.endsWith("/rate") -> writes.rate(path.substringBeforeLast("/rate").substringAfterLast('/'), body, q["server"])
            path.contains("/progress/") -> writes.removeProgress(tail, q["server"])
            path.endsWith("/scan") -> writes.scanLibrary(URLDecoder.decode(path.substringBeforeLast("/scan").substringAfterLast('/'), "UTF-8"), body.optBoolean("refresh", false))
            path.endsWith("/refresh") -> writes.refreshItem(path.substringBeforeLast("/refresh").substringAfterLast('/'), q["server"])
            path.endsWith("/collection-targets") -> writes.collectionTargets(q["ratingKey"] ?: "", q["serverId"])
            path.endsWith("/collections") -> writes.createCollection(body)
            path.endsWith("/items") -> writes.addToCollection(path.substringBeforeLast("/items").substringAfterLast('/'), body)
            path.endsWith("/watchlist") -> writes.watchlistChange(method, body, q)
            else -> error("unhandled case ${case.getString("name")}")
        }
    }

    @Test fun everyWriteSendsTheSameRequestsAsTheJsClient() {
        val cases = fixture.getJSONArray("cases")
        assertTrue(cases.length() > 10)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")
            val expected = case.getJSONArray("requests")
            val recorded = (0 until expected.length()).map { expected.getJSONObject(it) }
                .filter { it.optBoolean("real") }.associate { it.getString("url") to it.getString("body") }
            val sent = mutableListOf<Sent>()
            val result = runCase(case, sent, recorded)
            assertEquals("$name: request count (${sent.joinToString { it.method + " " + it.url }})", expected.length(), sent.size)
            for (j in 0 until expected.length()) {
                val want = expected.getJSONObject(j)
                assertEquals("$name #$j method", want.getString("method"), sent[j].method)
                assertEquals("$name #$j url", want.getString("url"), sent[j].url)
                val wantSession = want.optJSONObject("headers")
                if (wantSession != null) assertEquals("$name #$j session header", wantSession.keys().asSequence().associateWith { wantSession.getString(it) }, sent[j].session)
            }
            assertNull("$name: " + Fixture.same(result, case.get("result")), Fixture.same(result, case.get("result")))
        }
    }

    @Test fun removeFromContinueWatchingFallsBackToClearingProgress() {
        val calls = mutableListOf<String>()
        val transport = PlexTransport { _, _, _ -> "{}" }
        val sender = PlexSender { method, url, _, _ ->
            calls.add("$method ${url.substringBefore('?').substringAfter(".test:32400")}")
            if (method == "PUT") throw PlexHttpException(404, "no")
        }
        PlexWrites(PlexClient(state, transport), state, transport, sender).removeProgress("123", server.id)
        assertEquals(listOf("PUT /actions/removeFromContinueWatching", "DELETE /:/progress"), calls)
    }

    private fun addToContinue(metadata: String): Pair<JSONObject?, List<String>> {
        val calls = ArrayList<String>()
        val transport = PlexTransport { _, _, _ -> """{"MediaContainer":{"Metadata":[$metadata]}}""" }
        val sender = PlexSender { method, url, _, _ -> calls.add(method + " " + url.substringAfter("/:/").substringBefore("&X-Plex")) }
        val done = try { PlexWrites(PlexClient(state, transport), state, transport, sender).addToContinueWatching("123", server.id) } catch (e: PlexHttpException) { null }
        return done to calls
    }

    @Test fun addingToContinueWatchingMarksJustOverAMinute() {
        val (done, calls) = addToContinue("""{"ratingKey":"123","type":"movie","duration":5400000}""")
        assertEquals(61000L, done?.optLong("timeMs"))
        assertEquals(listOf("GET progress?identifier=com.plexapp.plugins.library&key=123&time=61000&state=stopped"), calls)
    }

    @Test fun addingToContinueWatchingNeverLosesAPlace() {
        val (done, _) = addToContinue("""{"ratingKey":"123","type":"movie","duration":5400000,"viewOffset":1800000}""")
        assertEquals(1800000L, done?.optLong("timeMs"))
    }

    @Test fun aClipTooShortIsNotAddedAsItWouldCountAsWatched() {
        val (done, calls) = addToContinue("""{"ratingKey":"123","type":"movie","duration":90000}""")
        assertEquals(null, done)
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun removeFromContinueWatchingFailsWhenPlexRefusesBoth() {
        val transport = PlexTransport { _, _, _ -> "{}" }
        val sender = PlexSender { _, _, _, _ -> throw PlexHttpException(403, "no") }
        val thrown = try { PlexWrites(PlexClient(state, transport), state, transport, sender).removeProgress("123", server.id); null } catch (e: PlexHttpException) { e }
        assertEquals("Plex would not remove this from Continue Watching.", thrown?.message)
    }

    @Test fun watchlistNeedsAnIdAndASignedInAccount() {
        val transport = PlexTransport { _, _, _ -> "{}" }
        val sender = PlexSender { _, _, _, _ -> }
        fun failure(token: String, body: JSONObject) = try {
            PlexWrites(PlexClient(state, transport), state, transport, sender, accountToken = { token }).watchlistChange("POST", body, emptyMap()); ""
        } catch (e: PlexHttpException) { e.message ?: "" }
        assertEquals("Missing watchlist id", failure("t", JSONObject()))
        assertEquals("Not signed in to Plex", failure("", JSONObject().put("guid", "plex://movie/abc")))
    }

    @Test fun timelineWithoutAKeyOrServerSendsNothing() {
        val sent = mutableListOf<String>()
        val transport = PlexTransport { url, _, _ -> sent.add(url); "{}" }
        val writes = PlexWrites(PlexClient(state, transport), state, transport, { _, _, _, _ -> })
        assertTrue(writes.timeline(JSONObject()).getBoolean("ok"))
        assertEquals(emptyList<String>(), sent)
        val none = object : PlexState {
            override fun clientId() = "c"
            override fun enabledServers() = emptyList<PlexServer>()
        }
        val lonely = PlexWrites(PlexClient(none, transport), none, transport, { _, _, _, _ -> })
        assertTrue(lonely.timeline(JSONObject().put("ratingKey", "5")).getBoolean("ok"))
        assertEquals(emptyList<String>(), sent)
    }
}
