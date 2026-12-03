package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryNavOrderTest {
    private fun j(s: String) = JSONObject(s)
    private fun hub(id: String, title: String = id, extra: String = "") = j("""{"identifier":"$id","title":"$title"$extra}""")
    private fun lib(key: String, type: String) = j("""{"key":"$key","type":"$type"}""")
    private fun ids(rows: List<JSONObject>) = rows.map { it.getString("identifier") }

    @Test fun orderIsNormalisedAndCapped() {
        assertEquals(listOf("a", "b::3"), LibraryNavOrder.normalize(listOf("a", "a", "bad key", "b::3", "c::x", "")))
        assertEquals(40, LibraryNavOrder.normalize((1..60).map { "k$it" }).size)
        assertTrue(LibraryNavOrder.normalize(null).isEmpty())
    }

    @Test fun librariesFollowTheSavedOrderThenTheRest() {
        val libs = listOf(lib("s1::1", "movie"), lib("s1::2", "show"), lib("s1::3", "artist"))
        val out = LibraryNavOrder.applyToLibraries(libs, listOf("3", "s1::2", "zzz"))
        assertEquals(listOf("s1::3", "s1::2", "s1::1"), out.map { it.getString("key") })
    }

    @Test fun hubKindsFromIdentifiersTitlesAndItems() {
        assertEquals("continueWatching", LibraryNavOrder.classify(hub("home.continue", "Continue Watching")))
        assertEquals("becauseYouWatched", LibraryNavOrder.classify(hub("s1:because:12", "x")))
        assertEquals("playlist", LibraryNavOrder.classify(hub("x", "My Playlist")))
        assertEquals("movie", LibraryNavOrder.classify(hub("s1:movie.recentlyadded.2", "Recently Added")))
        assertEquals("show", LibraryNavOrder.classify(hub("tv.recentlyadded.3", "Recently Added")))
        assertEquals("artist", LibraryNavOrder.classify(hub("music.recent", "Recent")))
        assertEquals("show", LibraryNavOrder.classify(hub("custom.x", "Marvel", ""","items":[{"type":"episode"},{"type":"episode"},{"type":"movie"}]""")))
        assertEquals("other", LibraryNavOrder.classify(hub("custom.x", "Marvel")))
        // a "Music Movies" collection is a movie row, not an album row
        assertEquals("movie", LibraryNavOrder.classify(hub("movie.collection.2.5", "Music Movies")))
    }

    @Test fun hubsRegroupByLibraryOrderWithContinueFirstAndExtrasLast() {
        val libs = listOf(lib("s1::1", "movie"), lib("s1::2", "show"))
        val hubs = listOf(
            hub("s1:because:9", "Because You Watched X"),
            hub("s1:custom.tv", "TV pick", ""","librarySectionID":"2""""),
            hub("s1:playlist", "Playlists"),
            hub("s1:custom.film", "Film pick", ""","librarySectionID":"1""""),
            hub("s1:home.continue", "Continue Watching"),
            hub("s1:mystery", "Mystery"),
        )
        val out = LibraryNavOrder.applyToHubs(hubs, libs, listOf("s1::2", "s1::1"))
        assertEquals(listOf("s1:home.continue", "s1:custom.tv", "s1:custom.film", "s1:playlist", "s1:mystery", "s1:because:9"), ids(out))
    }

    @Test fun noLibrariesOrOneHubKeepsOrder() {
        val hubs = listOf(hub("a"), hub("b"))
        assertEquals(ids(hubs), ids(LibraryNavOrder.applyToHubs(hubs, emptyList(), emptyList())))
        assertEquals(1, LibraryNavOrder.applyToHubs(listOf(hub("a")), listOf(lib("1", "movie")), emptyList()).size)
        assertFalse(ids(LibraryNavOrder.applyToHubs(hubs, listOf(lib("1", "movie")), emptyList())).isEmpty())
    }
}
