package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PlexAuthServiceTest {
    private class Mem(vararg pairs: Pair<String, String>) : KeyValueWriter {
        val map = linkedMapOf(*pairs)
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val users = """{"users":[
        {"id":1,"uuid":"u1","title":"Owner","admin":true,"protected":false},
        {"id":2,"uuid":"u2","title":"Kid","admin":false,"protected":true},
        {"id":3,"uuid":"u3","title":"Open","admin":false,"protected":false}]}"""

    private class Net(val get: (String) -> String? = { throw PlexHttpException(404, "nope") }, val post: (String) -> String? = { null }) {
        val gets = ArrayList<String>()
        val posts = ArrayList<String>()
        val transport = PlexTransport { url, _, _ -> gets.add(url); get(url) }
        val poster = PlexPoster { url, _, _ -> posts.add(url); post(url) }
    }

    private fun svc(store: KeyValueWriter, net: Net, selected: MutableList<String> = ArrayList(), select: (String) -> Unit = { selected.add(it) }) =
        PlexAuthService(store, net.transport, net.poster, select)

    private fun homeUsers(url: String) = if (url.contains("/home/users")) users else throw PlexHttpException(404, "nope")

    @Test fun loginAsksForALongCodeUnlessALinkCodeIsWanted() {
        val net = Net(post = { """{"id":77,"code":"abcd1234xyz"}""" })
        val r = svc(Mem("plexClient.plexClientId" to "cid"), net).login(JSONObject())
        assertEquals(77, r.getInt("id")); assertEquals("ABCD1234XYZ", r.getString("code")); assertEquals("direct", r.getString("oauthState"))
        assertEquals("cid", r.getString("clientIdentifier")); assertFalse(r.getBoolean("linkCode"))
        assertTrue(net.posts.single().startsWith("https://plex.tv/api/v2/pins?strong=true"))
        try { svc(Mem(), net).login(JSONObject().put("linkCode", true)); fail() } catch (e: PlexHttpException) { assertTrue(e.message!!.contains("plex.tv/link")) }
        val short = Net(post = { """{"id":5,"code":"wxyz"}""" })
        assertEquals("WXYZ", svc(Mem(), short).login(JSONObject().put("strong", false)).getString("code"))
        assertTrue(short.posts.single().startsWith("https://plex.tv/api/v2/pins?"))
        assertFalse(short.posts.single().contains("strong=true"))
    }

    @Test fun callbackIsPendingUntilTheCodeIsEntered() {
        assertTrue(svc(Mem(), Net()).callback(JSONObject().put("pinId", "9")).getBoolean("pending"))
        assertTrue(svc(Mem(), Net(get = { """{"id":9,"authToken":null}""" })).callback(JSONObject().put("pinId", "9")).getBoolean("pending"))
        try { svc(Mem(), Net(get = { throw PlexHttpException(500, "boom") })).callback(JSONObject().put("pinId", "9")); fail() } catch (e: PlexHttpException) { assertEquals(500, e.status) }
    }

    @Test fun callbackSavesTheTokenAndFindsServersForASingleUser() {
        val store = Mem()
        val selected = ArrayList<String>()
        val net = Net(get = { url -> if (url.contains("/pins/")) """{"authToken":"AUTH"}""" else if (url.contains("/home/users")) """{"users":[{"id":1,"title":"Me","admin":true}]}""" else throw PlexHttpException(404, "") })
        val r = svc(store, net, selected).callback(JSONObject().put("pinId", "9"))
        assertEquals("AUTH", r.getString("sessionToken"))
        assertEquals("AUTH", store.get("plexClient.sessionToken")); assertEquals("AUTH", store.get("plexClient.plexOwnerToken"))
        assertEquals("1", store.get("plexClient.plexHomeUserId"))
        assertEquals(listOf("AUTH"), selected)
    }

    @Test fun callbackOffersAProfilePickerForSeveralUsers() {
        val store = Mem()
        val net = Net(get = { url -> if (url.contains("/pins/")) """{"authToken":"AUTH"}""" else homeUsers(url) })
        val r = svc(store, net).callback(JSONObject().put("pinId", "9"))
        assertTrue(r.getBoolean("needsHomeSelect")); assertEquals(3, r.getJSONArray("users").length())
        assertEquals("direct", r.getString("homeSelectToken")); assertTrue(r.isNull("rememberUserId"))
        assertEquals("AUTH", store.get("plexClient.sessionToken"))
    }

    @Test fun callbackForgetsTheTokenWhenNoServerAnswers() {
        val store = Mem()
        val net = Net(get = { url -> if (url.contains("/pins/")) """{"authToken":"AUTH"}""" else throw PlexHttpException(404, "") })
        try { svc(store, net) { throw PlexHttpException(0, "no server") }.callback(JSONObject().put("pinId", "9")); fail() } catch (e: PlexHttpException) { assertEquals("no server", e.message) }
        assertNull(store.get("plexClient.sessionToken")); assertNull(store.get("plexClient.plexOwnerToken"))
    }

    @Test fun sessionStatus() {
        assertFalse(svc(Mem(), Net()).sessionStatus().getBoolean("authenticated"))
        val saved = ServerStore(Mem()).let { Mem().also { m -> ServerStore(m).write(listOf(PlexServer("s", "S", "https://s", "t", true)), emptyList()); m.put("plexClient.sessionToken", "T") } }
        val ok = svc(saved, Net(get = { """{"username":"me","title":"Me"}""" })).sessionStatus()
        assertTrue(ok.getBoolean("authenticated")); assertEquals("me", ok.getString("username"))
        val offline = svc(saved, Net(get = { throw PlexHttpException(0, "offline") })).sessionStatus()
        assertTrue(offline.getBoolean("authenticated")); assertEquals("", offline.getString("username"))
        val noServer = svc(Mem("plexClient.sessionToken" to "T"), Net(get = { throw PlexHttpException(0, "offline") })).sessionStatus()
        assertFalse(noServer.getBoolean("authenticated"))
    }

    @Test fun sessionFindsServersWhenThereAreNone() {
        val selected = ArrayList<String>()
        svc(Mem("plexClient.sessionToken" to "T"), Net(get = { """{"username":"me"}""" }), selected).sessionStatus()
        assertEquals(listOf("T"), selected)
    }

    @Test fun logoutClearsServersAndTokens() {
        val store = Mem("plexClient.sessionToken" to "T", "plexClient.plexOwnerToken" to "O", "plexClient.plexHomeUserId" to "1")
        ServerStore(store).write(listOf(PlexServer("s", "S", "https://s", "t", null)), listOf("s"))
        assertTrue(svc(store, Net()).logout().getBoolean("ok"))
        assertNull(store.get("plexClient.sessionToken")); assertNull(store.get("plexClient.plexOwnerToken")); assertNull(store.get("plexClient.plexHomeUserId")); assertNull(store.get("plexClient.plexServer"))
        assertEquals("""{"servers":[],"enabledIds":[]}""", store.get("plexClient.plexServers"))
        assertFalse(MirroredPlexState(store).signedIn())
    }

    @Test fun serverStoreRoundTripsThroughTheStateReader() {
        val store = Mem()
        val list = listOf(PlexServer("a", "A", "https://a:1", "ta", true), PlexServer("b", "B", "https://b:1", "tb", null))
        ServerStore(store).write(list, listOf("b"))
        val state = MirroredPlexState(store)
        assertEquals(list, state.allServers()); assertEquals(listOf("b"), state.enabledIds()); assertEquals("b", state.primaryServer()!!.id)
        assertEquals("b", JSONObject(store.get("plexClient.plexServer")!!).getString("id"))
    }

    @Test fun homeProfilesListsThePickerAndRemembersWhenAutoSignInIsOn() {
        val net = Net(get = { homeUsers(it) })
        val none = svc(Mem(), net).homeProfiles()
        assertFalse(none.getBoolean("available")); assertTrue(none.isNull("currentUserId"))
        val store = Mem("plexClient.plexOwnerToken" to "O", "plexClient.plexHomeAutoSignIn" to "1")
        val r = svc(store, net).homeProfiles()
        assertTrue(r.getBoolean("available")); assertEquals("1", r.getString("currentUserId")); assertEquals("1", r.getString("rememberUserId"))
        store.put("plexClient.plexHomeUserId", "3")
        assertEquals("3", svc(store, net).homeProfiles().getString("currentUserId"))
        store.remove("plexClient.plexHomeAutoSignIn")
        assertTrue(svc(store, net).homeProfiles().isNull("rememberUserId"))
    }

    @Test fun anAdminWithoutAPinSwitchesWithTheOwnerToken() {
        val store = Mem("plexClient.plexOwnerToken" to "O", "plexClient.plexHomeUserId" to "3")
        val selected = ArrayList<String>()
        val r = svc(store, Net(get = { homeUsers(it) }), selected).switchProfile(JSONObject().put("userId", "u1"))
        assertEquals("O", r.getString("sessionToken")); assertEquals("1", store.get("plexClient.plexHomeUserId")); assertEquals("O", store.get("plexClient.sessionToken"))
        assertEquals(listOf("O"), selected)
    }

    @Test fun aProtectedProfileNeedsItsPinAndTriesEachAddress() {
        val store = Mem("plexClient.plexOwnerToken" to "O")
        val net = Net(get = { homeUsers(it) }, post = { url -> if (url.contains("/api/home/users/2/switch")) """{"user":{"authToken":"KID"}}""" else throw PlexHttpException(401, "bad pin") })
        val r = svc(store, net).switchProfile(JSONObject().put("userId", "2").put("pin", " 12 34 "))
        assertEquals("KID", r.getString("sessionToken")); assertEquals("2", store.get("plexClient.plexHomeUserId"))
        assertEquals("https://plex.tv/api/v2/home/users/u2/switch?pin=12%2034", net.posts[0])
        assertEquals("https://plex.tv/api/home/users/2/switch?pin=12%2034", net.posts[1])
    }

    @Test fun wrongOrMissingPinsGiveTheJsMessages() {
        val store = Mem("plexClient.plexOwnerToken" to "O")
        val rejected = Net(get = { homeUsers(it) }, post = { throw PlexHttpException(403, "no") })
        try { svc(store, rejected).switchProfile(JSONObject().put("userId", "2").put("pin", "0000")); fail() } catch (e: PlexHttpException) { assertEquals("Incorrect PIN. Try again.", e.message) }
        try { svc(store, rejected).switchProfile(JSONObject().put("userId", "2")); fail() } catch (e: PlexHttpException) { assertEquals("Enter the PIN for this profile.", e.message) }
        val broken = Net(get = { homeUsers(it) }, post = { throw PlexHttpException(500, "x") })
        try { svc(store, broken).switchProfile(JSONObject().put("userId", "3")); fail() } catch (e: PlexHttpException) { assertEquals("Could not switch to that Plex Home profile.", e.message) }
        try { svc(store, rejected).switchProfile(JSONObject().put("userId", "")); fail() } catch (e: PlexHttpException) { assertEquals("Select a Plex Home profile.", e.message) }
        try { svc(store, rejected).switchProfile(JSONObject().put("userId", "zzz")); fail() } catch (e: PlexHttpException) { assertEquals("That Plex Home profile is no longer available.", e.message) }
        try { svc(Mem(), rejected).switchProfile(JSONObject().put("userId", "1")); fail() } catch (e: PlexHttpException) { assertEquals("Sign in with Plex again to switch profiles.", e.message) }
    }

    @Test fun serverDiscoveryIsRetriedOnceAfterACorrectPin() {
        val store = Mem("plexClient.plexOwnerToken" to "O")
        var tries = 0
        val net = Net(get = { homeUsers(it) }, post = { """<user authenticationToken="XML"/>""" })
        val r = svc(store, net) { if (++tries == 1) throw PlexHttpException(0, "cold") }.switchProfile(JSONObject().put("userId", "2").put("pin", "1"))
        assertEquals("XML", r.getString("sessionToken")); assertEquals(2, tries)
    }

    @Test fun switchTokenIsReadFromJsonOrXml() {
        assertEquals("a", PlexAuthService.extractSwitchToken("""{"authToken":"a"}"""))
        assertEquals("b", PlexAuthService.extractSwitchToken("""{"user":{"authenticationToken":" b "}}"""))
        assertEquals("c", PlexAuthService.extractSwitchToken("""{"User":{"authToken":"c"}}"""))
        assertEquals("", PlexAuthService.extractSwitchToken("""{"x":1}"""))
        assertEquals("d", PlexAuthService.extractSwitchToken("""<user authToken="d" />"""))
    }
}
