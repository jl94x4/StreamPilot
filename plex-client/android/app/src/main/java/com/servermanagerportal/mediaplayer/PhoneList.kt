package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.servermanagerportal.mediaplayer.data.ActivityPages
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.Playlists
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/** Watchlist, Playlists and History on the phone: the page name (24 sp black) over a poster grid, or the empty / failed note. Opened from the menu. */
object PhoneList {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var root: FrameLayout? = null
    private var seq = 0
    private var kindNow = ""
    private val titles = HashMap<String, String>()

    fun open(activity: Activity, kind: String) {
        close(false)
        this.activity = activity
        kindNow = kind; titles.clear()
        isOpen = true
        val mine = ++seq
        val c = activity.applicationContext
        val prefs = AppPrefs(c)
        val strings = Strings.forLocale(c, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        val title = strings.t(when (kind) { "playlists" -> "mediaPlayerPage.playlists"; "history" -> "mediaPlayerPage.navHistory"; else -> "mediaPlayerPage.navWatchlist" })
        NativePhoneHomePlugin.instance?.hideRows()
        val r = FrameLayout(activity)
        r.setBackgroundColor(NativeTheme.page)
        r.isClickable = true
        val d = activity.resources.displayMetrics.density
        val tt = TextView(activity)
        tt.text = title; tt.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f); tt.setTextColor(0xFFF0F6FC.toInt())
        tt.typeface = Typeface.create("sans-serif-black", Typeface.NORMAL); tt.letterSpacing = -0.025f
        val top = PhoneChrome.barHeight(activity)
        r.addView(tt, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).also {
            it.topMargin = top + Math.round(16 * d); it.leftMargin = Math.round(16 * d)
        })
        NativePhoneHomePlugin.parentFor(activity).addView(r, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root = r
        PhoneChrome.bringBarToFront()
        Thread {
            var cards = JSONArray(); var note = ""
            try {
                val state = MirroredPlexState(prefs)
                val transport = HttpUrlTransport()
                val token = { state.sessionToken().ifEmpty { state.ownerToken() } }
                val data = when (kind) {
                    "playlists" -> Playlists(PlexClient(state, transport), state).list()
                    "history" -> ActivityPages(PlexClient(state, transport), state, transport, accountToken = token).history()
                    else -> ActivityPages(PlexClient(state, transport), state, transport, accountToken = token).watchlist()
                }
                val s = NativeSettings(prefs).player()
                cards = BrowseCards.cards(Js.list(data.opt("items")), false,
                    if (kind == "history") BrowseCards.historyCaptions() else BrowseCards.watchlistCaptions(if (kind == "watchlist") s.optBoolean("showNewSeasonBadge", false) else false),
                    Js.str(s.opt("watchedTickPosition")).ifEmpty { "bottom-left" })
                for (i in 0 until cards.length()) cards.optJSONObject(i)?.let { titles[it.optString("key")] = it.optString("title") }
                if (cards.length() == 0) note = when (kind) { "playlists" -> "No playlists yet"; "history" -> "Nothing watched yet"; else -> strings.t("mediaPlayerPage.watchlistEmpty") }
            } catch (e: Exception) { note = strings.t("mediaPlayerPage.offlineRetry") }
            if (mine != seq || !isOpen) return@Thread
            activity.runOnUiThread {
                if (mine != seq || !isOpen) return@runOnUiThread
                val h = Math.round(56 * d) + Math.round(16 * d) + (tt.height.takeIf { it > 0 } ?: Math.round(34 * d))
                if (note.isNotEmpty()) {
                    val n = TextView(activity)
                    n.text = note; n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f); n.setTextColor(0xFF8B949E.toInt()); n.gravity = Gravity.CENTER
                    r.addView(n, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                } else {
                    val g = NativePhoneGridView(activity, NativeHomeImages(activity.applicationContext), object : NativePhoneGridView.Listener {
                        override fun onOpen(k: String) { openTitle(k) }
                        override fun onLongPress(k: String) { activity?.let { a -> PhoneCardMenu.show(a, k, null) } }
                        override fun onNearEnd() {}
                        override fun onScrollOffset(px: Int) {}
                    })
                    val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    lp.topMargin = top + Math.round(16 * d) + Math.round(40 * d)
                    r.addView(g, lp)
                    try { g.bind(JSONObject().put("square", false).put("items", cards).toString(), true) } catch (_: Throwable) {}
                }
                PhoneChrome.bringBarToFront()
            }
        }.start()
    }

    fun close(restoreHome: Boolean) {
        if (!isOpen && root == null) return
        isOpen = false; seq++
        root?.let { (it.parent as? ViewGroup)?.removeView(it) }
        root = null
        val a = activity
        if (restoreHome && a != null && !PhoneChrome.restoreHome(a)) NativeBoot.showHome(a)
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        close(true)
        PhoneChrome.active = "Home"
        return true
    }

    fun reload() { val a = activity ?: return; if (isOpen) open(a, kindNow) }

    private fun openTitle(k: String) {
        val a = activity ?: return
        PhoneContainer.openAny(a.applicationContext, a, k, null, titles[k].orEmpty(), if (kindNow == "playlists") "playlist" else "")
    }
}
