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
        assertEquals(82.02, st.getDouble("titleY"), 0.0)
        assertTrue(!st.has("button"))
    }

    @Test fun aFailedLoadIsJustTheRetryPanel() {
        val out = WatchlistScreen({ JSONObject() }, { PlayerSettingsModel.defaults() }).failed("Could not load", "Retry")
        assertTrue(!out.has("title"))
        val st = out.getJSONObject("status")
        assertEquals(41.5, st.getDouble("titleY"), 0.0)
        assertEquals("Retry", st.getJSONObject("button").getString("label"))
        assertEquals(67.27, st.getJSONObject("button").getDouble("y"), 0.0)
    }
}
