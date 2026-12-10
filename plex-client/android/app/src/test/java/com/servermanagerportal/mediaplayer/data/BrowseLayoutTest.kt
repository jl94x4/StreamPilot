package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixed Watchlist layout equals what the web page measured and sent, menu closed and open. */
class BrowseLayoutTest {
    private val rec = JSONObject(BrowseLayoutTest::class.java.getResourceAsStream("/fixtures/watchlist_layout.json")!!.bufferedReader().use { it.readText() })

    @Test fun closedMenuMatchesTheWebPage() = assertNull(Fixture.same(rec.getJSONObject("closed"), BrowseLayout.tvWatchlist(false).toJson()))
    @Test fun openMenuMatchesTheWebPage() = assertNull(Fixture.same(rec.getJSONObject("open"), BrowseLayout.tvWatchlist(true).toJson()))
    @Test fun theScreenWidthIsTheWebPages() = assertEquals(rec.getDouble("vw"), BrowseLayout.TV_VW, 0.0)

    @Test fun theCardsAndGapsFillTheContentWidthToTheRightEdge() {
        for (open in listOf(false, true)) {
            val l = BrowseLayout.tvWatchlist(open)
            val right = l.padL + l.cols * l.cardW + (l.cols - 1) * l.colGap
            assertTrue("menuOpen=$open ends at $right", right in 940.0..947.0)
        }
    }

    @Test fun theWatchlistScreenCarriesTheLayout() {
        val out = WatchlistScreen({ JSONObject().put("items", org.json.JSONArray()) }, { PlayerSettingsModel.defaults() }).load(menuOpen = true)
        assertEquals(0, out.getInt("count"))
        assertEquals(7, out.getJSONObject("layout").getInt("cols"))
        assertEquals(960.0, out.getDouble("vw"), 0.0)
    }

    @Test fun theWatchlistTitleIsTheMeasuredWebHeading() {
        val t = WatchlistScreen({ JSONObject().put("items", org.json.JSONArray()) }, { PlayerSettingsModel.defaults() }).load().getJSONObject("title")
        assertEquals("Watchlist", t.getString("text"))
        assertEquals(60.75, t.getDouble("x"), 0.0)
        assertEquals(12.15, t.getDouble("y"), 0.0)
        assertEquals(13.5, t.getDouble("size"), 0.0)
        assertEquals(900, t.getInt("weight"))
        assertEquals(18, t.getInt("line"))
        assertEquals(-0.3, t.getDouble("spacing"), 0.0)
    }

    @Test fun anEmptyWatchlistCarriesTheTitleAndTheEmptyPanel() {
        val out = WatchlistScreen({ JSONObject().put("items", org.json.JSONArray()) }, { PlayerSettingsModel.defaults() }).load()
        val st = out.getJSONObject("status")
        assertEquals("Your watchlist is empty", st.getString("title"))
        assertEquals(41.4, st.getDouble("panelY"), 0.0)
        assertEquals(300, st.getInt("maxW"))
        assertTrue(!st.has("button"))
    }

    @Test fun aFailedLoadIsJustTheRetryPanel() {
        val out = WatchlistScreen({ JSONObject() }, { PlayerSettingsModel.defaults() }).failed("Could not load", "Retry")
        assertTrue(!out.has("title"))
        val st = out.getJSONObject("status")
        assertEquals(12.15, st.getDouble("panelY"), 0.0)
        assertEquals("Retry", st.getJSONObject("button").getString("label"))
        assertEquals(9, st.getJSONObject("button").getInt("gap"))
    }

    @Test fun theLoadingScreenIsTheTitleAndTwentyFourPlaceholders() {
        val out = WatchlistScreen({ JSONObject() }, { PlayerSettingsModel.defaults() }).loading()
        assertEquals(0, out.getInt("count"))
        assertEquals("Watchlist", out.getJSONObject("title").getString("text"))
        val sk = out.getJSONObject("skeleton")
        assertEquals(24, sk.getInt("count"))
        assertEquals(184.5, sk.getDouble("pitch"), 0.0)
        assertEquals(2, sk.getJSONArray("bars").length())
    }

    @Test fun theEmptyScreenAnswersWithoutFetching() {
        val out = WatchlistScreen({ error("no fetch") }, { PlayerSettingsModel.defaults() }).empty(emptyMessage = "Nothing here")
        assertEquals("Nothing here", out.getJSONObject("status").getString("title"))
        assertEquals("Watchlist", out.getJSONObject("title").getString("text"))
    }

    // The library grid, as measured on the emulator (layout units): size -> cols, card width, gap (closed menu, small text).
    @Test fun theLibraryGridMatchesTheWebPageAtEveryPosterSize() {
        val seen = listOf(Triple(5.0, 16, 50.4453125), Triple(7.0, 11, 73.890625), Triple(9.5, 8, 102.3046875), Triple(13.0, 6, 137.3515625), Triple(17.0, 4, 209.3984375))
        for ((size, cols, cardW) in seen) {
            val l = BrowseLayout.tvLibrary(size, false, "small", "slight")
            assertEquals("cols at $size", cols, l.cols)
            assertEquals("cardW at $size", cardW, l.cardW, 0.6)
            assertEquals(60.75, l.padL, 0.01)
            assertEquals(90.171875, l.padT, 0.01)
            assertEquals(l.cardW * 1.5, l.posterH, 0.001)
        }
        assertEquals(3.375, BrowseLayout.tvLibrary(5.0, false, "small", "slight").colGap, 0.001)
        assertEquals(6.75, BrowseLayout.tvLibrary(17.0, false, "small", "slight").colGap, 0.001)
    }

    @Test fun theLibraryGridFollowsTheMenuAndTheTextSize() {
        val open = BrowseLayout.tvLibrary(9.5, true, "small", "slight")
        assertEquals(7, open.cols); assertEquals(166.5, open.padL, 0.01); assertEquals(102.6171875, open.cardW, 0.6)
        val medium = BrowseLayout.tvLibrary(9.5, false, "medium", "slight")
        assertEquals(8, medium.cols); assertEquals(67.5, medium.padL, 0.01); assertEquals(100.34375, medium.cardW, 0.2); assertEquals(100.5, medium.padT, 0.01)
        assertEquals(6.25, medium.colGap, 0.001); assertEquals(8.5, medium.titleSize, 0.001)
        val mediumOpen = BrowseLayout.tvLibrary(9.5, true, "medium", "slight")
        assertEquals(7, mediumOpen.cols); assertEquals(98.78125, mediumOpen.cardW, 0.2)
        val large = BrowseLayout.tvLibrary(9.5, false, "large", "rounded")
        assertEquals(8, large.cols); assertEquals(77.625, large.padL, 0.01); assertEquals(97.390625, large.cardW, 0.2)
        assertEquals(116.1640625, large.padT, 0.01); assertEquals(9.775, large.titleSize, 0.001); assertEquals(6.0, large.radius, 0.0)
        assertEquals(6, BrowseLayout.tvLibrary(9.5, true, "large", "slight").cols)
    }

    // The Collection / Studio states, measured on the emulator with a collection that does not exist: the empty box starts at 48.9.
    @Test fun aHeadedScreensEmptyStateIsThePlainBoxUnderTheHeading() {
        val o = BrowseLayout.tvHeadedStatus("This collection is empty.", null, false)
        assertEquals(48.9, o.getDouble("panelY"), 0.001); assertEquals(68.5, o.getDouble("panelH"), 0.001)
        assertEquals(60.75, o.getDouble("x"), 0.001); assertEquals(885.75, o.getDouble("w"), 0.001)
        assertEquals(6.75, o.getJSONObject("box").getDouble("radius"), 0.001)
        assertEquals(166.5, BrowseLayout.tvHeadedStatus("x", null, true).getDouble("x"), 0.001)
    }

    @Test fun aHeadedScreensFailedStateIsTheRetryPanelMovedBelowTheHeading() {
        val o = BrowseLayout.tvHeadedStatus("Could not load", "Retry", false)
        assertEquals(48.9, o.getDouble("panelY"), 0.001); assertEquals(108.0, o.getDouble("panelH"), 0.001)
        assertEquals("Retry", o.getJSONObject("button").getString("label")); assertTrue(!o.has("box"))
    }

    @Test fun theCollectionStatesCarryTheTwoLineHeadingAndTheGridLayout() {
        val screen = CollectionScreen({ _, _ -> JSONObject() }, { PlayerSettingsModel.defaults() })
        val loading = screen.state("loading", "Marvel", "Collections", "", "Retry", false)
        assertTrue(loading.has("skeleton")); assertEquals("Marvel", loading.getJSONObject("title").getString("text"))
        assertEquals(48.9, loading.getJSONObject("layout").getDouble("padT"), 0.001)
        assertTrue(screen.state("empty", "Marvel", "Collections", "Empty", "Retry", true).getJSONObject("status").has("box"))
        assertTrue(screen.state("failed", "Marvel", "Collections", "Nope", "Retry", false).getJSONObject("status").has("button"))
    }

    @Test fun theSavedPosterSizeReadsLikeTheWebsParser() {
        assertEquals(9.5, NativeSettings.parsePosterSize(null), 0.0)
        assertEquals(9.5, NativeSettings.parsePosterSize("junk"), 0.0)
        assertEquals(5.0, NativeSettings.parsePosterSize("small"), 0.0)
        assertEquals(13.0, NativeSettings.parsePosterSize("xlarge"), 0.0)
        assertEquals(7.25, NativeSettings.parsePosterSize("7.3"), 0.0)
        assertEquals(4.5, NativeSettings.parsePosterSize("1"), 0.0)
        assertEquals(18.0, NativeSettings.parsePosterSize("99"), 0.0)
        val store = object : KeyValueStore { override fun get(key: String) = mapOf(UserDataManifest.exportKey(NativeSettings.POSTER_SIZE_KEY) to "13")[key] }
        assertEquals(13.0, exportSettings(store).posterSize(), 0.0)
        assertEquals(8.25, exportSettings(store).posterSize(phone = true), 0.0)
    }

    @Test fun theLibraryPageUsesTheSavedSizeWhenThePageSendsNone() {
        val screen = LibraryScreen({ _, _ -> JSONObject().put("items", org.json.JSONArray()).put("type", "movie") }, { PlayerSettingsModel.defaults() }, posterSize = { 13.0 })
        assertEquals(6, screen.page("k", emptyMap(), JSONObject().put("menuOpen", false)).getJSONObject("layout").getInt("cols").let { it })
        assertEquals(15, screen.page("k", emptyMap(), JSONObject().put("size", 5.0)).getJSONObject("layout").getInt("cols"))
    }
}

/** The tests below cover the reader of the WebView's exported copy (the app itself now reads the native copy). */
private fun exportSettings(store: KeyValueStore) = NativeSettings(store, UserDataManifest.EXPORT_PREFIX)
