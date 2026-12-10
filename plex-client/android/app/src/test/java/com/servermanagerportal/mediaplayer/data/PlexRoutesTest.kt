package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The router hands each route to the right service: same answers as the recordings, and null when it should fall back. */
class PlexRoutesTest {
    private fun routes(f: Fixture) = PlexRoutes.also { it.clearCaches() }.let { PlexRoutes(PlexClient(f.state, f.transport), f.state, f.transport, { _, _, _, _ -> }, { _, _, _, _, _ -> }, { _, _, _ -> null },
        PlexRoutes.PlexTokens({ "TOKEN" }, { "TOKEN" })) }

    private fun call(f: Fixture, groups: Set<String>, body: JSONObject = JSONObject()): JSONObject? {
        val path = f.route.substringBefore('?')
        return routes(f).handle(path, "GET", f.route.substringAfter('?', ""), body, groups)
    }

    private fun same(name: String, actual: JSONObject?, f: Fixture) {
        assertNotNull("$name: not handled", actual)
        assertNull("$name: " + Fixture.same(actual, f.expected), Fixture.same(actual, f.expected))
    }

    @Test fun routesToTheServicesTheRecordingsCover() {
        ItemService.clearCaches(); LibraryBrowse.clearCaches(); ActivityPages.clearCaches(); LiveTvService.clearCaches()
        for ((name, group) in listOf("itm_movie" to "item", "sub_cast_movie" to "item", "sub_more_movie" to "item", "libpage" to "browse", "srch" to "search",
            "pg_studio" to "pages", "act_hist" to "activity", "pl_list" to "playlists", "pl_items" to "playlists", "ltv_src" to "livetv", "mg_fields" to "manage")) {
            val f = Fixture(name)
            same(name, call(f, setOf(group)), f)
        }
    }

    @Test fun groupsCanBeSwitchedOnTogether() {
        val f = Fixture("pl_list")
        same("all", call(f, setOf("all")), f)
    }

    @Test fun fallsBackWhenTheGroupIsOffOrTheRouteIsNotPorted() {
        val f = Fixture("itm_movie")
        assertNull(call(f, setOf("browse")))
        assertNull(call(f, emptySet()))
        val r = routes(f)
        for (path in listOf("/api/media-player/settings", "/other/thing"))
            assertNull(path, r.handle(path, "GET", "", JSONObject(), setOf("all")))
    }

    @Test fun theGetCacheServesRepeatsUnlessTheWebLayerKeepsItsOwn() {
        val f = Fixture("libraries")
        val counted = PlexTransport { url, headers, t -> calls++; f.transport.get(url, headers, t) }
        fun router() = PlexRoutes(PlexClient(f.state, counted), f.state, counted, { _, _, _, _ -> }, { _, _, _, _, _ -> }, { _, _, _ -> null }, PlexRoutes.PlexTokens({ "T" }, { "T" }))
        val path = f.route.substringBefore('?'); val query = f.route.substringAfter('?', "")
        PlexRoutes.clearCaches(); calls = 0
        router().handle(path, "GET", query, JSONObject(), setOf("all"))
        val first = calls
        router().handle(path, "GET", query, JSONObject(), setOf("all"))
        org.junit.Assert.assertEquals("second call is cached", first, calls)
        router().handle(path, "GET", query, JSONObject(), setOf("all"), JSONObject().put("webCache", true))
        org.junit.Assert.assertTrue("web layer owns the cache", calls > first)
        router().handle("/api/media-player/servers", "POST", "", JSONObject(), setOf("all"))
        val before = calls
        router().handle(path, "GET", query, JSONObject(), setOf("all"))
        org.junit.Assert.assertTrue("a servers write empties it", calls > before)
    }

    /** The sign-in answers are opt-in (named, never part of `all`) and read only: nothing is written, no server is searched for. */
    @Test fun authRoutesAreOptInAndWriteNothing() {
        val written = ArrayList<String>()
        val store = object : KeyValueWriter {
            val map = mapOf("plexClient.plexOwnerToken" to "OWN", "plexClient.sessionToken" to "OWN")
            override fun get(key: String) = map[key]
            override fun put(key: String, value: String) { written.add(key) }
            override fun remove(key: String) { written.add(key) }
        }
        val users = """{"users":[{"id":1,"uuid":"u1","title":"Owner","admin":true,"protected":false},{"id":2,"uuid":"u2","title":"Kid","admin":false,"protected":true}]}"""
        val transport = PlexTransport { url, _, _ -> if (url.contains("/home/users")) users else throw PlexHttpException(404, "nope") }
        val f = Fixture("itm_movie")
        val r = PlexRoutes(PlexClient(f.state, transport), f.state, transport, { _, _, _, _ -> }, { _, _, _, _, _ -> }, { _, _, _ -> null },
            PlexRoutes.PlexTokens({ "OWN" }, { "OWN" }), authStore = store)
        val path = "/api/auth/plex/home-profiles"
        assertNull("off when the group is off", r.handle(path, "GET", "", JSONObject(), setOf("browse")))
        val answer = r.handle(path, "GET", "", JSONObject(), setOf("auth"))
        assertNotNull(answer)
        org.junit.Assert.assertTrue(answer!!.getBoolean("available"))
        org.junit.Assert.assertEquals(2, answer.getJSONArray("users").length())
        assertNull("a write is not handled", r.handle(path, "POST", "", JSONObject(), setOf("auth")))
        org.junit.Assert.assertTrue("nothing written: $written", written.isEmpty())
    }

    /** The write routes (opt-in `authwrites`) save nothing themselves: the key changes come back in `_writes` for the JS to store. */
    @Test fun authWritesAreReportedNotStored() {
        val mirrored = object : KeyValueStore { override fun get(key: String) = if (key == "plexClient.plexClientId") "cid" else null }
        val resources = """[{"clientIdentifier":"m","name":"Mine","owned":true,"product":"Plex Media Server","provides":"server","accessToken":"tok-m",
            "connections":[{"uri":"https://m.plex.direct:32400","local":true,"relay":false,"protocol":"https"}]}]"""
        val transport = PlexTransport { url, _, _ -> when {
            url.contains("/api/v2/pins/") -> """{"authToken":"NEWTOKEN"}"""
            url.contains("/home/users") -> """{"users":[{"id":1,"uuid":"u1","title":"Owner","admin":true,"protected":false}]}"""
            url.contains("resources") -> resources
            url.contains("/identity") -> "{}"
            else -> throw PlexHttpException(404, "nope") } }
        val f = Fixture("itm_movie")
        val r = PlexRoutes(PlexClient(f.state, transport), f.state, transport, { _, _, _, _ -> }, { _, _, _, _, _ -> }, { _, _, _ -> """{"id":5,"code":"ABCD"}""" },
            PlexRoutes.PlexTokens({ "" }, { "" }), authStore = mirrored)
        assertNull("off when the group is off", r.handle("/api/auth/plex/callback", "POST", "", JSONObject().put("pinId", "5"), setOf("browse", "auth")))
        val g = setOf("authwrites")
        val login = r.handle("/api/auth/plex/login", "POST", "", JSONObject(), g)!!
        org.junit.Assert.assertEquals("ABCD", login.getString("code"))
        val done = r.handle("/api/auth/plex/callback", "POST", "", JSONObject().put("pinId", "5"), g)!!
        org.junit.Assert.assertEquals("NEWTOKEN", done.getString("sessionToken"))
        val w = done.getJSONObject("_writes")
        org.junit.Assert.assertEquals("NEWTOKEN", w.getString("plexClient.sessionToken"))
        org.junit.Assert.assertEquals("NEWTOKEN", w.getString("plexClient.plexOwnerToken"))
        org.junit.Assert.assertEquals("1", w.getString("plexClient.plexHomeUserId"))
        org.junit.Assert.assertTrue(w.getString("plexClient.plexServers").contains("m.plex.direct"))
        val out = r.handle("/api/auth/logout", "GET", "", JSONObject(), g)!!
        org.junit.Assert.assertTrue(out.getJSONObject("_writes").isNull("plexClient.sessionToken"))
    }

    /** `POST /servers` is opt-in too, and reports the new server keys instead of storing them. */
    @Test fun serverSelectionIsReportedNotStored() {
        val list = """{"servers":[{"id":"a","name":"A","uri":"https://a","accessToken":"ta"},{"id":"b","name":"B","uri":"https://b","accessToken":"tb"}],"enabledIds":[]}"""
        val mirrored = object : KeyValueStore { override fun get(key: String) = if (key == "plexClient.plexServers") list else null }
        val f = Fixture("itm_movie")
        val transport = PlexTransport { _, _, _ -> null }
        val r = PlexRoutes(PlexClient(f.state, transport), f.state, transport, { _, _, _, _ -> }, { _, _, _, _, _ -> }, { _, _, _ -> null },
            PlexRoutes.PlexTokens({ "T" }, { "T" }), authStore = mirrored)
        val body = JSONObject("""{"enabledIds":["b","zzz"]}""")
        assertNull("off when the group is off", r.handle("/api/media-player/servers", "POST", "", body, setOf("browse")))
        val out = r.handle("/api/media-player/servers", "POST", "", body, setOf("authwrites"))!!
        val w = out.getJSONObject("_writes")
        org.junit.Assert.assertTrue(w.getString("plexClient.plexServers").contains("\"enabledIds\":[\"b\"]"))
        org.junit.Assert.assertTrue(w.getString("plexClient.plexServer").contains("\"id\":\"b\""))
        org.junit.Assert.assertEquals(listOf(true, false), (0 until 2).map { out.getJSONArray("servers").getJSONObject(it).getBoolean("enabled") }.reversed())
    }

    private var calls = 0
}
