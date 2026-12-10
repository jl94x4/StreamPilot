package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MirroredPlexStateTest {
    private fun state(vararg pairs: Pair<String, String>) = MirroredPlexState(KeyValueStore { pairs.toMap()[it] })

    private val list = """{"servers":[
        {"id":"a","name":"Mine","uri":"http://a.test:32400","accessToken":"ta","local":true},
        {"id":"b","name":"Friend","uri":"http://b.test:32400","accessToken":"tb"},
        {"id":"","name":"No id","uri":"http://c.test","accessToken":"tc"},
        {"id":"d","name":"No token","uri":"http://d.test","accessToken":""}],"enabledIds":["b"]}"""

    @Test fun savedListKeepsOnlyCompleteEntriesAndHonoursEnabledIds() {
        val s = state(MirroredPlexState.KEY_SERVERS to list)
        assertEquals(listOf("a", "b"), s.allServers().map { it.id })
        assertEquals(listOf("b"), s.enabledServers().map { it.id })
        assertEquals(true, s.allServers()[0].local)
        assertNull(s.allServers()[1].local)
        assertEquals("b", s.primaryServer()!!.id)
    }

    @Test fun enabledIdsThatMatchNothingFallBackToAll() {
        val s = state(MirroredPlexState.KEY_SERVERS to """{"servers":[{"id":"a","uri":"u","accessToken":"t","name":"A"}],"enabledIds":["zzz"]}""")
        assertEquals(listOf("a"), s.enabledServers().map { it.id })
    }

    @Test fun legacySingleServerIsUsedWhenNoListExists() {
        val s = state(MirroredPlexState.KEY_SERVER to """{"uri":"http://x.test","accessToken":"tx"}""")
        val only = s.enabledServers().single()
        assertEquals("default", only.id)
        assertEquals("Plex", only.name)
    }

    @Test fun brokenOrEmptyStorageGivesNoServersAndTheFallbackClientId() {
        assertTrue(state(MirroredPlexState.KEY_SERVERS to "{not json").enabledServers().isEmpty())
        val none = state()
        assertTrue(none.enabledServers().isEmpty())
        assertNull(none.primaryServer())
        assertEquals(MirroredPlexState.FALLBACK_CLIENT_ID, none.clientId())
        assertFalse(none.signedIn())
    }

    @Test fun clientIdAndTokensAreTrimmedAndSignedInFollowsThem() {
        val s = state(MirroredPlexState.KEY_CLIENT_ID to " abc ", MirroredPlexState.KEY_SESSION_TOKEN to " tok ", MirroredPlexState.KEY_AUTH_MODE to "plex")
        assertEquals("abc", s.clientId())
        assertEquals("tok", s.sessionToken())
        assertEquals("plex", s.authMode())
        assertTrue(s.signedIn())
    }

    @Test fun clientWorksOnTopOfTheMirror() {
        val s = state(MirroredPlexState.KEY_SERVERS to list, MirroredPlexState.KEY_CLIENT_ID to "cid")
        val seen = mutableListOf<String>()
        val client = PlexClient(s) { url, headers, _ -> seen.add(url + " " + headers["X-Plex-Client-Identifier"]); """{"MediaContainer":{}}""" }
        client.pms("/library/sections", s.primaryServer()!!)
        assertTrue(seen.single().startsWith("http://b.test:32400/library/sections?X-Plex-Token=tb"))
        assertTrue(seen.single().endsWith("cid"))
    }
}
