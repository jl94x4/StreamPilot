package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.util.Base64

/** Manage menu: reads match the JS on real recordings; writes send the same requests the JS did (fetch stubbed). */
class ManageServiceTest {
    private fun query(route: String) = route.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
    private fun parts(route: String): Pair<String, String> {
        val m = Regex("/item/([^/]+)/manage/([a-z]+)").find(route.substringBefore('?'))!!
        return m.groupValues[1] to m.groupValues[2]
    }

    @Test fun readsMatchTheJsClient() {
        for (name in listOf("mg_art_poster", "mg_art_art", "mg_art_logo", "mg_fields", "mg_matches", "mg_history")) {
            val f = Fixture(name)
            val (key, action) = parts(f.route)
            val svc = ManageService(PlexClient(f.state, f.transport), f.state, f.transport, { _, _, _, _ -> }, { _, _, _, _, _ -> })
            val actual = svc.manage(key, action, "GET", query(f.route), JSONObject())
            assertNull("$name: " + Fixture.same(actual, f.expected), Fixture.same(actual, f.expected))
        }
    }

    private class Sent(val method: String, val url: String, val body: ByteArray? = null, val type: String? = null)

    @Test fun writesSendTheSameRequestsAsTheJsClient() {
        val fixture = JSONObject(ManageServiceTest::class.java.getResourceAsStream("/fixtures/manage.json")!!.bufferedReader().use { it.readText() })
        val server = fixture.getJSONArray("servers").getJSONObject(0).let { PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN") }
        val state = object : PlexState {
            override fun clientId() = "fixture"
            override fun enabledServers() = listOf(server)
            override fun allServers() = listOf(server)
            override fun enabledIds() = listOf(server.id)
        }
        val cases = fixture.getJSONArray("cases")
        assertTrue(cases.length() > 15)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val name = case.getString("name")
            val expected = (0 until case.getJSONArray("requests").length()).map { case.getJSONArray("requests").getJSONObject(it) }
            val recorded = expected.filter { it.optBoolean("real") }.associate { it.getString("url") to it.getString("body") }
            val sent = mutableListOf<Sent>()
            val transport = PlexTransport { url, _, _ -> recorded[url] ?: """{"MediaContainer":{"size":0}}""" }
            val svc = ManageService(PlexClient(state, transport), state, transport,
                { method, url, _, _ -> sent.add(Sent(method, url)) },
                { method, url, headers, body, _ -> sent.add(Sent(method, url, body, headers["Content-Type"])) })
            val route = case.getString("route")
            val (key, action) = parts(route)
            var result: JSONObject? = null
            var error: String? = null
            try { result = svc.manage(key, action, case.getString("method"), query(route), case.optJSONObject("body") ?: JSONObject()) } catch (e: PlexHttpException) { error = e.message }
            assertEquals("$name error", case.opt("error").let { if (it == null || it == JSONObject.NULL) null else it.toString() }, error)
            val writes = expected.filter { !it.optBoolean("real") }
            assertEquals("$name request count (${sent.joinToString { it.method + " " + it.url }})", writes.size, sent.size)
            writes.forEachIndexed { j, want ->
                assertEquals("$name #$j method", want.getString("method"), sent[j].method)
                assertEquals("$name #$j url", want.getString("url"), sent[j].url)
                if (want.has("bodyB64")) {
                    assertEquals("$name #$j body", want.getString("bodyB64"), Base64.getEncoder().encodeToString(sent[j].body))
                    assertEquals("$name #$j content type", want.getString("contentType"), sent[j].type)
                }
            }
            if (error == null) assertNull("$name: " + Fixture.same(result, case.get("result")), Fixture.same(result, case.get("result")))
        }
    }
}

/** Artist facts and the subtitle download, against the JS client's recorded requests. */
class ItemSubRoutesExtrasTest {
    @Test fun artistFactsMatchTheJsClient() {
        ItemSubRoutes.clearCaches()
        ItemService.clearCaches()
        val f = Fixture("af_artist")
        val items = ItemService(PlexClient(f.state, f.transport), f.state, f.transport, { emptyList() })
        val key = f.route.substringBefore('?').substringBeforeLast('/').substringAfterLast('/')
        val actual = ItemSubRoutes(PlexClient(f.state, f.transport), f.state, items, transport = f.transport).artistFacts(key, f.route.substringAfter("server="))
        assertNull(Fixture.same(actual, f.expected))
    }

    @Test fun artistFactsRetryAfter503AndGiveUpOtherwise() {
        val f = Fixture("af_artist")
        val pms = f.transport
        var calls = 0
        val sleeps = mutableListOf<Long>()
        val flaky = PlexTransport { url, h, t -> if (url.contains("musicbrainz")) { calls++; throw PlexHttpException(503, "busy") } else pms.get(url, h, t) }
        ItemSubRoutes.clearCaches(); ItemService.clearCaches()
        val items = ItemService(PlexClient(f.state, flaky), f.state, flaky, { emptyList() })
        val facts = ItemSubRoutes(PlexClient(f.state, flaky), f.state, items, transport = flaky, sleep = { sleeps.add(it) }).artistFacts("615759", f.route.substringAfter("server="))
        assertEquals(2, calls)
        assertEquals(listOf(1200L, 1200L), sleeps)
        assertTrue(!facts.has("kind") && facts.getJSONArray("styles").length() > 0)
    }

    @Test fun subtitleDownloadSendsTheSameRequestsAsTheJsClient() {
        val fixture = JSONObject(ManageServiceTest::class.java.getResourceAsStream("/fixtures/subdl.json")!!.bufferedReader().use { it.readText() })
        val server = fixture.getJSONArray("servers").getJSONObject(0).let { PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN") }
        val state = object : PlexState {
            override fun clientId() = "fixture"
            override fun enabledServers() = listOf(server)
            override fun allServers() = listOf(server)
            override fun enabledIds() = listOf(server.id)
        }
        val cases = fixture.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val reqs = case.getJSONArray("requests")
            val reads = ArrayDeque((0 until reqs.length()).map { reqs.getJSONObject(it) }.filter { it.optBoolean("real") }.map { it.getString("url") to it.getString("body") })
            val puts = (0 until reqs.length()).map { reqs.getJSONObject(it) }.filter { !it.optBoolean("real") }
            val sent = mutableListOf<String>()
            val transport = PlexTransport { url, _, _ -> val next = reads.removeFirst(); assertEquals(next.first, url); next.second }
            val sender = PlexSender { method, url, _, _ -> sent.add("$method $url") }
            ItemService.clearCaches()
            val routes = ItemSubRoutes(PlexClient(state, transport), state, ItemService(PlexClient(state, transport), state, transport, { emptyList() }), transport = transport, sender = sender, sleep = {})
            val route = case.getString("route")
            var result: JSONObject? = null
            var error: String? = null
            try { result = routes.downloadSubtitle(route.substringBefore('?').substringBeforeLast('/').substringBeforeLast('/').substringAfterLast('/'), route.substringAfter("server="), case.getJSONObject("body").optString("key")) } catch (e: PlexHttpException) { error = e.message }
            assertEquals(case.getString("name"), if (case.isNull("error")) null else case.getString("error"), error)
            assertEquals(puts.map { "${it.getString("method")} ${it.getString("url")}" }, sent)
            assertTrue(reads.isEmpty())
            if (error == null) assertNull(Fixture.same(result, case.get("result")))
        }
    }
}
