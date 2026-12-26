package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import com.servermanagerportal.mediaplayer.data.BrowseCards
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.SearchService
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Search on the phone, as the web app drew it: the search box under the top bar (the page's `searchInput`: 44 dp tall, 12 dp
 * radius, 2 dp border that turns to the accent on focus, magnifier at the left, 16 sp medium text) and the results as the phone
 * Home's poster rows underneath, one row per kind in the page's order (TV Shows, Movies, People, Artists, Albums, Songs,
 * Episodes, More). The results come from the same [SearchService] the TV search uses.
 */
object PhoneSearch {
    private val ui = Handler(Looper.getMainLooper())
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var field: FrameLayout? = null
    private var edit: EditText? = null
    private var note: TextView? = null
    private var backdrop: View? = null
    private var seq = 0
    private var setting = false
    private var strings: Strings? = null
    /** ratingKey -> the server it came from, for the cards on screen. */
    private val serverOf = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val titleOf = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val typeOf = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val ACCENT: Int get() = NativeTheme.gold
    private const val BORDER = 0xCC30363D.toInt()

    private fun dp(a: Activity, v: Float) = Math.round(v * a.resources.displayMetrics.density)

    fun open(activity: Activity) {
        this.activity = activity
        val c = activity.applicationContext
        strings = Strings.forLocale(c, AppPrefs(c).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        isOpen = true
        PhoneChrome.active = "Search"
        NativePhoneHomePlugin.instance?.hideRows()
        ensureField(activity)
        backdrop?.visibility = View.VISIBLE
        field!!.visibility = View.VISIBLE
        note?.visibility = View.GONE
        setting = true; edit!!.setText(""); setting = false
        edit!!.requestFocus()
        ui.postDelayed({
            (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
        }, 200)
    }

    fun close() {
        if (!isOpen) return
        isOpen = false; seq++
        ui.removeCallbacksAndMessages(null)
        val a = activity
        if (a != null) (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(edit?.windowToken, 0)
        edit?.clearFocus()
        backdrop?.visibility = View.GONE
        field?.visibility = View.GONE
        note?.visibility = View.GONE
        NativePhoneHomePlugin.instance?.hideRows()
    }

    /** Back leaves Search for Home (the page's behaviour). True when it was handled. */
    fun handleBack(): Boolean {
        if (!isOpen) return false
        val a = activity ?: return false
        close()
        PhoneChrome.active = "Home"
        if (!PhoneChrome.restoreHome(a)) NativeBoot.showHome(a)
        return true
    }

    private fun top(a: Activity) = PhoneChrome.barHeight(a) + dp(a, 16f)

    private fun ensureField(a: Activity) {
        if (field != null) return
        val parent = NativePhoneHomePlugin.parentFor(a)
        // the page colour under the box (the window behind the phone screens is the title page grey)
        val back = View(a)
        back.setBackgroundColor(NativeTheme.page)
        val bl = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        bl.topMargin = PhoneChrome.barHeight(a)
        parent.addView(back, 0, bl)
        backdrop = back
        val f = FrameLayout(a)
        val bg = GradientDrawable()
        bg.setColor(0xE60D1117.toInt()); bg.setCornerRadius(dp(a, 12f).toFloat()); bg.setStroke(dp(a, 2f), BORDER)
        f.background = bg
        val e = EditText(a)
        e.background = null
        e.isSingleLine = true
        e.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
        e.setTextColor(0xFFC9D1D9.toInt()); e.setHintTextColor(0x8C8B949E.toInt())
        e.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        e.gravity = Gravity.CENTER_VERTICAL
        e.setPadding(dp(a, 44f), 0, dp(a, 44f), 0)
        e.imeOptions = EditorInfo.IME_ACTION_SEARCH
        e.inputType = InputType.TYPE_CLASS_TEXT
        e.setHighlightColor(0x55FFFFFF)
        e.hint = strings?.t("mediaPlayerPage.searchPlaceholder") ?: ""
        e.setOnFocusChangeListener { _, has -> bg.setStroke(dp(a, 2f), if (has) ACCENT else BORDER) }
        e.setOnEditorActionListener { v, action, _ ->
            if (action == EditorInfo.IME_ACTION_SEARCH) { (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(v.windowToken, 0); e.clearFocus(); true } else false
        }
        e.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { if (!setting) changed(s?.toString().orEmpty()) }
        })
        f.addView(e, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val glass = NativePathIcon(a, 24f, 24f)
        glass.path("m21 21-4.34-4.34", 0, 0xFF8B949E.toInt(), 2f).path("M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16", 0, 0xFF8B949E.toInt(), 2f)
        val gl = FrameLayout.LayoutParams(dp(a, 16f), dp(a, 16f), Gravity.CENTER_VERTICAL or Gravity.START)
        gl.leftMargin = dp(a, 14f)
        f.addView(glass, gl)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a, 44f), Gravity.TOP)
        lp.leftMargin = dp(a, 16f); lp.rightMargin = dp(a, 16f); lp.topMargin = top(a)
        parent.addView(f, lp)
        val n = TextView(a)
        n.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f); n.setTextColor(0xFF8B949E.toInt()); n.gravity = Gravity.CENTER
        n.visibility = View.GONE
        val nl = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP)
        nl.topMargin = top(a) + dp(a, 44f) + dp(a, 40f)
        parent.addView(n, nl)
        field = f; edit = e; note = n
    }

    private fun changed(text: String) {
        val mine = ++seq
        ui.removeCallbacksAndMessages("search")
        val q = text.trim()
        if (q.length < 2) { note?.visibility = View.GONE; NativePhoneHomePlugin.instance?.hideRows(); return }
        ui.postAtTime({ run(q, mine) }, "search", android.os.SystemClock.uptimeMillis() + 450)
    }

    /** The words in the box are asked again. */
    fun reload() {
        val q = edit?.text?.toString()?.trim().orEmpty()
        if (q.length < 2) PhonePullRefresh.done() else run(q, ++seq)
    }

    private fun run(q: String, mine: Int) {
        val a = activity ?: return
        Thread {
            try {
                val c = a.applicationContext
                val prefs = AppPrefs(c)
                val state = MirroredPlexState(prefs)
                val excluded = { NativeSettings(prefs).player().optJSONArray("searchExcludedLibraries")?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.toSet() } ?: emptySet() }
                val found = SearchService(PlexClient(state, HttpUrlTransport()), state, excluded).search(q).opt("results")
                val results = NativeSearch.byType(Js.list(found))
                if (mine != seq || !isOpen) return@Thread
                val settings = NativeSettings(prefs).player()
                val tick = Js.str(settings.opt("watchedTickPosition")).ifEmpty { "bottom-left" }
                val s = strings
                fun t(k: String) = s?.t("mediaPlayerPage.$k").orEmpty()
                val groups = listOf(
                    Triple("show", t("searchShows"), "2/3"), Triple("movie", t("searchMovies"), "2/3"), Triple("person", t("searchPeople"), "2/3"),
                    Triple("artist", t("searchArtists"), "square"), Triple("album", t("searchAlbums"), "square"), Triple("track", t("searchSongs"), "square"),
                    Triple("episode", t("searchEpisodes"), "16/9"), Triple("more", t("searchMore"), "2/3"))
                val known = setOf("show", "movie", "person", "artist", "album", "track", "episode")
                serverOf.clear(); typeOf.clear()
                val rows = JSONArray()
                for ((id, title, aspect) in groups) {
                    val items = results.filter { (if (it.optString("type") in known) it.optString("type") else "more") == id }
                    if (items.isEmpty()) continue
                    val arr = JSONArray()
                    for (r in items) {
                        val key = r.optString("ratingKey")
                        serverOf[key] = r.optString("serverId").takeIf { it != "null" }.orEmpty(); typeOf[key] = r.optString("type"); titleOf[key] = r.optString("title")
                        val img = if (id == "person") BrowseCards.absoluteUrl(BrowseCards.resizeArtUrl(Js.str(r.opt("thumb")), 240, 240, 60)) else BrowseCards.cardImage(r, aspect == "square", aspect == "16/9")
                        val sub = when (r.optString("type")) {
                            "track" -> listOf(r.optString("showTitle"), r.optString("seasonTitle")).filter { it.isNotEmpty() && it != "null" }.joinToString(" · ")
                            "album" -> listOf(r.optString("showTitle"), r.optString("year")).filter { it.isNotEmpty() && it != "null" && it != "0" }.joinToString(" · ")
                            "person" -> ""
                            else -> listOf(r.optString("year").takeIf { it != "null" && it != "0" }.orEmpty(), qualityNote(r)).filter { it.isNotEmpty() }.joinToString(" · ")
                        }
                        arr.put(JSONObject().put("key", key).put("img", img).put("title", r.optString("title")).put("sub", sub).put("watched", r.optBoolean("watched", false)).put("tick", tick))
                    }
                    rows.put(JSONObject().put("id", "search:$id").put("title", title).put("aspect", aspect).put("round", id == "person").put("captions", true).put("items", arr))
                }
                a.runOnUiThread {
                    if (mine != seq || !isOpen) return@runOnUiThread
                    PhonePullRefresh.done()
                    if (rows.length() == 0) {
                        NativePhoneHomePlugin.instance?.hideRows()
                        note?.text = t("emptySearch"); note?.visibility = View.VISIBLE
                    } else {
                        note?.visibility = View.GONE
                        NativePhoneHomePlugin.instance?.showRowsJson(JSONObject().put("rows", rows).toString(), top(a) + dp(a, 44f) + dp(a, 10f))
                    }
                }
            } catch (e: Exception) { android.util.Log.w("PhoneSearch", "search failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** "4K · 1080p": the distinct file resolutions a hit comes in. */
    private fun qualityNote(r: JSONObject): String {
        val v = r.optJSONArray("versions") ?: return ""
        val out = LinkedHashSet<String>()
        for (i in 0 until v.length()) v.optJSONObject(i)?.optString("resolution")?.trim()?.takeIf { it.isNotEmpty() && it != "null" }?.let { out.add(it.uppercase().replace(Regex("(\\d)P$"), "$1p")) }
        return out.joinToString(" · ")
    }

    /** A tap on a result card (the Home view's `open` event). True when it was this screen's. */
    fun handleOpen(rowId: String, key: String): Boolean {
        if (!isOpen || !rowId.startsWith("search:")) return false
        val a = activity ?: return true
        val type = typeOf[key].orEmpty()
        if (type == "person") { a.runOnUiThread { PhonePerson.open(a, key, titleOf[key].orEmpty(), "") }; return true }
        (a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(edit?.windowToken, 0)
        val sid = serverOf[key]?.takeIf { it.isNotEmpty() }
        PhoneContainer.openAny(a.applicationContext, a, key, sid, titleOf[key].orEmpty(), if (type == "playlist") "playlist" else "")
        return true
    }
}
