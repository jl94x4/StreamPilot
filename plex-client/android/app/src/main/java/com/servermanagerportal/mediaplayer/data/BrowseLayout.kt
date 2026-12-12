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
        fun tvCollection(menuOpen: Boolean, landscape: Boolean = false): BrowseLayout =
            tvWatchlist(menuOpen).copy(padT = 48.9).let { if (landscape) it.copy(posterH = if (menuOpen) 59.8 else 59.5) else it }

        /** Poster corner radius in layout units (2 px each on a 1080p TV): Settings > Appearance > Poster corners. */
        fun cornerUnits(corners: String): Double = when (corners) { "square" -> 0.0; "rounded" -> 4.0; else -> 2.0 }

        /** The saved corner radius, set when the look is applied; the Watchlist / Collection / Search grids read it. */
        @Volatile var radiusUnits: Double = 2.0

        /** Layout units across the screen on a TV (the web page is 960 CSS px wide at the TV's density). */
        const val TV_VW = 960.0

        /**
         * The TV Watchlist: eight posters across with the menu closed, seven with the left menu open (the page re-flows
         * and the grid starts further right). Measured from the web page on a 1920x1080 screen.
         */
        fun tvWatchlist(menuOpen: Boolean): BrowseLayout = if (menuOpen)
            BrowseLayout(7, 106.5, 5.7265625, 5.625, 160.0, radiusUnits, 166.5, 41.3984375, 4.9453125, 2.25, 7.65, 9.5625, 6.3, 11.25, 1.125, 80.0, false)
        else
            BrowseLayout(8, 106.0, 5.421875, 5.625, 158.5, radiusUnits, 60.75, 41.3984375, 4.9453125, 2.25, 7.65, 9.5625, 6.3, 11.25, 1.125, 80.0, false)

        /**
         * The empty / failed panel of a screen with the two-line heading (Collection, Studio): it starts under the heading at 48.9
         * (the same top as the grid). Failed = the Watchlist's panel (message + Retry, 108 high) moved down; empty = the web page's
         * plain bordered box (68.5 high, 13.5 radius, 0.5 border rgb(48,54,61), 3% white fill, message 9 / 600 at 80% white),
         * measured on the emulator with a collection that does not exist (menu closed: 60.75 to 946.5; open: from 166.5, assumed).
         */
        fun tvHeadedStatus(message: String, retry: String?, menuOpen: Boolean): JSONObject {
            val x = if (menuOpen) 166.5 else 60.75
            if (retry != null) return tvStatus(message, retry, menuOpen).put("panelY", Js.json(48.9))
            return JSONObject().put("title", message).put("x", Js.json(x)).put("w", Js.json(946.5 - x)).put("panelY", Js.json(48.9)).put("panelH", Js.json(68.5))
                .put("maxW", 800).put("titleSize", Js.json(9.0)).put("titleLine", Js.json(13.5))
                .put("box", JSONObject().put("radius", Js.json(6.75)).put("border", Js.json(0.5)).put("borderColor", "#30363D").put("fill", "#08FFFFFF").put("textColor", "#CCFFFFFF"))
        }

        /** Text-size scale of the TV page (small / medium / large); the page's rem, gaps, menu and captions all scale with it. */
        fun textScale(textSize: String): Double = when (textSize) { "small" -> 0.9; "large" -> 1.15; else -> 1.0 }

        /** The first row's top at each text scale: the heading and toolbar above it do not scale exactly in line (measured on the emulator). */
        private fun libraryPadT(s: Double): Double = when {
            s <= 0.9 -> 90.171875
            s <= 1.0 -> 90.171875 + (s - 0.9) / 0.1 * (100.5 - 90.171875)
            else -> 100.5 + (s - 1.0) / 0.15 * (116.1640625 - 100.5)
        }

        /**
         * The TV library Browse grid, worked out instead of read off the page. The page lays it out as
         * `repeat(auto-fill, minmax(size rem / textScale, 1fr))` at zoom 0.5 with the root font at 20 x textScale px, so in
         * layout units: a column is at least `size x 10` wide, the gap is `gapRem x 10 x textScale` (0.375 / 0.5 / 0.625 / 0.75 rem by size),
         * the grid starts at 67.5 x textScale (menu closed) or 185 x textScale (menu open) and ends 46 x textScale from the right edge.
         * Captions scale with the text. Checked against the page at 5, 7, 9.5, 13 and 17 and at all three text sizes (BrowseLayoutTest).
         * Phone and music (square) libraries are not covered: those keep the measured layout.
         */
        fun tvLibrary(size: Double, menuOpen: Boolean, textSize: String, corners: String): BrowseLayout {
            val s = textScale(textSize)
            val gapRem = if (size < 6.25) 0.375 else if (size < 8.25) 0.5 else if (size < 11.5) 0.625 else 0.75
            val gap = gapRem * 10 * s
            val padL = (if (menuOpen) 185.0 else 67.5) * s
            val width = TV_VW - 46 * s - padL
            val cols = Math.max(1, Math.floor((width + gap) / (size * 10 + gap)).toInt())
            val cardW = (width - (cols - 1) * gap) / cols
            val radius = cornerUnits(corners)
            return BrowseLayout(cols, cardW, gap, gap, cardW * 1.5, radius, padL, libraryPadT(s), 5.5 * s, 2.5 * s,
                8.5 * s, 10.625 * s, 7.0 * s, 12.5 * s, 1.25 * s, 80.0, false)
        }
    }
}
