package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.LibraryBrowse
import com.servermanagerportal.mediaplayer.data.LibraryQueryState
import com.servermanagerportal.mediaplayer.data.LibraryScreen
import com.servermanagerportal.mediaplayer.data.LibraryStates
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * A library on the phone, as the web app's Library page drew it: "Back", the library name (24 sp black), the tab pills
 * (Recommended / Browse / Collections / Studios), the toolbar (sort pill, Filters pill, "N titles") and the poster grid below,
 * which slides the header up as it scrolls and loads the next window near its end. Only Browse is drawn so far: the other tabs,
 * the Filters sheet and the A-Z strip follow. Data is the same [LibraryScreen] / [LibraryBrowse] the TV Browse uses.
 */
object PhoneLibrary {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var root: FrameLayout? = null
    private var header: LinearLayout? = null
    private var grid: NativePhoneGridView? = null
    private var sortPill: TextView? = null
    private var countText: TextView? = null
    private var key = ""
    private var title = ""
    private var sort = "titleSort"
    private var square = false
    private var total = 0
    private var loading = false
    private val cards = JSONArray()
    private var seq = 0
    private var strings: Strings? = null
    private const val WINDOW = 60
    private var libType = ""
    private var base = 0
    private var letter = ""
    private var strip: LinearLayout? = null
    private var sheet: PhoneRowSheet? = null
    private var sheetView = ""
    private var filterData: JSONObject? = null
    private var filterDataKey = ""
    private var mode = "browse" // home (Recommended) | browse | collections | studios
    private var studioMeta: Map<String, JSONObject> = emptyMap()

    private const val MUTED = 0xFF8B949E.toInt()
    private const val BORDER = 0xFF30363D.toInt()
    private const val ACCENT = 0xFFF7C600.toInt()

    private val SORTS = listOf("titleSort", "titleSort:desc", "addedAt:desc", "year:desc", "originallyAvailableAt:desc", "audienceRating:desc",
        "rating:desc", "lastViewedAt:desc", "viewCount:desc", "duration:desc", "mediaHeight:desc")

    private fun dp(a: Context, v: Float) = Math.round(v * a.resources.displayMetrics.density)
    private fun t(k: String) = strings?.t("mediaPlayerPage.$k").orEmpty()

    private fun sortLabel(id: String): String {
        val k = when (id.removeSuffix(":desc").removeSuffix(":asc")) {
            "addedAt" -> "sortAdded"; "episode.addedAt" -> "sortEpisodeAdded"; "titleSort" -> if (id.endsWith(":desc")) "sortTitleDesc" else "sortTitle"; "year" -> "sortYear"
            "originallyAvailableAt" -> "sortReleased"; "audienceRating" -> "sortRating"; "rating" -> "sortCriticRating"; "lastViewedAt" -> "sortLastPlayed"
            "viewCount" -> "sortPlayCount"; "duration" -> "sortDuration"; "mediaHeight" -> "sortResolution"; "mediaBitrate" -> "sortBitrate"; "mediaSize" -> "sortFileSize"; else -> ""
        }
        return if (k.isEmpty()) id else t(k)
    }

    fun open(activity: Activity, libraryKey: String, libraryTitle: String, type: String) {
        close(false)
        this.activity = activity; key = libraryKey; title = libraryTitle; libType = type; letter = ""
        val c = activity.applicationContext
        strings = Strings.forLocale(c, CapacitorPrefs(c).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val fixed = NativeSettings(CapacitorPrefs(c)).player().optString("libraryDefaultSort", "remember").let { if (it.isEmpty() || it == "remember") "" else it }
        sort = LibraryStates.get(key)?.optString("sort")?.takeIf { it.isNotEmpty() } ?: fixed.ifEmpty { "titleSort" }
        isOpen = true; PhoneChrome.active = libraryTitle
        mode = if (NativeSettings(CapacitorPrefs(c)).player().optString("libraryStartTab") == "recommended") "home" else "browse"
        while (cards.length() > 0) cards.remove(0)
        total = 0; square = false; base = 0
        NativePhoneHomePlugin.instance?.hideRows()
        build(activity)
        loadMode(activity)
    }

    /** A tab was tapped: the screen is built again for it (its header differs) and that tab's content loads. */
    private fun setMode(a: Activity, m: String) {
        if (m == mode) return
        mode = m; seq++; loading = false
        if (m == "browse") letter = ""
        NativePhoneHomePlugin.instance?.hideRows()
        closeSheet()
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        root = null; header = null; grid = null; sortPill = null; countText = null; strip = null
        while (cards.length() > 0) cards.remove(0)
        total = 0; base = 0
        build(a)
        loadMode(a)
    }

    private fun loadMode(a: Activity) {
        when (mode) {
            "browse" -> load(true)
            "home" -> loadRecommended(a)
            else -> loadTab(a)
        }
    }

    /** Recommended: the library's hub rows, drawn by the Home rows view under this header. */
    private fun loadRecommended(a: Activity) {
        val mine = seq
        Thread {
            try {
                val home = NativeItemExtras.routes(a.applicationContext).handle("/api/media-player/libraries/" + java.net.URLEncoder.encode(key, "UTF-8") + "/home", "GET", "", JSONObject(), setOf("all")) ?: throw Exception("no answer")
                val json = NativeBoot.homeRows(a.applicationContext, home, true)
                a.runOnUiThread {
                    if (mine != seq || !isOpen || mode != "home") return@runOnUiThread
                    val h = header ?: return@runOnUiThread
                    val plugin = NativePhoneHomePlugin.instance ?: return@runOnUiThread
                    val top = PhoneChrome.barHeight(a) + h.height
                    plugin.showRowsJson(json, top)
                    plugin.raiseRows()
                    h.post { PhoneChrome.bringBarToFront() }
                }
            } catch (e: Exception) { android.util.Log.w("PhoneLibrary", "recommended failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** Collections / Studios: a poster grid of them; a card opens its titles. */
    private fun loadTab(a: Activity) {
        val mine = seq
        val which = mode
        Thread {
            try {
                val data = NativeItemExtras.routes(a.applicationContext).handle("/api/media-player/libraries/" + java.net.URLEncoder.encode(key, "UTF-8") + "/" + which, "GET", "", JSONObject(), setOf("all")) ?: throw Exception("no answer")
                val items = ArrayList<JSONObject>()
                if (which == "collections") items.addAll(com.servermanagerportal.mediaplayer.data.Js.list(data.opt("items")))
                else {
                    val meta = HashMap<String, JSONObject>()
                    for (group in listOf("networks", "studios")) for (e in com.servermanagerportal.mediaplayer.data.Js.list(data.opt(group))) {
                        val k = com.servermanagerportal.mediaplayer.data.Js.str(e.opt("key")); if (k.isEmpty()) continue
                        meta[k] = e
                        val img = com.servermanagerportal.mediaplayer.data.Js.str(e.opt("thumb")).ifEmpty { com.servermanagerportal.mediaplayer.data.Js.str(e.opt("art")) }
                        items.add(JSONObject().put("ratingKey", k).put("title", com.servermanagerportal.mediaplayer.data.Js.str(e.opt("title"))).put("type", "collection").put("canPlay", false).put("thumb", if (img.isEmpty()) JSONObject.NULL else img))
                    }
                    studioMeta = meta
                }
                val got = com.servermanagerportal.mediaplayer.data.BrowseCards.cards(items, false, com.servermanagerportal.mediaplayer.data.BrowseCards.watchlistCaptions(false))
                a.runOnUiThread {
                    if (mine != seq || !isOpen || mode != which) return@runOnUiThread
                    while (cards.length() > 0) cards.remove(0)
                    for (i in 0 until got.length()) cards.put(got.get(i))
                    total = got.length(); square = false; base = 0
                    bind(true)
                }
            } catch (e: Exception) { android.util.Log.w("PhoneLibrary", "tab $which failed: ${SpLog.msg(e)}") }
        }.start()
    }

    fun close(restoreHome: Boolean = false) {
        if (!isOpen && root == null) return
        isOpen = false; seq++
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        closeSheet()
        root = null; header = null; grid = null; sortPill = null; countText = null; strip = null
        NativePhoneHomePlugin.instance?.hideRows()
        val a = activity
        if (restoreHome && a != null && !PhoneChrome.restoreHome(a)) NativeBoot.showHome(a)
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        if (sheet != null) { sheetBack(); return true }
        val a = activity
        close(true)
        PhoneChrome.active = "Home"
        a?.let { }
        return true
    }

    private fun pill(a: Activity, text: String, selected: Boolean, onTap: () -> Unit): TextView {
        val v = TextView(a)
        v.text = text
        v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        v.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        v.setTextColor(if (selected) ACCENT else MUTED)
        v.setPadding(dp(a, 16f), dp(a, 8f), dp(a, 16f), dp(a, 8f))
        val bg = GradientDrawable()
        bg.cornerRadius = dp(a, 40f).toFloat()
        bg.setColor(if (selected) 0x26F7C600 else 0x0DFFFFFF)
        bg.setStroke(Math.max(1, dp(a, 1f)), if (selected) 0x80F7C600.toInt() else BORDER)
        v.background = bg
        v.setOnClickListener { onTap() }
        return v
    }

    /** Lays its children out left to right, wrapping to a new line (the page's flex-wrap), with a gap. */
    private class Wrap(context: Context, private val gap: Int) : ViewGroup(context) {
        override fun onMeasure(w: Int, h: Int) {
            val maxW = MeasureSpec.getSize(w)
            var x = 0; var y = 0; var lineH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                c.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
                if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += lineH + gap; lineH = 0 }
                x += c.measuredWidth + gap; lineH = Math.max(lineH, c.measuredHeight)
            }
            setMeasuredDimension(maxW, y + lineH)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val maxW = r - l
            var x = 0; var y = 0; var lineH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (x > 0 && x + c.measuredWidth > maxW) { x = 0; y += lineH + gap; lineH = 0 }
                c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                x += c.measuredWidth + gap; lineH = Math.max(lineH, c.measuredHeight)
            }
        }
    }

    private fun build(a: Activity) {
        val parent = NativePhoneHomePlugin.parentFor(a)
        val r = FrameLayout(a)
        r.setBackgroundColor(0xFF07080C.toInt())
        r.isClickable = true
        val h = LinearLayout(a)
        h.orientation = LinearLayout.VERTICAL
        h.setPadding(dp(a, 16f), dp(a, 16f), dp(a, 16f), dp(a, 8f))
        // Back
        val back = LinearLayout(a)
        back.orientation = LinearLayout.HORIZONTAL; back.gravity = Gravity.CENTER_VERTICAL
        val arrow = NativePathIcon(a, 24f, 24f)
        arrow.path("m12 19-7-7 7-7", 0, MUTED, 2f).path("M19 12H5", 0, MUTED, 2f)
        back.addView(arrow, LinearLayout.LayoutParams(dp(a, 16f), dp(a, 16f)))
        val bt = TextView(a)
        bt.text = t("back"); bt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); bt.setTextColor(MUTED); bt.typeface = Typeface.create("sans-serif", Typeface.BOLD)
        val btl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); btl.leftMargin = dp(a, 8f)
        back.addView(bt, btl)
        back.setOnClickListener { handleBack() }
        h.addView(back, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        // Title
        val tt = TextView(a)
        tt.text = title; tt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); tt.setTextColor(0xFFF0F6FC.toInt()); tt.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL)
        tt.letterSpacing = -0.025f
        val tl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); tl.topMargin = dp(a, 8f)
        h.addView(tt, tl)
        // Tabs
        val tabs = Wrap(a, dp(a, 8f))
        listOf("libraryHome" to "home", "browse" to "browse", "collections" to "collections", "studios" to "studios").forEach { (id, m) ->
            tabs.addView(pill(a, t(id), m == mode) { setMode(a, m) })
        }
        val tbl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); tbl.topMargin = dp(a, 20f)
        h.addView(tabs, tbl)
        // Toolbar: sort, Filters, count
        val bar = Wrap(a, dp(a, 8f))
        val sp = pill(a, sortLabel(sort) + "  ▾", false) { pickSort(a) }
        sp.setTextColor(0xFFC9D1D9.toInt()); sp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        sortPill = sp
        bar.addView(sp)
        val fp = pill(a, t("filters"), false) { openFilters(a) }
        fp.setTextColor(0xFFC9D1D9.toInt()); fp.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        bar.addView(fp)
        val ct = TextView(a)
        ct.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); ct.setTextColor(MUTED); ct.setPadding(dp(a, 4f), dp(a, 8f), 0, dp(a, 8f))
        countText = ct
        bar.addView(ct)
        val bl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); bl.topMargin = dp(a, 20f)
        if (mode == "browse") h.addView(bar, bl)
        r.addView(h, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).also { it.topMargin = PhoneChrome.barHeight(a) })
        val g = NativePhoneGridView(a, NativeHomeImages(a.applicationContext), object : NativePhoneGridView.Listener {
            override fun onOpen(k: String) { openTitle(k) }
            override fun onLongPress(k: String) {}
            override fun onNearEnd() { load(false) }
            override fun onScrollOffset(px: Int) { header?.translationY = -px.toFloat() }
        })
        grid = g; header = h; root = r
        parent.addView(r, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // the grid sits below the header; it can slide up over it (to just under the bar) as it scrolls
        h.post {
            val top = PhoneChrome.barHeight(a) + h.height
            val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, r.height - top + h.height, Gravity.TOP)
            lp.topMargin = top
            lp.rightMargin = dp(a, 22f)
            g.layoutParams = lp
            g.setCollapse(h.height)
            if (mode != "home") r.addView(g)
            // the header can still grow once its tab pills have wrapped: the grid follows its real height
            h.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob ->
                if (b - t != ob - ot) {
                    val top2 = PhoneChrome.barHeight(a) + h.height
                    (g.layoutParams as? FrameLayout.LayoutParams)?.let { lp2 -> lp2.topMargin = top2; lp2.height = r.height - top2 + h.height; g.layoutParams = lp2 }
                    g.setCollapse(h.height)
                }
            }
            if (mode == "browse") buildStrip(a, r)
            PhoneChrome.bringBarToFront()
            if (cards.length() > 0) bind(true)
        }
        PhoneChrome.bringBarToFront()
    }

    private fun bind(reset: Boolean) {
        val g = grid ?: return
        try { g.bind(JSONObject().put("square", square).put("items", cards).toString(), reset) } catch (_: Throwable) { }
        if (mode == "browse") countText?.text = if (total > 0) t("itemCount").replace("{count}", String.format("%,d", total)) else ""
    }

    private fun load(reset: Boolean) {
        val a = activity ?: return
        if (mode != "browse") return
        if (loading) return
        if (!reset && base + cards.length() >= total) return
        loading = true
        val mine = seq
        Thread {
            try {
                val c = a.applicationContext
                val state = MirroredPlexState(CapacitorPrefs(c))
                val screen = LibraryScreen(LibraryBrowse(PlexClient(state, HttpUrlTransport()), state)::browse, NativeSettings(CapacitorPrefs(c))::player)
                val st = (LibraryStates.get(key) ?: JSONObject().put("media", JSONObject())).put("sort", sort)
                val query = HashMap(LibraryQueryState.query(st, letter))
                query["start"] = (if (reset) 0 else base + cards.length()).toString(); query["size"] = WINDOW.toString()
                val page = screen.page(key, query)
                if (mine != seq || !isOpen) return@Thread
                val got = page.optJSONArray("cards") ?: JSONArray()
                a.runOnUiThread {
                    if (mine != seq || !isOpen) return@runOnUiThread
                    if (reset) { while (cards.length() > 0) cards.remove(0); base = page.optInt("offset") }
                    for (i in 0 until got.length()) cards.put(got.get(i))
                    total = page.optInt("total"); square = page.optBoolean("square", false)
                    bind(reset)
                }
            } catch (e: Exception) { android.util.Log.w("PhoneLibrary", "load failed: ${SpLog.msg(e)}") }
            finally { loading = false }
        }.start()
    }

    private fun pickSort(a: Activity) {
        val d = Dialog(a)
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(a, 8f), dp(a, 8f), dp(a, 8f), dp(a, 8f))
        val bg = GradientDrawable(); bg.setColor(0xFF0D1117.toInt()); bg.cornerRadius = dp(a, 16f).toFloat(); bg.setStroke(Math.max(1, dp(a, 1f)), BORDER)
        col.background = bg
        for (id in SORTS) {
            val row = TextView(a)
            val base = { s: String -> s.removeSuffix(":desc").removeSuffix(":asc") }
            val on = id == sort || (base(id) == base(sort) && id != "titleSort:desc" && sort != "titleSort:desc")
            row.text = sortLabel(id)
            row.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            row.setTextColor(if (id == sort || on) ACCENT else 0xFFC9D1D9.toInt())
            row.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            row.setPadding(dp(a, 16f), dp(a, 12f), dp(a, 16f), dp(a, 12f))
            row.setOnClickListener { d.dismiss(); setSort(id) }
            col.addView(row)
        }
        val sv = android.widget.ScrollView(a); sv.addView(col)
        d.setContentView(sv)
        d.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        d.window?.setLayout((a.resources.displayMetrics.widthPixels * 0.86f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        d.show()
    }

    private fun setSort(id: String) {
        if (id == sort) return
        sort = id; letter = ""
        val st = (LibraryStates.get(key) ?: JSONObject().put("media", JSONObject())).put("sort", id)
        LibraryStates.put(key, st)
        sortPill?.text = sortLabel(id) + "  ▾"
        seq++; loading = false
        updateStrip()
        load(true)
    }

    // ---- A-Z strip: the right edge, only while sorted by title; a tap or drag on it jumps to that letter ----
    private val LETTERS = listOf("All", "#") + ('A'..'Z').map { it.toString() }

    private fun buildStrip(a: Activity, r: FrameLayout) {
        val col = LinearLayout(a)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(0, dp(a, 4f), 0, dp(a, 12f))
        for (l in LETTERS) {
            val v = TextView(a)
            v.text = l; v.gravity = Gravity.CENTER
            v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, if (l == "All") 8f else 10f)
            v.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            v.setTextColor(MUTED); v.tag = l
            col.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        col.setOnTouchListener { v, ev ->
            if (ev.action == android.view.MotionEvent.ACTION_DOWN || ev.action == android.view.MotionEvent.ACTION_MOVE || ev.action == android.view.MotionEvent.ACTION_UP) {
                v.parent?.requestDisallowInterceptTouchEvent(true)
                val inner = v.height - v.paddingTop - v.paddingBottom
                val i = (((ev.y - v.paddingTop) / Math.max(1, inner)) * LETTERS.size).toInt().coerceIn(0, LETTERS.size - 1)
                if (ev.action != android.view.MotionEvent.ACTION_MOVE || LETTERS[i] != pending) {
                    pending = LETTERS[i]
                    if (ev.action == android.view.MotionEvent.ACTION_UP) pickLetter(if (pending == "All") "" else pending)
                }
            }
            true
        }
        val lp = FrameLayout.LayoutParams(dp(a, 22f), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END)
        lp.topMargin = PhoneChrome.barHeight(a) + dp(a, 8f)
        r.addView(col, lp)
        strip = col
        updateStrip()
        PhoneChrome.bringBarToFront()
    }
    private var pending = ""

    private fun titleSorted() = sort == "titleSort" || sort == "titleSort:asc"

    private fun updateStrip() {
        val col = strip ?: return
        col.visibility = if (titleSorted()) View.VISIBLE else View.GONE
        header?.let { it.setPadding(it.paddingLeft, it.paddingTop, dp(col.context, if (titleSorted()) 38f else 16f), it.paddingBottom) }
        (grid?.layoutParams as? FrameLayout.LayoutParams)?.let { it.rightMargin = if (titleSorted()) dp(col.context, 22f) else 0; grid?.layoutParams = it }
        for (i in 0 until col.childCount) {
            val v = col.getChildAt(i) as TextView
            val on = (letter.isEmpty() && v.tag == "All") || v.tag == letter
            v.setTextColor(if (on) ACCENT else MUTED)
        }
    }

    private fun pickLetter(l: String) {
        if (l == letter) return
        letter = l
        seq++; loading = false
        updateStrip()
        load(true)
    }

    // ---- Filters sheet: switches and groups, then a group's values (same rows as the web sheet) ----
    private val FACETS = listOf("genre", "resolution", "videoCodec", "audioCodec", "audioLayout", "decade", "year", "contentRating", "network", "studio", "country",
        "collection", "audioLanguage", "subtitleLanguage", "actor", "director", "writer", "producer", "label")
    private val MEDIA_FACETS = setOf("videoCodec", "audioCodec", "audioLayout")

    private fun facetLabel(g: String) = when (g) { "genre", "resolution", "decade" -> t(g); else -> t("filterBy_$g") }
    private fun facetAll(g: String) = t("all" + when (g) {
        "genre" -> "Genres"; "resolution" -> "Resolutions"; "decade" -> "Decades"; "year" -> "Years"; "contentRating" -> "ContentRatings"; "network" -> "Networks"
        "studio" -> "Studios"; "country" -> "Countries"; "collection" -> "Collections"; "audioLanguage" -> "AudioLanguages"; "subtitleLanguage" -> "SubtitleLanguages"
        "actor" -> "Actors"; "director" -> "Directors"; "writer" -> "Writers"; "producer" -> "Producers"; "label" -> "Labels"; "videoCodec" -> "VideoCodecs"
        "audioCodec" -> "AudioCodecs"; else -> "AudioLayouts" })
    private fun plural(g: String) = if (g == "country") "countries" else g + "s"
    private fun state(): JSONObject = (LibraryStates.get(key) ?: JSONObject().put("media", JSONObject())).put("sort", sort)
    private fun facetValue(st: JSONObject, g: String) = if (g in MEDIA_FACETS) st.optJSONObject("media")?.optString(g).orEmpty() else st.optString(g)
    private fun options(g: String): List<JSONObject> { val a = filterData?.optJSONArray(plural(g)) ?: return emptyList(); return (0 until a.length()).mapNotNull { a.optJSONObject(it) } }

    private fun openFilters(a: Activity) {
        if (sheet != null) return
        Thread {
            try {
                val data = filterData?.takeIf { filterDataKey == key }
                    ?: NativeItemExtras.routes(a.applicationContext).handle("/api/media-player/libraries/" + java.net.URLEncoder.encode(key, "UTF-8") + "/filters", "GET", "", JSONObject(), setOf("all"))
                    ?: throw Exception("no answer")
                filterData = data; filterDataKey = key
                a.runOnUiThread {
                    if (!isOpen || sheet != null) return@runOnUiThread
                    val sh = PhoneRowSheet(a, { id -> sheetRow(id) }, { sheetBack() }, { closeSheet() })
                    sheet = sh; sheetView = ""
                    NativePhoneHomePlugin.parentFor(a).addView(sh, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    sh.bringToFront()
                    renderSheet(false)
                    sh.open()
                }
            } catch (e: Exception) { android.util.Log.w("PhoneLibrary", "filters failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun closeSheet() { sheet?.let { (it.parent as? ViewGroup)?.removeView(it) }; sheet = null; sheetView = "" }

    private fun sheetBack() { if (sheetView.isEmpty()) closeSheet() else { sheetView = ""; renderSheet(false) } }

    private fun renderSheet(keep: Boolean) {
        val sh = sheet ?: return
        val st = state()
        val rows = ArrayList<JSONObject>()
        if (sheetView.isEmpty()) {
            val toggles = ArrayList<Triple<String, String, Boolean>>()
            toggles.add(Triple("unwatched", t("unwatched"), st.optBoolean("unwatched")))
            toggles.add(Triple("inProgress", t("inProgress"), st.optBoolean("inProgress")))
            if (libType != "artist") {
                toggles.add(Triple("hdr", t("hdr"), st.optBoolean("hdr")))
                if (libType == "movie") {
                    val m = st.optJSONObject("media")
                    toggles.add(Triple("dovi", t("dolbyVision"), m?.optString("dovi") == "1"))
                    toggles.add(Triple("hdr10plus", t("hdr10Plus"), m?.optString("hdr10plus") == "1"))
                    toggles.add(Triple("atmos", t("dolbyAtmos"), m?.optString("atmos") == "1"))
                }
                toggles.add(Triple("duplicate", t("duplicates"), st.optBoolean("duplicate")))
            }
            val groups = FACETS.filter { g -> (g !in MEDIA_FACETS || libType == "movie") && (options(g).isNotEmpty() || facetValue(st, g).isNotEmpty()) }
            val active = toggles.count { it.third } + groups.count { facetValue(st, it).isNotEmpty() }
            if (active > 0) rows.add(JSONObject().put("id", "clear").put("label", t("clearFilters")).put("clear", true))
            for ((id, label, on) in toggles) rows.add(JSONObject().put("id", "toggle:$id").put("label", label).put("on", on).put("check", true))
            for (g in groups) {
                val v = facetValue(st, g)
                val shown = if (v.isEmpty()) t("filterAllShort") else options(g).firstOrNull { it.optString("key") == v }?.optString("title")?.ifEmpty { v } ?: v
                rows.add(JSONObject().put("id", "group:$g").put("label", facetLabel(g)).put("value", shown).put("dim", v.isEmpty()).put("chev", true))
            }
            sh.bind(t("filters"), false, ACCENT, rows, keep)
        } else {
            val g = sheetView
            val v = facetValue(st, g)
            rows.add(JSONObject().put("id", "pick:").put("label", facetAll(g)).put("on", v.isEmpty()).put("check", true))
            for (o in options(g).take(500)) rows.add(JSONObject().put("id", "pick:" + o.optString("key")).put("label", o.optString("title")).put("on", o.optString("key") == v).put("check", true))
            sh.bind(facetLabel(g), true, ACCENT, rows, false)
        }
    }

    private fun sheetRow(id: String) {
        val a = activity ?: return
        when {
            id == "clear" -> { apply(JSONObject().put("kind", "clear")); closeSheet() }
            id.startsWith("toggle:") -> { apply(JSONObject().put("kind", "toggle").put("id", id.removePrefix("toggle:"))); renderSheet(true) }
            id.startsWith("group:") -> { sheetView = id.removePrefix("group:"); renderSheet(false) }
            id.startsWith("pick:") -> { apply(JSONObject().put("kind", "pick").put("id", sheetView).put("value", id.removePrefix("pick:"))); sheetView = ""; renderSheet(false) }
        }
    }

    private fun apply(action: JSONObject) {
        LibraryStates.put(key, com.servermanagerportal.mediaplayer.data.LibraryFilterLogic.apply(state(), action))
        letter = ""
        seq++; loading = false
        updateStrip()
        load(true)
    }

    private fun titleOfCard(k: String): String { for (i in 0 until cards.length()) cards.optJSONObject(i)?.let { if (it.optString("key") == k) return it.optString("title") }; return "" }

    private fun openTitle(k: String) {
        val a = activity ?: return
        if (mode == "collections") { PhoneContainer.open(a, k, null, titleOfCard(k), false, "collection", key); return }
        if (mode == "studios") {
            val m = studioMeta[k]
            val alts = m?.optJSONArray("alts") ?: JSONArray()
            PhoneContainer.open(a, k, null, titleOfCard(k), false, "studio", key, JSONObject().put("name", m?.optString("title").orEmpty()).put("type", libType).put("alts", alts).toString())
            return
        }
        PhoneContainer.openAny(a.applicationContext, a, k, null)
    }
}
