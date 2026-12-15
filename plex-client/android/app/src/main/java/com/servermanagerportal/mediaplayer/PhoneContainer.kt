package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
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

    private fun draw() {
        val a = activity ?: return
        val level = levels.lastOrNull() ?: return
        val mine = ++seq
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        val d = a.resources.displayMetrics.density
        val r = FrameLayout(a)
        r.setBackgroundColor(0xFF07080C.toInt()); r.isClickable = true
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
                    val state = com.servermanagerportal.mediaplayer.data.MirroredPlexState(CapacitorPrefs(c))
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
                if (note.isNotEmpty()) {
                    val n = TextView(a)
                    n.text = note; n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f); n.setTextColor(0xFF8B949E.toInt()); n.gravity = Gravity.CENTER
                    r.addView(n, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                } else {
                    val prefs = CapacitorPrefs(a.applicationContext)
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
