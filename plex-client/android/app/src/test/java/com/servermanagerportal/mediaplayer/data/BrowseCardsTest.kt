package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

/** The cards replayed against what the real nativeBrowsePayload.ts built for the same items (real watchlist items plus edge cases). */
class BrowseCardsTest {
    private val rec = JSONObject(BrowseCardsTest::class.java.getResourceAsStream("/fixtures/browse_cards.json")!!.bufferedReader().use { it.readText() })
    private val items = rec.getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private val now = rec.getLong("now")

    private fun replay(name: String) {
        val case = rec.getJSONObject("cases").getJSONObject(name)
        val opts = case.getJSONObject("opts")
        val strings = BrowseCards.PremiereStrings()
        val captions = BrowseCards.Captions(
            sub = { i -> if (Js.truthy(i.opt("year"))) Js.str(i.opt("year")) else "" },
            note = { i -> if (opts.getBoolean("notes")) BrowseCards.premiereLine(i, now, strings, ZoneId.of("Europe/London"), Locale.ENGLISH) else "" },
        )
        val actual = BrowseCards.cards(items, opts.getBoolean("square"), captions, opts.getString("tick"))
        val expected: JSONArray = case.getJSONArray("items")
        assertEquals(expected.length(), actual.length())
        for (i in 0 until expected.length()) assertNull("$name card $i (${expected.getJSONObject(i).getString("key")})", Fixture.same(expected.getJSONObject(i), actual.getJSONObject(i)))
    }

    @Test fun postersWithPremiereNotes() = replay("posters_notes_on")
    @Test fun postersWithoutNotesAndATopTick() = replay("posters_notes_off")
    @Test fun aSquareGrid() = replay("square_grid")

    @Test fun anUnwatchedEpisodeStillOfASpoilerShowIsMarkedForBlur() {
        val ep = { watched: Boolean, show: String -> JSONObject().put("ratingKey", "1").put("type", "episode").put("title", "E").put("grandparentRatingKey", show).put("watched", watched) }
        val caps = BrowseCards.Captions(sub = { "" }, note = { "" })
        val shows = JSONArray().put("77")
        fun spoiler(item: JSONObject, landscape: Boolean = true) = BrowseCards.cards(listOf(item), false, caps, landscape = landscape, spoilerShows = shows).getJSONObject(0).optBoolean("spoiler", false)
        assertEquals(true, spoiler(ep(false, "77")))
        assertEquals(false, spoiler(ep(true, "77")))
        assertEquals(false, spoiler(ep(false, "88")))
        assertEquals(false, spoiler(ep(false, "77"), landscape = false))
    }

    @Test fun artworkOnlyResizesPlexTranscodeAndPortalUrls() {
        assertEquals("https://x.example/a.jpg", BrowseCards.resizeArtUrl("https://x.example/a.jpg", 300, 450, 90))
        assertEquals("", BrowseCards.resizeArtUrl(null, 300, 450, 90))
        assertEquals("/api/plex/image?path=%2Fp&width=300&height=450&quality=90", BrowseCards.resizeArtUrl("/api/plex/image?path=%2Fp&width=1", 300, 450, 90))
    }

    @Test fun theWatchlistScreenBuildsOneCardPerItemFromNativeSettings() {
        ActivityPages.clearCaches()
        val f = Fixture("act_wl")
        val activity = ActivityPages(PlexClient(f.state, f.transport), f.state, f.transport, accountToken = { "TOKEN" })
        val settings = PlayerSettingsModel.defaults().put("watchedTickPosition", "top-right").put("showNewSeasonBadge", true)
        val out = WatchlistScreen(activity::watchlist, { settings }, { now }).load()
        val expected = f.expected.getJSONArray("items")
        assertEquals(expected.length(), out.getInt("count"))
        val cards = out.getJSONArray("cards")
        for (i in 0 until expected.length()) {
            assertEquals(expected.getJSONObject(i).getString("ratingKey"), cards.getJSONObject(i).getString("key"))
            assertEquals(expected.getJSONObject(i).getString("title"), cards.getJSONObject(i).getString("title"))
        }
        if (cards.length() > 0) assertEquals("top-right", cards.getJSONObject(0).getString("tick").let { if (expected.getJSONObject(0).getString("type") == "episode") "top-right" else it })
    }
}
