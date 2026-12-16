package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HomeServiceTest {
    private val a = PlexServer("a", "Mine", "http://a.test:32400", "t")
    private val b = PlexServer("b", "Friend", "http://b.test:32400", "t")
    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = listOf(a, b)
    }
    private val client = PlexClient(state) { _, _, _ -> "{}" }

    @Before fun reset() = HomeService.clearCaches()

    private fun hub(id: String, title: String, vararg keys: String, server: String = "a") = JSONObject(
        """{"identifier":"$id","title":"$title","items":[${keys.joinToString(",") { """{"ratingKey":"$it","serverId":"$server"}""" }}]}""",
    )

    private fun result(s: PlexServer, vararg hubs: JSONObject, partial: Boolean = false) =
        HomeResult(s, hubs.toList(), emptyList(), listOf(JSONObject().put("key", "${s.id}::1")), partial)

    private fun service(servers: List<PlexServer>, load: (PlexServer, Boolean, Boolean) -> HomeResult?) =
        HomeService(client, servers, shuffler = { it }, loadServer = load)

    private fun ids(p: JSONObject) = (0 until p.getJSONArray("hubs").length()).map { p.getJSONArray("hubs").getJSONObject(it).getString("identifier") }

    @Test fun singleServerKeepsIdentifiers() {
        val p = service(listOf(a)) { s, _, _ -> result(s, hub("custom.x", "Marvel", "1")) }.load()
        assertEquals(listOf("custom.x"), ids(p))
        assertFalse(p.getBoolean("partial"))
        assertEquals(1, p.getJSONArray("libraries").length())
    }

    @Test fun manyServersPrefixIdentifiersAndMergeSameTitles() {
        val p = service(listOf(a, b)) { s, _, _ ->
            result(s, hub("custom.x", "Marvel", if (s.id == "a") "1" else "2", server = s.id))
        }.load()
        assertEquals(listOf("a:custom.x"), ids(p))
        assertEquals(2, p.getJSONArray("hubs").getJSONObject(0).getJSONArray("items").length())
    }

    @Test fun allServersFailingGivesAnEmptyPartialPayload() {
        val p = service(listOf(a, b)) { _, _, _ -> null }.load()
        assertTrue(p.getBoolean("partial"))
        assertEquals(0, p.getJSONArray("hubs").length())
    }

    @Test fun lateServerKeepsItsLastRowsWithoutContinueAndIsPartial() {
        var friendSlow = false
        val svc = service(listOf(a, b)) { s, _, _ ->
            if (s.id == "b" && friendSlow) { Thread.sleep(600); null }
            else result(s, hub("custom.${s.id}", "Row ${s.id}", "9", server = s.id), hub("home.continue", "Continue Watching", "7", server = s.id))
        }
        svc.load()
        friendSlow = true
        val p = svc.load(graceMs = 50)
        assertTrue(p.getBoolean("partial"))
        assertTrue("b:custom.b" in ids(p))
        assertFalse(ids(p).contains("b:home.continue"))
    }

    @Test fun serverWithoutPinsKeepsEarlierPinsAndIsPartial() {
        var empty = false
        val svc = service(listOf(a, b)) { s, _, _ ->
            if (s.id == "b" && empty) result(s, hub("home.continue", "Continue Watching", "7", server = "b"))
            else result(s, hub("custom.${s.id}", "Row ${s.id}", "9", server = s.id))
        }
        svc.load()
        empty = true
        val p = svc.load()
        assertTrue(p.getBoolean("partial"))
        assertTrue("b:custom.b" in ids(p))
    }

    @Test fun repeatTitleKeepsEarliestServersCopy() {
        val guid = { server: String -> JSONObject("""{"identifier":"custom.x","title":"Marvel","items":[{"ratingKey":"1","plexGuid":"g","serverId":"$server"}]}""") }
        val p = service(listOf(a, b)) { s, _, _ -> result(s, guid(s.id), hub("custom.y", "Other", "5", "6", server = s.id)) }.load()
        val marvel = p.getJSONArray("hubs").getJSONObject(0)
        assertEquals(1, marvel.getJSONArray("items").length())
        assertEquals("a", marvel.getJSONArray("items").getJSONObject(0).getString("serverId"))
    }

    private fun mixed(id: String, title: String): JSONObject {
        val items = org.json.JSONArray()
        for (lib in listOf("2", "7")) for (i in 0 until 8) items.put(JSONObject().put("ratingKey", "$lib$i").put("librarySectionID", lib))
        return JSONObject().put("identifier", id).put("title", title).put("items", items)
    }

    private val libs = listOf(JSONObject().put("key", "2").put("title", "Shows"), JSONObject().put("key", "7").put("title", "Shows B - Anime"))

    @Test fun recentlyAddedSplitsIntoOneRowPerLibrary() {
        val rows = service(listOf(a)) { _, _, _ -> null }.splitRecentByLibrary(mixed("home.television.recent", "Recently Added TV"), libs, false, true)
        assertEquals(listOf("Recently Added in Shows", "Recently Added in Shows B - Anime"), rows.map { it.getString("title") })
    }

    @Test fun recentlyReleasedEpisodesIsNotRenamedRecentlyAdded() {
        val hub = mixed("tv.recentlyreleased", "Recently Released Episodes")
        val rows = service(listOf(a)) { _, _, _ -> null }.splitRecentByLibrary(hub, libs, false, true)
        assertEquals(listOf("Recently Released Episodes"), rows.map { it.getString("title") })
    }
}
