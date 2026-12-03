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
        for (path in listOf("/api/media-player/person/123", "/api/media-player/settings", "/api/media-player/livetv/backdrop", "/other/thing"))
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

    private var calls = 0
}
