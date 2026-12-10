package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHubBuilderTest {
    private val server = PlexServer("s1", "Home", "http://10.0.0.2:32400", "tok")
    private fun builder(many: Boolean = false, shuffler: (List<JSONObject>) -> List<JSONObject> = { it }) = HomeHubBuilder(server, many, false, shuffler)
    private fun j(s: String) = JSONObject(s)

    @Test fun listPathsFromPlexKeys() {
        val b = builder()
        assertEquals("/library/collections/5/children", b.plexListPath("server://abc/com.plexapp.plugins.library/library/collections/5/children"))
        assertEquals("/hubs/home/onDeck?x=1", b.plexListPath("http://h:32400/hubs/home/onDeck?x=1"))
        assertEquals("/playlists/9/items", b.plexListPath("/playlists/9/items"))
        assertEquals("", b.plexListPath("/etc/passwd"))
        assertEquals("", b.plexListPath("/library/../x"))
    }

    @Test fun randomSourcesAndSortParam() {
        val b = builder()
        assertTrue(b.isRandomOrderSource(j("""{"hubIdentifier":"custom.random.5"}""")))
        assertTrue(b.isRandomOrderSource("/library/collections/5/children?collectionSort=random"))
        assertTrue(b.isRandomOrderSource("/x?sort%3Drandom"))
        assertFalse(b.isRandomOrderSource("/x?sort=titleSort"))
        assertEquals("/library/x?sort=random", b.withPlexSortParam("/library/x", "random"))
        assertEquals("s1::/library/x?a=1&sort=random", b.withPlexSortParam("s1::/library/x?a=1&sort=titleSort", "random"))
        assertEquals("/library/x?sort=titleSort", b.withPlexSortParam("/library/x?sort=titleSort", "year"))
    }

    @Test fun sectionStamping() {
        val b = builder()
        assertEquals("6", b.sectionIdFromHubPath("/library/sections/6/all"))
        assertEquals("9", b.sectionIdFromHubPath("recentlyAdded.9"))
        val hub = j("""{"identifier":"custom.collection.5","hubKey":null,"items":[{"ratingKey":"1","librarySectionID":"3"},{"ratingKey":"2","librarySectionID":"3"},{"ratingKey":"3"}]}""")
        val out = b.stampMappedHubSection(hub)
        assertEquals("3", out.getString("librarySectionID"))
        assertEquals("3", out.getJSONArray("items").getJSONObject(2).getString("librarySectionID"))
        val none = j("""{"identifier":"x","items":[{"ratingKey":"1"}]}""")
        assertEquals(none.toString(), b.stampMappedHubSection(none).toString())
    }

    @Test fun recentEpisodesFromOneBatchCollapseToOneCard() {
        val day = 86400.0
        val items = listOf(
            j("""{"type":"episode","ratingKey":"1","grandparentRatingKey":"50","showTitle":"Show","title":"Ep1","addedAt":1000000}"""),
            j("""{"type":"episode","ratingKey":"2","grandparentRatingKey":"50","showTitle":"Show","title":"Ep2","addedAt":1000100}"""),
            j("""{"type":"episode","ratingKey":"3","grandparentRatingKey":"50","showTitle":"Show","title":"Ep3","addedAt":${1000000 + 3 * day * 1000}}"""),
            j("""{"type":"movie","ratingKey":"9","title":"Film"}"""),
        )
        val out = builder().collapseRecentShows(items, "recentlyAdded.6", "Recently Added")
        assertEquals(listOf("1", "3", "9"), out.map { it.getString("ratingKey") })
        assertEquals("Show", out[0].getString("title"))
        assertEquals("2/3", out[0].getString("cardAspect"))
        assertEquals(items, builder().collapseRecentShows(items, "home.continue", "Continue Watching"))
    }

    @Test fun hubsFromMusicShufflesAndPaths() {
        val data = j(
            """{"MediaContainer":{"Hub":[
              {"hubIdentifier":"music.recent.added.24","title":"Recently Added","type":"album","key":"/hubs/sections/24/x",
               "Metadata":[{"ratingKey":"1","type":"album","title":"A"},{"ratingKey":"2","type":"artist","title":"B"}]},
              {"hubIdentifier":"custom.collection.6.77","title":"Shuffled","key":"/library/collections/77/children?collectionSort=random",
               "Metadata":[{"ratingKey":"11","type":"movie","title":"M1"},{"ratingKey":"12","type":"movie","title":"M2"}]},
              {"hubIdentifier":"empty","title":"Empty","Metadata":[]},
              {"hubIdentifier":"movie.music","title":"Music Movies","type":"movie","Metadata":[{"ratingKey":"21","type":"movie","title":"X"}]}]}}""",
        )
        val rows = builder(many = true) { it.reversed() }.hubsFrom(data)
        assertEquals(listOf("music.recent.added.24", "custom.collection.6.77", "movie.music"), rows.map { it.getString("identifier") })
        val music = rows[0].getJSONArray("items")
        assertEquals("square", music.getJSONObject(0).getString("cardAspect"))
        assertEquals("24", rows[0].getString("librarySectionID"))
        val shuffled = rows[1]
        assertTrue(shuffled.getBoolean("randomOrder"))
        assertEquals("s1::/library/collections/77/children?collectionSort=random&sort=random", shuffled.getString("hubKey"))
        assertEquals("77", shuffled.getString("collectionRatingKey"))
        assertEquals("12", shuffled.getJSONArray("items").getJSONObject(0).getString("ratingKey"))
        assertFalse(rows[2].getJSONArray("items").getJSONObject(0).has("cardAspect") && rows[2].getJSONArray("items").getJSONObject(0).optString("cardAspect") == "square")
    }

    @Test fun continueCardsUseShowPoster() {
        val ep = j("""{"type":"episode","ratingKey":"7","parentRatingKey":"60","grandparentRatingKey":"50","title":"Pilot","showTitle":"Show","thumbPath":"/library/metadata/7/thumb/1"}""")
        val out = builder().asContinueWatchingItem(ep, false)
        assertEquals("Show", out.getString("title"))
        assertEquals("Pilot", out.getString("episodeTitle"))
        assertEquals("/library/metadata/50/thumb", out.getString("grandparentThumbPath"))
        assertTrue(out.getString("thumb").contains("%2Flibrary%2Fmetadata%2F50%2Fthumb"))
        val season = builder().asContinueWatchingItem(ep, true)
        assertTrue(season.getString("thumb").contains("%2Flibrary%2Fmetadata%2F60%2Fthumb"))
        assertTrue(season.getBoolean("preferSeasonPoster"))
        val movie = j("""{"type":"movie","ratingKey":"1"}""")
        assertEquals(movie.toString(), builder().asContinueWatchingItem(movie, false).toString())
    }
}
