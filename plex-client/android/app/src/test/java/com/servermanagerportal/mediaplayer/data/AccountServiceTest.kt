package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountServiceTest {
    private fun same(name: String, actual: JSONObject, f: Fixture) = assertNull("$name: " + Fixture.same(actual, f.expected), Fixture.same(actual, f.expected))

    /** The id of the recorded Home profile whose name the JS answered with. */
    private fun homeIdOf(f: Fixture): String {
        val users = f.transport.get("https://plex.tv/api/v2/home/users", emptyMap(), 1000)!!.let { JSONObject(it).getJSONArray("users") }
        val title = f.expected.getString("username")
        return (0 until users.length()).map { users.getJSONObject(it) }.first { it.getString("title") == title }.get("id").toString()
    }

    @Test fun meIsTheSameAsTheJsWithAHomeProfile() {
        val f = Fixture("acct_me")
        same("me", AccountService(f.state, f.transport, { "S" }, { "O" }, { homeIdOf(f) }).me(), f)
    }

    @Test fun meFallsBackToTheAccountWhenNoProfileIsChosen() {
        val f = Fixture("acct_me")
        val me = AccountService(f.state, f.transport, { "S" }, { "O" }, { "" }).me()
        assertEquals(f.expected.getString("username"), me.getString("username"))
        assertTrue(me.getBoolean("isAdmin"))
    }

    @Test fun meWithNothingKnownIsPlex() {
        val f = Fixture("acct_servers")
        val empty = object : PlexState { override fun clientId() = "c"; override fun enabledServers() = emptyList<PlexServer>() }
        val me = AccountService(empty, { _, _, _ -> throw PlexHttpException(401, "no") }, { "" }, { "" }, { "" }).me()
        assertEquals("Plex", me.getString("username"))
        assertTrue(me.isNull("thumb"))
        assertTrue(me.getBoolean("isAdmin"))
        assertEquals(f.expected.getJSONArray("servers").length(), 2)
    }

    @Test fun savedServersAndTheirSwitches() {
        val f = Fixture("acct_servers")
        same("servers", AccountService(f.state, f.transport, { "S" }, { "O" }, { "" }).servers(), f)
    }

    @Test fun serverStatusProbesEveryEnabledServer() {
        val f = Fixture("acct_servers_status")
        same("status", AccountService(f.state, f.transport, { "S" }, { "O" }, { "" }).serversStatus(), f)
    }

    @Test fun anOfflineServerIsReportedOffline() {
        val f = Fixture("acct_servers_status")
        val down = AccountService(f.state, { _, _, _ -> throw PlexHttpException(0, "down") }, { "" }, { "" }, { "" }).serversStatus()
        val rows = down.getJSONArray("servers")
        assertTrue((0 until rows.length()).none { rows.getJSONObject(it).getBoolean("online") })
    }

    @Test fun profilesParseFromEveryShapePlexUses() {
        val one = JSONObject("""{"id":5,"uuid":"abc","title":"Kid","restricted":"1","admin":0,"protected":true}""")
        val u = AccountService.normalizeHomeUser(one)!!
        assertEquals("5", u.id); assertEquals("Kid", u.title); assertTrue(u.restricted); assertFalse(u.admin); assertTrue(u.protected)
        assertEquals("https://plex.tv/users/abc/avatar?s=150", u.thumb)
        // The Home container is not a profile, and `name` is never a title.
        assertNull(AccountService.normalizeHomeUser(JSONObject("""{"id":1,"name":"X's home","users":[]}""")))
        assertEquals("Plex User", AccountService.normalizeHomeUser(JSONObject("""{"id":9,"name":"X's home"}"""))!!.title)
        assertEquals(2, AccountService.parseHomeUsers(JSONArray("""[{"id":1},{"id":2},{"nothing":1}]""")).size)
        assertEquals(1, AccountService.parseHomeUsers(JSONObject("""{"MediaContainer":{"User":{"id":3,"title":"A"}}}""")).size)
        assertEquals(2, AccountService.parseHomeUsers(JSONObject("""{"users":[{"id":1},{"id":2}]}""")).size)
        assertEquals(0, AccountService.parseHomeUsers(JSONObject("""{"name":"home"}""")).size)
        val xml = AccountService.parseHomeUsersXml("""<home><User id="7" title="Dad" thumb="/users/zz/avatar" admin="1"/><user id="8" friendlyName="Mum" restricted="0"></user></home>""")
        assertEquals(listOf("7", "8"), xml.map { it.id })
        assertEquals("https://plex.tv/users/zz/avatar", xml[0].thumb)
        assertTrue(xml[0].admin)
        assertEquals("Mum", xml[1].title)
        assertEquals("%20%C3%A9!~*'()", AccountService.encodeComponent(" é!~*'()"))
    }

    @Test fun homeUsersFallBackFromV2JsonToXmlToV1() {
        val asked = ArrayList<String>()
        val svc = AccountService(object : PlexState { override fun clientId() = "c"; override fun enabledServers() = emptyList<PlexServer>() }, { url, headers, _ ->
            asked.add(url.substringBefore('?') + " " + headers["Accept"])
            if (url.contains("/api/home/users")) "<users><user id=\"4\" title=\"V1\"/></users>" else throw PlexHttpException(404, "nope")
        }, { "" }, { "" }, { "" })
        val users = svc.homeUsers("T")
        assertEquals("V1", users.single().title)
        assertEquals(listOf("https://plex.tv/api/v2/home/users application/json", "https://plex.tv/api/v2/home/users application/xml", "https://plex.tv/api/home/users application/json"), asked)
    }
}
