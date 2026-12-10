package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexMappingTest {
    private fun j(s: String) = JSONObject(s)

    @Test fun jsNumberCoercion() {
        assertTrue(Js.number(null).isNaN())            // undefined
        assertEquals(0.0, Js.number(JSONObject.NULL), 0.0) // null
        assertEquals(0.0, Js.number(""), 0.0)
        assertEquals(7.5, Js.number(" 7.5 "), 0.0)
        assertTrue(Js.number("x").isNaN())
        assertEquals(3.0, Js.round(2.5), 0.0)
        assertEquals("", Js.str(0))
        assertEquals("12", Js.str(12.0))
    }

    @Test fun artPathStamping() {
        assertEquals("/library/metadata/5/art/99", PlexMapping.stampedArtPath("5", 99, ""))
        assertEquals("/library/metadata/5/art", PlexMapping.stampedArtPath("5", null, ""))
        assertEquals("/library/metadata/5/art/123", PlexMapping.stampedArtPath("5", 99, "http://x/library/metadata/5/art/123?a=1"))
        assertEquals("/library/metadata/9/art/1", PlexMapping.stampedArtPath("5", 99, "/library/metadata/9/art/1"))
        assertEquals("/library/metadata/5/thumb", PlexMapping.stampedThumbPath("5", "", null))
        assertEquals("/library/metadata/5/thumb/7", PlexMapping.stampedThumbPath("5", "/library/metadata/9/thumb/1", 7))
    }

    @Test fun heroBackdrop() {
        val ep = j("""{"ratingKey":"5","grandparentArt":"/library/metadata/2/art/3","art":"/library/metadata/5/art/1"}""")
        assertEquals("/library/metadata/2/art/3", PlexMapping.heroBackdropPath(ep, "episode"))
        val movie = j("""{"ratingKey":"5","updatedAt":42,"Image":[{"type":"background","url":"/library/metadata/5/art/8"}]}""")
        assertEquals("/library/metadata/5/art/8", PlexMapping.heroBackdropPath(movie, "movie"))
    }

    @Test fun logosAndCoverArt() {
        val m = j("""{"Image":[{"type":"clearLogo","url":"/l.png"},{"type":"coverArt","url":"//a/x.jpg","width":100},{"type":"coverArt","url":"https://b/y.jpg","width":900}]}""")
        assertEquals("/l.png", PlexMapping.clearLogo(m))
        assertEquals("https://b/y.jpg", PlexMapping.coverArtUrl(m))
        assertNull(PlexMapping.clearLogo(j("{}")))
        assertEquals("https://a/x.jpg", PlexMapping.coverArtUrl(j("""{"Image":[{"type":"coverArt","url":"//a/x.jpg"}]}""")))
    }

    @Test fun externalIds() {
        val m = j("""{"guid":"plex://movie/abc","Guid":[{"id":"imdb://tt0111161"},{"id":"tmdb://278"},{"id":"tmdb://999"},{"id":"tvdb://81189"}]}""")
        val ids = PlexMapping.pickExternalIds(m)
        assertEquals("tt0111161", ids.getString("imdb"))
        assertEquals(278L, ids.getLong("tmdb"))
        assertEquals("81189", ids.getString("tvdb"))
        assertEquals("abc", PlexMapping.plexMetadataGuidKey(m))
    }

    @Test fun ratingsFromRatingList() {
        val m = j("""{"type":"movie","Guid":[{"id":"imdb://tt1"},{"id":"tmdb://5"}],"Rating":[
            {"image":"imdb://image.rating","value":8.4},
            {"image":"rottentomatoes://image.rating.ripe","value":9.2},
            {"image":"rottentomatoes://image.rating.upright","value":8.7,"type":"audience"},
            {"image":"themoviedb://image.rating","value":7}]}""")
        val r = PlexMapping.mapRatings(m).getJSONObject("ratings")
        assertEquals(84L, r.getJSONObject("imdb").getLong("percent"))
        assertEquals("https://www.imdb.com/title/tt1/", r.getJSONObject("imdb").getString("url"))
        assertEquals(92L, r.getJSONObject("rottenTomatoes").getLong("percent"))
        assertTrue(r.getJSONObject("rottenTomatoes").getBoolean("fresh"))
        assertEquals(87L, r.getJSONObject("popcorn").getLong("percent"))
        assertEquals("https://www.themoviedb.org/movie/5", r.getJSONObject("tmdb").getString("url"))
        assertTrue(r.isNull("tvdb"))
    }

    @Test fun ratingsFallBackToMetaFields() {
        val m = j("""{"type":"show","ratingImage":"rottentomatoes://image.rating.rotten","rating":3.1,
            "audienceRatingImage":"rottentomatoes://image.rating.spilled","audienceRating":55}""")
        val r = PlexMapping.mapRatings(m).getJSONObject("ratings")
        assertEquals(31L, r.getJSONObject("rottenTomatoes").getLong("percent"))
        assertEquals(false, r.getJSONObject("rottenTomatoes").getBoolean("fresh"))
        assertEquals(55L, r.getJSONObject("popcorn").getLong("percent"))
        assertEquals(false, r.getJSONObject("popcorn").getBoolean("fresh"))
    }

    @Test fun commonSenseMedia() {
        val m = j("""{"CommonSenseMedia":{"oneLiner":" Fun ","AgeRating":[{"type":"official","age":"7.4","rating":4}]}}""")
        val c = PlexMapping.mapCommonSenseMedia(m)!!
        assertEquals("age 7+", c.getString("ageLabel"))
        assertEquals(4, c.getInt("stars"))
        assertEquals("Fun", c.getString("oneLiner"))
        assertTrue(c.isNull("ageGroup"))
        assertNull(PlexMapping.mapCommonSenseMedia(j("""{"CommonSenseMedia":{"AgeRating":[{"age":0}]}}""")))
    }
}
