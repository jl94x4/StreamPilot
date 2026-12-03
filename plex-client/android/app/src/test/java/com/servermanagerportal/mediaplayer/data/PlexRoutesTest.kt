package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

/** The router hands each route to the right service: same answers as the recordings, and null when it should fall back. */
class PlexRoutesTest {
    private fun routes(f: Fixture) = PlexRoutes(PlexClient(f.state, f.transport), f.state, f.transport, { _, _, _, _ -> }, { _, _, _, _, _ -> }, { _, _, _ -> null },
        PlexRoutes.PlexTokens({ "TOKEN" }, { "TOKEN" }))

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
        for (path in listOf("/api/media-player/person/123", "/api/media-player/servers", "/api/media-player/settings", "/api/media-player/play/5", "/api/media-player/livetv/backdrop", "/other/thing"))
            assertNull(path, r.handle(path, "GET", "", JSONObject(), setOf("all")))
    }
}
