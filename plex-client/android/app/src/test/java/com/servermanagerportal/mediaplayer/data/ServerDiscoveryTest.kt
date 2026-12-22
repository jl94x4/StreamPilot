package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ServerDiscoveryTest {
    private fun conn(uri: String, local: Boolean = false, relay: Boolean = false, https: Boolean = true) =
        JSONObject().put("uri", uri).put("local", local).put("relay", relay).put("protocol", if (https) "https" else "http")

    private fun server(id: String, name: String, owned: Boolean, vararg c: JSONObject, product: String = "Plex Media Server", provides: String = "server") =
        JSONObject().put("clientIdentifier", id).put("name", name).put("owned", owned).put("product", product).put("provides", provides)
            .put("accessToken", "tok-$id").put("connections", JSONArray(c.toList()))

    private val state = object : PlexState {
        override fun clientId() = "c"
        override fun enabledServers() = emptyList<PlexServer>()
    }

    private fun discovery(resources: List<JSONObject>, answers: (String) -> Boolean, before: Discovery = Discovery(emptyList(), emptyList()),
                          save: (Discovery) -> Unit = {}, late: (Discovery) -> Unit = {}, calls: MutableList<String> = CopyOnWriteArrayList()) =
        ServerDiscovery(state, { _, _, _ -> JSONArray(resources).toString() }, { uri, _, _ -> calls.add(uri); answers(uri) }, { before }, save, late, graceMs = 3000)

    @Test fun picksTheSecureLocalAddressAndListsYourServersFirst() {
        val friend = server("f", "Friend", false, conn("https://f.remote:1"))
        val mine = server("m", "Mine", true, conn("http://192.168.1.5:32400", local = true, https = false), conn("https://192-168-1-5.m.plex.direct:32400", local = true), conn("https://m.remote:32400"))
        // Both secure addresses answer; the first answer wins (as in the JS), so the remote one answers late to make the local win every time.
        val d = discovery(listOf(friend, mine), { uri -> if (uri.contains("m.remote")) Thread.sleep(300); true }).discover("T")
        assertEquals(listOf("m", "f"), d.servers.map { it.id })
        assertEquals("https://192-168-1-5.m.plex.direct:32400", d.servers[0].uri)
        assertTrue(d.servers[0].local == true)
        assertEquals("tok-m", d.servers[0].accessToken)
        assertEquals("https://f.remote:1", d.servers[1].uri)
        assertFalse(d.servers[1].local == true)
    }

    @Test fun skipsWhatIsNotAPlexMediaServer() {
        val player = server("p", "TV", true, conn("https://tv:1"), product = "Plex for Android", provides = "player")
        val real = server("m", "Mine", true, conn("https://m:1"))
        assertEquals(listOf("m"), discovery(listOf(player, real), { true }).discover("T").servers.map { it.id })
    }

    @Test fun theAddressThatWorkedLastTimeIsTriedAloneFirst() {
        val mine = server("m", "Mine", true, conn("https://local.m:1", local = true), conn("https://old.m:1"))
        val calls = CopyOnWriteArrayList<String>()
        val d = discovery(listOf(mine), { true }, Discovery(listOf(PlexServer("m", "Mine", "https://old.m:1", "x", false)), emptyList()), calls = calls).discover("T")
        assertEquals("https://old.m:1", d.servers.single().uri)
        assertEquals(listOf("https://old.m:1"), calls.toList())
    }

    @Test fun fallsBackToOtherDirectAddressesThenTheRelay() {
        val plain = server("m", "Mine", true, conn("https://secure.m:1"), conn("http://lan.m:2", local = true, https = false), conn("https://relay.m:3", relay = true))
        assertEquals("http://lan.m:2", discovery(listOf(plain), { it == "http://lan.m:2" }).discover("T").servers.single().uri)
        val onlyRelay = discovery(listOf(plain), { it == "https://relay.m:3" }).discover("T").servers.single()
        assertEquals("https://relay.m:3", onlyRelay.uri)
        assertFalse(onlyRelay.local == true)
    }

    @Test fun aSavedPublicAddressMovesToTheHomeNetworkOneThatAnswers() {
        val mine = server("m", "Mine", true, conn("https://docker.m:1", local = true), conn("https://lan.m:1", local = true), conn("https://old.m:1"))
        val saved = ArrayList<Discovery>()
        val sut = discovery(listOf(mine), { it == "https://lan.m:1" }, Discovery(listOf(PlexServer("m", "Mine", "https://old.m:1", "profile", false)), listOf("m")), save = { saved.add(it) })
        assertTrue(sut.preferLocal("T"))
        assertEquals(PlexServer("m", "Mine", "https://lan.m:1", "profile", true), saved.single().servers.single())
    }

    @Test fun awayFromHomeTheSavedPublicAddressStays() {
        val mine = server("m", "Mine", true, conn("https://lan.m:1", local = true), conn("https://old.m:1"))
        val sut = discovery(listOf(mine), { !it.contains("lan") }, Discovery(listOf(PlexServer("m", "Mine", "https://old.m:1", "x", false)), emptyList()))
        assertFalse(sut.preferLocal("T"))
    }

    @Test fun aHomeNetworkAddressThatStoppedAnsweringIsLeft() {
        val mine = server("m", "Mine", true, conn("https://lan.m:1", local = true), conn("https://old.m:1"))
        val saved = ArrayList<Discovery>()
        val sut = discovery(listOf(mine), { !it.contains("lan") }, Discovery(listOf(PlexServer("m", "Mine", "https://lan.m:1", "x", true)), emptyList()), save = { saved.add(it) })
        assertTrue(sut.preferLocal("T"))
        assertEquals("https://old.m:1", saved.single().servers.single().uri)
    }

    @Test fun noServerAnsweringIsAnError() {
        try { discovery(listOf(server("m", "Mine", true, conn("https://a:1"))), { false }).discover("T"); fail() } catch (e: PlexHttpException) {
            assertEquals("Signed in, but no Plex server was reachable from this device.", e.message)
        }
    }

    @Test fun theSavedSwitchesKeepOnlyServersThatAreStillThere() {
        val mine = server("m", "Mine", true, conn("https://m:1"))
        val saved = ArrayList<Discovery>()
        val d = discovery(listOf(mine), { true }, Discovery(listOf(PlexServer("gone", "Gone", "https://g:1", "x", null)), listOf("m", "gone")), save = { saved.add(it) }).discover("T")
        assertEquals(listOf("m"), d.enabledIds)
        assertEquals(1, saved.size)
    }

    @Test fun aSlowServerJoinsLaterWithoutHoldingUpTheFirst() {
        val a = server("a", "Fast", true, conn("https://a:1"))
        val b = server("b", "Slow", true, conn("https://b:1"))
        val release = CountDownLatch(1)
        val lateSeen = CountDownLatch(1)
        val saved = CopyOnWriteArrayList<Discovery>()
        val sut = ServerDiscovery(state, { _, _, _ -> JSONArray(listOf(a, b)).toString() },
            { uri, _, _ -> if (uri == "https://b:1") { release.await(5, TimeUnit.SECONDS) }; true },
            { Discovery(emptyList(), emptyList()) }, { saved.add(it) }, { lateSeen.countDown() }, graceMs = 60)
        val first = sut.discover("T")
        assertEquals(listOf("a"), first.servers.map { it.id })
        release.countDown()
        assertTrue(lateSeen.await(5, TimeUnit.SECONDS))
        assertEquals(listOf("a", "b"), saved.last().servers.map { it.id })
    }
}
