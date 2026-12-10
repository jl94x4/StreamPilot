package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class LiveBackdropTest {
    @Before fun fresh() = LiveBackdrop.clearCaches()

    private fun query(route: String) = route.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }

    private fun replay(name: String) {
        val f = Fixture(name)
        val portal = PortalClient({ "" }, { "" }, f.transport)
        val actual = LiveBackdrop(f.transport, { "fixture" }, { "TOKEN" }, portal).backdrop(query(f.route))
        assertNull("$name differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun aShowFromPlexDiscover() = replay("bd_show")
    @Test fun aMovieWithAYear() = replay("bd_movie")
    @Test fun noExactMatchTakesTheFirstPictureOfTheRightType() = replay("bd_none")
    @Test fun noTitleIsNoPicture() = replay("bd_empty")

    private val noPlex = PlexTransport { _, _, _ -> throw PlexHttpException(404, "no") }

    @Test fun signedOutAndNoPortalMeansNotHandled() {
        assertNull(LiveBackdrop(noPlex, { "c" }, { "" }, PortalClient({ "" }, { "" }, noPlex)).backdrop(mapOf("title" to "X")))
    }

    @Test fun thePortalIsTriedWhenDiscoverHasNothing() {
        val transport = PlexTransport { url, _, _ ->
            if ("discover.provider" in url) """{"MediaContainer":{}}"""
            else if ("/api/discovery/proxy/search" in url) """{"results":[{"name":"Other","media_type":"tv","backdrop_path":"/o.jpg"},{"name":"Zed","media_type":"tv","backdrop_path":"/z.jpg"},{"title":"Zed","media_type":"movie","backdrop_path":"/m.jpg"}]}"""
            else throw PlexHttpException(404, "no")
        }
        val b = LiveBackdrop(transport, { "c" }, { "T" }, PortalClient({ "https://p" }, { "S" }, transport))
        assertEquals("https://image.tmdb.org/t/p/w1280/z.jpg", b.backdrop(mapOf("title" to "Zed", "show" to "1"))!!.getString("url"))
        assertEquals("https://image.tmdb.org/t/p/w1280/m.jpg", b.backdrop(mapOf("title" to "Zed"))!!.getString("url"))
    }

    @Test fun pickingPrefersNameAndTypeThenNameThenType() {
        val p = LiveBackdrop(noPlex, { "c" }, { "" }, PortalClient({ "" }, { "" }, noPlex))
        val rows = org.json.JSONArray("""[{"name":"A","media_type":"tv","backdrop_path":"/a"},{"name":"B","media_type":"movie","backdrop_path":"/bm"},{"name":"B","media_type":"tv","backdrop_path":"/bt"},{"name":"B","media_type":"tv"}]""")
        assertEquals("https://image.tmdb.org/t/p/w1280/bt", p.pickTmdbBackdrop(rows, "b", "tv"))
        assertEquals("https://image.tmdb.org/t/p/w1280/bm", p.pickTmdbBackdrop(rows, "B", "movie"))
        assertEquals("https://image.tmdb.org/t/p/w1280/a", p.pickTmdbBackdrop(rows, "Nope", "tv"))
        assertNull(p.pickTmdbBackdrop(org.json.JSONArray("[]"), "x", "tv"))
    }
}
