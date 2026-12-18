package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * What a native Watchlist screen needs, from native data only: the cards (artwork, captions, progress, tick) built from
 * the Watchlist items and the user's settings (watched-tick corner, new-season notice). The web page's items and
 * measuring are not involved.
 */
class WatchlistScreen(
    private val watchlist: () -> JSONObject,
    private val settings: () -> JSONObject,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val history: Boolean = false,
) {
    /** `{count, cards: [...], layout, vw}`; an empty Watchlist is `count` 0 (the screen then shows its empty state). */
    fun load(menuOpen: Boolean = false, title: String = "Watchlist", emptyMessage: String = "Your watchlist is empty"): JSONObject {
        val items = Js.list(watchlist().opt("items"))
        val s = settings()
        val cards = BrowseCards.cards(items, square = false,
            captions = if (history) BrowseCards.historyCaptions(now()) else BrowseCards.watchlistCaptions(s.optBoolean("showNewSeasonBadge", false), now()),
            tickPosition = Js.str(s.opt("watchedTickPosition")).ifEmpty { "bottom-left" })
        val out = JSONObject().put("count", cards.length()).put("cards", cards)
            .put("title", BrowseLayout.tvTitle(title, menuOpen)).put("layout", BrowseLayout.tvWatchlist(menuOpen).toJson()).put("vw", BrowseLayout.TV_VW)
            .put("layouts", JSONObject().put("closed", BrowseLayout.tvWatchlist(false).toJson()).put("open", BrowseLayout.tvWatchlist(true).toJson()))
        if (cards.length() == 0) out.put("status", BrowseLayout.tvStatus(emptyMessage, null, menuOpen))
        return out
    }

    /** Nothing on the Watchlist (known without fetching): the heading and the empty panel. */
    fun empty(menuOpen: Boolean = false, title: String = "Watchlist", emptyMessage: String = "Your watchlist is empty"): JSONObject =
        JSONObject().put("count", 0).put("cards", org.json.JSONArray()).put("title", BrowseLayout.tvTitle(title, menuOpen))
            .put("layout", BrowseLayout.tvWatchlist(menuOpen).toJson()).put("vw", BrowseLayout.TV_VW).put("status", BrowseLayout.tvStatus(emptyMessage, null, menuOpen))

    /** Still loading: the heading and the placeholder boxes (no cards yet). */
    fun loading(menuOpen: Boolean = false, title: String = "Watchlist"): JSONObject =
        JSONObject().put("count", 0).put("cards", org.json.JSONArray()).put("title", BrowseLayout.tvTitle(title, menuOpen))
            .put("layout", BrowseLayout.tvWatchlist(menuOpen).toJson()).put("vw", BrowseLayout.TV_VW).put("skeleton", BrowseLayout.tvSkeleton())

    /** The load failed: the status panel alone (no screen title), with a Retry button. */
    fun failed(message: String, retryLabel: String, menuOpen: Boolean = false): JSONObject =
        JSONObject().put("count", 0).put("cards", org.json.JSONArray()).put("layout", BrowseLayout.tvWatchlist(menuOpen).toJson())
            .put("vw", BrowseLayout.TV_VW).put("status", BrowseLayout.tvStatus(message, retryLabel, menuOpen))
}
