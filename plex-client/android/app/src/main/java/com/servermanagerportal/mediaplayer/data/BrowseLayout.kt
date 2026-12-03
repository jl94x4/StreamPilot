package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * The numbers a native poster grid is laid out with, in the web page's own layout units (the screen is [vw] units wide
 * and the native view scales everything by screen width / [vw]). Until now they were read off the web page's hidden
 * copy of the grid; a native screen keeps them as constants.
 */
data class BrowseLayout(
    val cols: Int, val cardW: Double, val colGap: Double, val rowGap: Double, val posterH: Double, val radius: Double,
    val padL: Double, val padT: Double, val capTop: Double, val capLeft: Double,
    val titleSize: Double, val titleLine: Double, val subSize: Double, val subLine: Double, val subTop: Double,
    val bottomPad: Double, val square: Boolean,
) {
    /** The same JSON the web's `measureBrowseLayout` sent (key for key). */
    fun toJson(): JSONObject = JSONObject().put("cols", cols).put("cardW", Js.json(cardW)).put("colGap", Js.json(colGap)).put("rowGap", Js.json(rowGap))
        .put("posterH", Js.json(posterH)).put("radius", Js.json(radius)).put("padL", Js.json(padL)).put("padT", Js.json(padT))
        .put("capTop", Js.json(capTop)).put("capLeft", Js.json(capLeft)).put("titleSize", Js.json(titleSize)).put("titleLine", Js.json(titleLine))
        .put("subSize", Js.json(subSize)).put("subLine", Js.json(subLine)).put("subTop", Js.json(subTop)).put("bottomPad", Js.json(bottomPad)).put("square", square)

    companion object {
        /**
         * The loading placeholder of the TV Watchlist (24 boxes; measured from the web skeleton on 1920x1080, in layout units):
         * poster 105.5 x 158.5, row pitch 184.5, caption bars 79 x 7 and 35 x 4.5, grey 1A1D23. The web one shimmers; this is still.
         */
        fun tvSkeleton(count: Int = 24): JSONObject = JSONObject().put("count", count).put("pw", Js.json(105.5)).put("ph", Js.json(158.5))
            .put("pitch", Js.json(184.5)).put("radius", 6).put("color", "#1A1D23")
            .put("bars", org.json.JSONArray().put(JSONObject().put("top", 5).put("w", 79).put("h", 7).put("radius", Js.json(1.5)))
                .put(JSONObject().put("top", Js.json(16.5)).put("w", 35).put("h", Js.json(4.5)).put("radius", Js.json(1.5))))

        /**
         * The empty / failed screen of a TV grid (measured from the web status panel; the page is at zoom 0.5, so its CSS
         * 22.5 / 31.5 / 15.75 are 11.25 / 15.75 / 7.875 here). The panel is 108 high, about 300 wide at most for the text (the web block is 288; 300 gave the same line breaks)
         * (`max-w-lg`), and centres message + gap (+ Retry): the empty state has the screen title above it (panel from 41.4),
         * the failed one (a Retry button) has none (panel from 12.15). The native view wraps and centres from these numbers.
         * Android sets this font a little narrower and lower than the web, so the size (11.5 instead of 11.25) and a two-unit
         * nudge up were fitted against the web screenshot. The menu-open width is assumed (same right edge), not measured.
         */
        fun tvStatus(message: String, retry: String?, menuOpen: Boolean): JSONObject {
            val x = if (menuOpen) 166.5 else 60.75
            val o = JSONObject().put("title", message).put("x", Js.json(x)).put("w", Js.json(946.5 - x))
                .put("panelY", Js.json(if (retry == null) 41.4 else 12.15)).put("panelH", 108).put("maxW", 300)
                .put("titleSize", Js.json(11.5)).put("titleLine", Js.json(15.75)).put("nudge", -2)
            if (retry == null) return o.put("extra", 7)
            return o.put("button", JSONObject().put("label", retry).put("gap", 9).put("h", Js.json(22.5)).put("size", Js.json(7.875))
                .put("padX", Js.json(11.25)).put("radius", Js.json(6.75)))
        }

        /** The screen heading ("Watchlist"): left, top, size, weight, line height and letter spacing, in layout units (measured from the web h1; the page runs at zoom 0.5, so the CSS 27 / 36 / -0.675 are 13.5 / 18 / -0.3375 here; -0.3 matched the web's rendering best on Android). */
        fun tvTitle(text: String, menuOpen: Boolean): JSONObject = JSONObject().put("text", text)
            .put("x", Js.json(if (menuOpen) 166.5 else 60.75)).put("y", Js.json(12.15)).put("size", Js.json(13.5)).put("weight", 900)
            .put("line", 18).put("spacing", Js.json(-0.3))

        /**
         * The Collection page's heading: a small yellow letter-spaced line ("COLLECTIONS": 10 CSS px, 900, 2.5 spacing, at zoom 0.5 = 5 / 1.25,
         * top 12.15) and the collection's name under it (13.5 / 900 like the Watchlist heading, top 19.65). Measured from the live page.
         */
        fun tvCollectionTitle(text: String, eyebrow: String, menuOpen: Boolean): JSONObject = tvTitle(text, menuOpen).put("y", Js.json(19.15)).put("spacing", Js.json(-0.4))
            .put("eyebrow", JSONObject().put("text", eyebrow.uppercase()).put("x", Js.json((if (menuOpen) 166.5 else 60.75) - 0.5)).put("y", Js.json(11.65)).put("size", 5).put("line", Js.json(7.5))
                .put("spacing", Js.json(1.25)).put("weight", 900).put("color", "#F7C600"))

        /** The Collection grid: the Watchlist's columns and card sizes, starting lower (48.9) because of the two-line heading. */
        fun tvCollection(menuOpen: Boolean): BrowseLayout = tvWatchlist(menuOpen).copy(padT = 48.9)

        /** Layout units across the screen on a TV (the web page is 960 CSS px wide at the TV's density). */
        const val TV_VW = 960.0

        /**
         * The TV Watchlist: eight posters across with the menu closed, seven with the left menu open (the page re-flows
         * and the grid starts further right). Measured from the web page on a 1920x1080 screen.
         */
        fun tvWatchlist(menuOpen: Boolean): BrowseLayout = if (menuOpen)
            BrowseLayout(7, 106.5, 5.7265625, 5.625, 160.0, 3.0, 166.5, 41.3984375, 4.9453125, 2.25, 7.65, 9.5625, 6.3, 11.25, 1.125, 80.0, false)
        else
            BrowseLayout(8, 106.0, 5.421875, 5.625, 158.5, 3.0, 60.75, 41.3984375, 4.9453125, 2.25, 7.65, 9.5625, 6.3, 11.25, 1.125, 80.0, false)
    }
}
