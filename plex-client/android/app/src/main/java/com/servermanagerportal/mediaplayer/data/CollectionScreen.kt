package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * What a native Collection page needs from native data only: the title (from the collection itself) and the cards, laid out
 * like the Watchlist grid under a taller heading (the small "COLLECTIONS" line, then the collection's name).
 * Portrait posters only: a 16:9 hero grid or a music (square) collection stays with the web page.
 */
class CollectionScreen(
    private val collection: (ratingKey: String, query: Map<String, String>) -> JSONObject,
    private val settings: () -> JSONObject,
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    /** `{count, cards, title, layout, layouts, vw}`; `count` 0 = empty (the web page keeps its own panel for that). */
    fun load(ratingKey: String, sectionKey: String, menuOpen: Boolean = false, eyebrow: String = "Collections", fallbackTitle: String = "Collections"): JSONObject {
        val data = collection(ratingKey, if (sectionKey.isEmpty()) emptyMap() else mapOf("section" to sectionKey))
        return fromItems(Js.list(data.opt("children")), Js.str(data.optJSONObject("item")?.opt("title")).ifEmpty { fallbackTitle }, eyebrow, menuOpen)
    }

    /** The same heading + grid for any page of posters under a name (a collection, a studio or network). */
    fun fromItems(items: List<JSONObject>, name: String, eyebrow: String, menuOpen: Boolean): JSONObject {
        val s = settings()
        val music = items.any { BrowseCards.isMusic(it) }
        // a playlist of episodes draws 16:9 stills (the web grid's cards): landscape layout, still images, episode captions
        val landscape = items.isNotEmpty() && items.all { Js.str(it.opt("type")) == "episode" }
        val cards = BrowseCards.cards(items, square = false, landscape = landscape,
            captions = BrowseCards.watchlistCaptions(s.optBoolean("showNewSeasonBadge", false), now()),
            tickPosition = Js.str(s.opt("watchedTickPosition")).ifEmpty { "bottom-left" }, spoilerShows = s.optJSONArray("spoilerShows"))
        return JSONObject().put("count", cards.length()).put("cards", cards).put("music", music)
            .put("title", BrowseLayout.tvCollectionTitle(name, eyebrow, menuOpen))
            .put("layout", BrowseLayout.tvCollection(menuOpen, landscape).toJson()).put("vw", BrowseLayout.TV_VW)
            .put("layouts", JSONObject().put("closed", BrowseLayout.tvCollection(false, landscape).toJson()).put("open", BrowseLayout.tvCollection(true, landscape).toJson()))
    }

    /** The heading with a placeholder or panel under it: `loading` (the boxes), `empty` (the message box) or `failed` (message + Retry). */
    fun state(kind: String, name: String, eyebrow: String, message: String, retry: String, menuOpen: Boolean): JSONObject {
        val out = JSONObject().put("count", 0).put("cards", JSONArray()).put("title", BrowseLayout.tvCollectionTitle(name, eyebrow, menuOpen))
            .put("layout", BrowseLayout.tvCollection(menuOpen).toJson()).put("vw", BrowseLayout.TV_VW)
        return when (kind) {
            "loading" -> out.put("skeleton", BrowseLayout.tvSkeleton())
            "failed" -> out.put("status", BrowseLayout.tvHeadedStatus(message, retry, menuOpen))
            else -> out.put("status", BrowseLayout.tvHeadedStatus(message, null, menuOpen))
        }
    }
}
