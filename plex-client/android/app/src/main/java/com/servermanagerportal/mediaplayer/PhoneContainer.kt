package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeSettings
import org.json.JSONObject

/**
 * Anything the title page does not draw that holds other titles: a playlist, a collection, an artist (albums), an album (tracks).
 * The page name over a grid of its contents; a card opens the next level (or the title page, or plays a track). Back goes one level up,
 * and off the last one it returns to whatever was underneath (the title page that opened it, or the list).
 */
object PhoneContainer {
    private class Level(val key: String, val serverId: String?, val title: String, val hint: String, val section: String, val extra: String)

    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private val levels = ArrayList<Level>()
    private var root: FrameLayout? = null
    private var fromTitle = false
    private var seq = 0
    private var baseDepth = 0

    /** Opens [key]'s contents. [title] is the name to show until the item says its own. */
    fun open(activity: Activity, key: String, serverId: String?, title: String = "", fromTitle: Boolean = false, hint: String = "", section: String = "", extra: String = "") {
        this.activity = activity
        if (!isOpen) { this.fromTitle = fromTitle; levels.clear(); baseDepth = PhoneNavigator.depth }
        isOpen = true
        levels.add(Level(key, serverId, title, hint, section, extra))
        draw()
    }

    /** What a tap on a card of any list does: the title page, else this screen ([hint] "playlist" for a card from the Playlists list). */
    fun openAny(context: android.content.Context, activity: Activity, key: String, serverId: String?, title: String = "", hint: String = "") {
        if (hint == "playlist") { activity.runOnUiThread { open(activity, key, serverId, title, false, hint) }; return }
        Thread { if (!PhoneNavigator.open(context, key, serverId)) activity.runOnUiThread { open(activity, key, serverId, title) } }.start()
    }

    fun reload() { if (isOpen) draw() }

    private fun draw() {
        val a = activity ?: return
        val level = levels.lastOrNull() ?: return
        val mine = ++seq
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val d = a.resources.displayMetrics.density
        val r = FrameLayout(a)
        r.setBackgroundColor(NativeTheme.page); r.isClickable = true
        r.alpha = 0f
        r.animate().alpha(1f).setDuration(NativeMotion.dur(200L)).start()
        val tt = TextView(a)
        tt.text = level.title; tt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); tt.setTextColor(0xFFF0F6FC.toInt())
        tt.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL); tt.letterSpacing = -0.025f
        val top = PhoneChrome.barHeight(a)
        r.addView(tt, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).also {
            it.topMargin = top + Math.round(16 * d); it.leftMargin = Math.round(16 * d)
        })
        NativePhoneHomePlugin.parentFor(a).addView(r, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root = r
        PhoneChrome.bringBarToFront()
        Thread {
            var items: List<JSONObject> = emptyList(); var title = level.title; var note = ""; var square = false; var track: String? = null
            try {
                val c = a.applicationContext
                val routes = NativeItemExtras.routes(c)
                val q = if (level.serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(level.serverId, "UTF-8")
                val enc = java.net.URLEncoder.encode(level.key, "UTF-8").replace("+", "%20")
                val groups = setOf("all")
                val answer: JSONObject?
                if (level.hint == "studio" || level.hint == "collection") {
                    val state = com.servermanagerportal.mediaplayer.data.MirroredPlexState(AppPrefs(c))
                    val pages = com.servermanagerportal.mediaplayer.data.LibraryPages(com.servermanagerportal.mediaplayer.data.PlexClient(state, com.servermanagerportal.mediaplayer.data.HttpUrlTransport()), state)
                    if (level.hint == "collection") {
                        val r = pages.collection(level.key, mapOf("section" to level.section))
                        answer = JSONObject().put("item", r.opt("item")).put("children", r.opt("children"))
                    } else {
                        val ex = JSONObject(level.extra.ifEmpty { "{}" })
                        val alts = ex.optJSONArray("alts")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList()
                        val r = pages.studio(level.key, mapOf("name" to ex.optString("name"), "section" to level.section, "type" to ex.optString("type")), alts)
                        answer = JSONObject().put("children", r.opt("items"))
                    }
                } else if (level.hint == "playlist") {
                    answer = routes.handle("/api/media-player/playlists/$enc", "GET", "", JSONObject(), groups)
                } else {
                    val first = routes.handle("/api/media-player/item/$enc", "GET", q, JSONObject(), groups)
                    val type = first?.optJSONObject("item")?.optString("type").orEmpty()
                    answer = when {
                        type == "track" -> { track = level.key; first }
                        type == "playlist" -> routes.handle("/api/media-player/playlists/$enc", "GET", "", JSONObject(), groups)
                        first?.optJSONObject("item") == null || type == "collection" -> routes.handle("/api/media-player/collection/$enc", "GET", q, JSONObject(), groups) ?: first
                        else -> first
                    }
                }
                answer?.optJSONObject("item")?.optString("title")?.takeIf { it.isNotEmpty() && it != "Playlist" }?.let { title = it }
                items = Js.list(answer?.opt("children"))
                square = items.isNotEmpty() && items.all { BrowseCards.isMusic(it) }
                if (items.isEmpty() && track == null) note = "Nothing in here yet"
            } catch (e: Exception) { note = "Could not load this. Try again." }
            if (mine != seq || !isOpen) return@Thread
            if (track != null) {
                // a track is a leaf: it plays, and this level is dropped again
                synchronized(levels) { if (levels.isNotEmpty()) levels.removeAt(levels.size - 1) }
                a.runOnUiThread { if (levels.isEmpty()) close(false) else draw(); PhoneNavigator.playDownload(a.applicationContext, track!!, level.serverId) }
                return@Thread
            }
            a.runOnUiThread {
                if (mine != seq || !isOpen) return@runOnUiThread
                tt.text = title
                PhonePullRefresh.done()
                if (note.isNotEmpty()) {
                    val n = TextView(a)
                    n.text = note; n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f); n.setTextColor(0xFF8B949E.toInt()); n.gravity = Gravity.CENTER
                    r.addView(n, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                } else if (items.isNotEmpty() && items.all { Js.str(it.opt("type")).lowercase() == "track" }) {
                    val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    lp.topMargin = top + Math.round(16 * d) + Math.round(44 * d)
                    r.addView(trackList(a, items, level.serverId), lp)
                } else {
                    val prefs = AppPrefs(a.applicationContext)
                    val s = NativeSettings(prefs).player()
                    val cards = BrowseCards.cards(items, square, BrowseCards.watchlistCaptions(false), Js.str(s.opt("watchedTickPosition")).ifEmpty { "bottom-left" })
                    val g = NativePhoneGridView(a, NativeHomeImages(a.applicationContext), object : NativePhoneGridView.Listener {
                        override fun onOpen(k: String) { tap(k) }
                        override fun onLongPress(k: String) { activity?.let { a -> PhoneCardMenu.show(a, k, null) } }
                        override fun onNearEnd() {}
                        override fun onScrollOffset(px: Int) {}
                    })
                    val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    lp.topMargin = top + Math.round(16 * d) + Math.round(40 * d)
                    r.addView(g, lp)
                    try { g.bind(JSONObject().put("square", square).put("items", cards).toString(), true) } catch (_: Throwable) {}
                }
                PhoneChrome.bringBarToFront()
            }
        }.start()
    }

    /** An album's tracks as a list (number, title, artist and length) with a Play button on top; a row plays that track. */
    private fun trackList(a: Activity, items: List<JSONObject>, serverId: String?): android.view.View {
        val d = a.resources.displayMetrics.density
        val c = a.applicationContext
        val col = android.widget.LinearLayout(a); col.orientation = android.widget.LinearLayout.VERTICAL
        val p = Math.round(16 * d)
        col.setPadding(p, Math.round(4 * d), p, Math.round(32 * d))
        val keys = items.map { Js.str(it.opt("ratingKey")) }.filter { it.isNotEmpty() }
        fun play(k: String, shuffle: Boolean = false) {
            val order = if (shuffle) keys.shuffled() else keys.dropWhile { it != k }.ifEmpty { listOf(k) }
            PhoneNavigator.playQueue(c, order.first(), serverId, order)
        }
        val btn = TextView(a)
        btn.text = "\u25B6  Play"; btn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f); btn.setTextColor(0xFF111111.toInt()); btn.gravity = Gravity.CENTER
        btn.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val bg = android.graphics.drawable.GradientDrawable(); bg.setColor(NativeTheme.gold); bg.cornerRadius = 100f * d; btn.background = bg
        btn.setOnClickListener { items.firstOrNull()?.let { play(Js.str(it.opt("ratingKey"))) } }
        val shuf = TextView(a)
        shuf.text = "\u21C4  Shuffle"; shuf.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f); shuf.setTextColor(0xFFF0F6FC.toInt()); shuf.gravity = Gravity.CENTER
        shuf.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val sbg = android.graphics.drawable.GradientDrawable(); sbg.setColor(0x1AFFFFFF); sbg.setStroke(Math.max(1, Math.round(d)), 0x33FFFFFF); sbg.cornerRadius = 100f * d; shuf.background = sbg
        shuf.setOnClickListener { play(keys.firstOrNull().orEmpty(), true) }
        val bar = android.widget.LinearLayout(a); bar.orientation = android.widget.LinearLayout.HORIZONTAL
        bar.addView(btn, android.widget.LinearLayout.LayoutParams(0, Math.round(48 * d), 1f).also { it.rightMargin = Math.round(6 * d) })
        bar.addView(shuf, android.widget.LinearLayout.LayoutParams(0, Math.round(48 * d), 1f).also { it.leftMargin = Math.round(6 * d) })
        col.addView(bar, android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).also { it.bottomMargin = Math.round(8 * d) })
        items.forEachIndexed { i, t ->
            val row = android.widget.LinearLayout(a); row.orientation = android.widget.LinearLayout.HORIZONTAL; row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, Math.round(10 * d), 0, Math.round(10 * d))
            val n = TextView(a); n.text = (t.optInt("index", 0).takeIf { it > 0 } ?: (i + 1)).toString(); n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); n.setTextColor(0xFF8B949E.toInt()); n.gravity = Gravity.CENTER
            row.addView(n, android.widget.LinearLayout.LayoutParams(Math.round(32 * d), ViewGroup.LayoutParams.WRAP_CONTENT))
            val mid = android.widget.LinearLayout(a); mid.orientation = android.widget.LinearLayout.VERTICAL
            val tt = TextView(a); tt.text = Js.str(t.opt("title")); tt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f); tt.setTextColor(0xFFF0F6FC.toInt()); tt.maxLines = 1; tt.ellipsize = android.text.TextUtils.TruncateAt.END
            mid.addView(tt)
            val who = Js.str(t.opt("grandparentTitle")).ifEmpty { Js.str(t.opt("originalTitle")) }
            if (who.isNotEmpty()) { val st = TextView(a); st.text = who; st.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f); st.setTextColor(0xFF8B949E.toInt()); st.maxLines = 1; st.ellipsize = android.text.TextUtils.TruncateAt.END; mid.addView(st) }
            row.addView(mid, android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val ms = Js.number(t.opt("durationMs")).let { if (it.isNaN()) 0L else it.toLong() }
            if (ms > 0) { val dt = TextView(a); val sec = ms / 1000; dt.text = String.format("%d:%02d", sec / 60, sec % 60); dt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f); dt.setTextColor(0xFF8B949E.toInt()); row.addView(dt) }
            row.setOnClickListener { play(Js.str(t.opt("ratingKey"))) }
            col.addView(row)
        }
        val sv = android.widget.ScrollView(a); sv.addView(col); sv.isVerticalScrollBarEnabled = false; sv.tag = PhonePullRefresh.PAGE
        return sv
    }

    fun activityNow(): Activity? = activity

    private fun tap(key: String) {
        val a = activity ?: return
        val c = a.applicationContext
        val sid = levels.lastOrNull()?.serverId
        Thread {
            if (!PhoneNavigator.open(c, key, sid)) a.runOnUiThread { open(a, key, sid) }
        }.start()
    }

    fun close(restore: Boolean) {
        if (!isOpen && root == null) return
        isOpen = false; seq++
        levels.clear()
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        root = null
        if (restore && fromTitle) PhoneNavigator.resume()
        fromTitle = false
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        if (PhoneNavigator.depth > baseDepth) return false // a title page opened from here is on top: it goes first
        if (levels.size > 1) { levels.removeAt(levels.size - 1); draw(); return true }
        close(true)
        return true
    }
}
