package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveryFactsTest {
    private fun facts(transport: PlexTransport, key: String = "k") =
        DiscoveryFacts(transport, PortalClient({ "" }, { "" }, transport), { key }, { it })

    @Test fun tvShowFactsComeFromTvmazeAndTmdbInOrder() {
        val t = PlexTransport { url, _, _ ->
            when {
                url.contains("tvmaze.com/singlesearch") -> """{"id":7,"name":"Severance","premiered":"2022-02-18","status":"Running","network":{"name":"Apple TV+"},"averageRuntime":50,"genres":["Drama","Thriller","Sci-Fi"],"rating":{"average":8.25}}"""
                url.contains("/shows/7/cast") -> """[{"person":{"name":"Adam Scott"},"character":{"name":"Mark Scout"}}]"""
                url.contains("/shows/7/akas") -> "[]"
                url.contains("search/tv") -> """{"results":[{"id":5,"name":"Severance","first_air_date":"2022-02-18","vote_count":900}]}"""
                url.contains("api.themoviedb.org/3/tv/5") -> """{"name":"Severance","number_of_seasons":2,"number_of_episodes":19,"created_by":[{"name":"Dan Erickson"}],"networks":[{"name":"Apple TV+"}],"original_language":"en"}"""
                else -> null
            }
        }
        val out = facts(t).load(mapOf("mediaType" to "tv", "title" to "Severance", "year" to "2022"))
        val list = (0 until out.getJSONArray("facts").length()).map { out.getJSONArray("facts").getString(it) }
        assertEquals("Severance first aired on Apple TV+ on 18 February 2022.", list[0])
        assertTrue("Severance is filed under Drama, Thriller and Sci-Fi." in list)
        assertTrue("Severance has a 8.3 out of 10 rating on TVmaze." in list)
        assertTrue("Adam Scott plays Mark Scout in Severance." in list)
        assertTrue("Severance ran for 2 seasons and 19 episodes." in list)
        assertEquals(list[0], out.getString("fact"))
        assertEquals(1, out.getJSONObject("sources").getInt("tmdb") - 2)
    }

    @Test fun aTitleWithNothingFoundIsEmpty() {
        val out = facts({ _, _, _ -> null }, "").load(mapOf("mediaType" to "movie", "title" to "Nope"))
        assertEquals(0, out.getJSONArray("facts").length())
        assertTrue(out.isNull("fact"))
    }
}
