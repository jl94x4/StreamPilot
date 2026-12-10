package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Portal calls against a scripted Portal: addresses, headers and fall-through rules as plexDirect.ts has them. */
class PortalClientTest {
    private class Seen(val url: String, val headers: Map<String, String>)

    private fun client(portal: String = "https://portal.example/", token: String = "SESS", seen: MutableList<Seen> = mutableListOf(), answer: (String) -> String?) =
        PortalClient({ portal }, { token }, { url, headers, _ -> seen.add(Seen(url, headers)); answer(url) })

    @Test fun noPortalAddressMeansNoCalls() {
        val seen = mutableListOf<Seen>()
        val c = client(portal = "", seen = seen) { "{}" }
        assertNull(c.proxy("search/movie", mapOf("query" to "x"))); assertNull(c.find("tt1", "imdb_id")); assertNull(c.serviceLogos("movie", "1"))
        assertTrue(c.trendingWeek().isEmpty()); assertTrue(seen.isEmpty())
    }

    @Test fun proxyNeedsASessionAndSendsItAsBearer() {
        val seen = mutableListOf<Seen>()
        val r = client(seen = seen) { """{"results":[1]}""" }.proxy("search/tv", mapOf("query" to "a b&c"))
        assertEquals(1, r!!.getJSONArray("results").length())
        assertEquals("https://portal.example/api/discovery/proxy/search/tv?query=a%20b%26c", seen[0].url)
        assertEquals("Bearer SESS", seen[0].headers["Authorization"]); assertEquals("ServerManagerPortal", seen[0].headers["X-Requested-With"])
        assertNull(client(token = " ") { "{}" }.proxy("search/tv"))
    }

    @Test fun findWorksWithoutASessionAndDefaultsTheSource() {
        val seen = mutableListOf<Seen>()
        assertNotNull(client(token = "", seen = seen) { """{"movie_results":[]}""" }.find("tt0133093", " "))
        assertEquals("https://portal.example/api/discovery/proxy/find/tt0133093?external_source=imdb_id", seen[0].url)
        assertNull(seen[0].headers["Authorization"])
    }

    @Test fun trendingReadsTheItemsAndSkipsBadAnswers() {
        assertEquals(2, client { """{"items":[{"id":1},{"id":2}]}""" }.trendingWeek().size)
        assertTrue(client { "not json" }.trendingWeek().isEmpty())
        assertTrue(client { throw PlexHttpException(500, "x") }.trendingWeek().isEmpty())
    }

    @Test fun serviceLogosTryThePublicEndpointThenTheProxy() {
        val seen = mutableListOf<Seen>()
        val r = client(seen = seen) { if ("/public/" in it) """{"reason":"missing-tmdb-key"}""" else """{"networks":[1]}""" }.serviceLogos("tv", "42")
        assertEquals(1, r!!.getJSONArray("networks").length())
        assertEquals(listOf("https://portal.example/api/public/media-player/service-logos?mediaType=tv&tmdbId=42", "https://portal.example/api/discovery/proxy/tv/42"), seen.map { it.url })
        val pub = client { if ("/public/" in it) """{"watchProviders":[]}""" else error("no") }.serviceLogos("movie", "7")
        assertTrue(pub!!.has("watchProviders"))
        assertNull(client { null }.serviceLogos("movie", "7"))
    }

    @Test fun theRouterAnswersFromThePortalAndFallsBackWhenItHasNothing() {
        val answers = mapOf("find/tt1" to """{"movie_results":[{"id":9}]}""")
        val transport = PlexTransport { url, _, _ -> answers.entries.firstOrNull { url.contains(it.key) }?.value ?: throw PlexHttpException(404, "no") }
        val state = object : PlexState { override fun clientId() = "c"; override fun enabledServers() = emptyList<PlexServer>() }
        val routes = PlexRoutes(PlexClient(state, transport), state, transport, { _, _, _, _ -> }, { _, _, _, _, _ -> }, { _, _, _ -> null },
            PlexRoutes.PlexTokens({ "S" }, { "S" }, { "" }, { "https://p" }))
        val g = setOf("discovery")
        assertEquals(9, routes.handle("/api/discovery/proxy/find/tt1", "GET", "external_source=imdb_id", JSONObject(), g)!!.getJSONArray("movie_results").getJSONObject(0).getInt("id"))
        assertNull(routes.handle("/api/discovery/proxy/find/tt2", "GET", "", JSONObject(), g))
        assertEquals(0, routes.handle("/api/discovery/proxy/movie/5", "GET", "", JSONObject(), g)!!.getJSONArray("watchProviders").length()) // no Portal answer and no TMDB key: the page's empty shape
        assertNull(routes.handle("/api/discovery/proxy/find/tt1", "GET", "", JSONObject(), setOf("browse")))
        assertTrue(routes.handle("/api/discovery/proxy/find/%20", "GET", "", JSONObject(), g)!!.has("person_results"))
    }

    @Test fun tmdbKeyLegShapesNetworksCompaniesAndProviders() {
        val seen = mutableListOf<Seen>()
        val reply = """{"networks":[{"id":1,"name":"BBC","logo_path":"/b.png"},{"id":2,"name":""}],"production_companies":[{"id":3,"name":"Studio"}],
            "watch/providers":{"results":{"GB":{"link":"L","flatrate":[{"provider_id":8,"provider_name":"Netflix","logo_path":"/n.png"}]}}}}"""
        val r = client(portal = "", seen = seen) { reply }.tmdbServiceLogos("tv", "99", "K 1")
        assertEquals("https://api.themoviedb.org/3/tv/99?api_key=K%201&append_to_response=watch%2Fproviders", seen[0].url)
        assertEquals(1, r.getJSONArray("networks").length()); assertEquals("/b.png", r.getJSONArray("networks").getJSONObject(0).getString("logoPath"))
        assertEquals("", r.getJSONArray("productionCompanies").getJSONObject(0).getString("logoPath"))
        val gb = r.getJSONArray("watchProviders").getJSONObject(0)
        assertEquals("GB", gb.getString("iso_3166_1")); assertEquals("Netflix", gb.getJSONArray("flatrate").getJSONObject(0).getString("name")); assertEquals(0, gb.getJSONArray("buy").length())
        assertEquals(0, client(portal = "") { reply }.tmdbServiceLogos("movie", "1", "").getJSONArray("watchProviders").length())
        assertEquals(0, client(portal = "", seen = mutableListOf()) { reply }.tmdbServiceLogos("movie", "1", "K").getJSONArray("networks").length())
    }
}
