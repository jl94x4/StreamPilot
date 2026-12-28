package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * The state behind the native Manage dialogs (web PlayerManageDialog): Change artwork, Edit metadata, Fix match and Play history.
 * It talks to the same `/api/media-player/item/<key>/manage/<action>` routes as the web and sends [NativeManageView] one JSON model per
 * state change; the view sends back key strings (see [onKey]).
 */
class NativeManage(
    private val context: Context,
    private val view: String,
    private val key: String,
    private val serverId: String?,
    private val item: JSONObject,
    private val title: String,
    private val logo: String,
    private val onClosed: (changed: Boolean) -> Unit,
) {
    private val strings = Strings.forLocale(context, AppPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
    private val type = item.optString("type")
    private fun t(k: String, vars: Map<String, Any?> = emptyMap()) = strings.t("mediaPlayerPage.$k", vars)
    private val plugin get() = NativeHomePlugin.instance

    @Volatile private var dirty = false
    @Volatile private var busy = false

    // artwork: one screen for a show, its seasons and their episodes (a film or collection is just itself)
    private var kind = "poster"
    private var artRows = JSONArray()
    private var artLoading = true
    private var urlText = ""
    private var urlOpen = false
    private val family = type == "show" || type == "season" || type == "episode"
    private val showKey = when (type) { "show" -> key; "season" -> item.optString("parentRatingKey"); "episode" -> item.optString("grandparentRatingKey"); else -> "" }.takeIf { it != "null" }.orEmpty()
    private var targetKey = key
    private var targetType = type
    private var openSeason = when (type) { "season" -> key; "episode" -> item.optString("parentRatingKey").takeIf { it != "null" }.orEmpty(); else -> "" }
    private var browsing = false
    @Volatile private var showItem: JSONObject? = null
    @Volatile private var seasons: List<JSONObject> = emptyList()
    private val episodeLists = java.util.concurrent.ConcurrentHashMap<String, List<JSONObject>>()
    // edit
    private var fieldType = ""
    private var original: JSONObject? = null
    // match
    private var mTitle = (if (type == "episode") item.optString("showTitle").takeIf { it.isNotEmpty() && it != "null" } ?: item.optString("title") else item.optString("title"))
    private var mYear = item.optString("year").takeIf { it.isNotEmpty() && it != "null" && it != "0" }.orEmpty()
    private var mRows = JSONArray()
    private var mLoading = false
    private var picked: JSONObject? = null
    private var confirmUnmatch = false
    // history
    private var hRows: JSONArray? = null

    private fun path(k: String, action: String) = "/api/media-player/item/" + java.net.URLEncoder.encode(k, "UTF-8").replace("+", "%20") + "/manage/" + action

    private fun call(k: String, action: String, method: String, query: String = "", body: JSONObject = JSONObject()): JSONObject? =
        NativeItemExtras.routes(context).handle(path(k, action), method, query, body.put("serverId", serverId ?: ""), setOf("all"))

    private fun toast(text: String, error: Boolean = false) = AppToast.show(plugin?.activity, text, error)
    private fun errorText(e: Exception) = e.message?.takeIf { it.isNotEmpty() && it.length < 160 } ?: t("actionError")

    private fun bg(block: () -> Unit) = Thread { try { block() } catch (e: Exception) { android.util.Log.w("NativeManage", "failed: ${SpLog.msg(e)}") } }.start()

    private val eyebrow get() = t(when (view) { "artwork" -> "manageChangeArtwork"; "edit" -> "manageEditMetadata"; "match" -> "manageFixMatch"; else -> "managePlayHistory" })

    companion object {
        /** A Manage dialog is on screen (it shares its view with the fail / confirm panels, which must not hide it). */
        @Volatile @JvmStatic var up = false
    }

    fun open() {
        up = true
        show("")
        when (view) {
            "artwork" -> { loadFamily(); loadArtwork(if (family) "t:$targetKey" else "tab:poster", landOnCurrent = true) }
            "edit" -> loadFields()
            "match" -> search()
            "history" -> loadHistory()
        }
    }

    // ---- loading -------------------------------------------------------------------------------------------------------

    private fun clean(o: JSONObject, f: String) = o.optString(f).takeIf { it != "null" }.orEmpty()

    private fun children(of: String): Pair<JSONObject?, List<JSONObject>> {
        val page = NativeItemExtras.routes(context).handle("/api/media-player/item/$of", "GET", "core=1", JSONObject().put("serverId", serverId ?: ""), setOf("all"))
        val kids = page?.optJSONArray("children") ?: JSONArray()
        return page?.optJSONObject("item") to (0 until kids.length()).mapNotNull { kids.optJSONObject(it) }
    }

    private fun loadFamily() {
        if (!family || showKey.isEmpty()) return
        bg {
            val (show, kids) = children(showKey)
            showItem = show
            seasons = kids.filter { it.optString("type") == "season" && it.optInt("index", 0) >= 0 && !Regex("^all\\s+episodes$", RegexOption.IGNORE_CASE).matches(clean(it, "title").trim()) }
            // the rail fills in without moving the remote or the pictures
            show(null)
        }
    }

    /** The pictures of the chosen target. [focus] is where the remote stays; [landOnCurrent] moves it to the picture in use once they arrive. */
    private fun loadArtwork(focus: String, landOnCurrent: Boolean = false) {
        artLoading = true; artRows = JSONArray(); show(focus)
        val want = targetKey; val k = kind
        bg {
            val rows = try { call(want, "artwork", "GET", "kind=$k")?.optJSONArray("items") ?: JSONArray() } catch (e: Exception) { toast(errorText(e), true); JSONArray() }
            if (want != targetKey || k != kind || browsing) return@bg
            artRows = rows; artLoading = false
            android.util.Log.i("NativeManage", "artwork $want kind=$k tiles=${rows.length()}")
            val current = (0 until rows.length()).map { rows.getJSONObject(it) }.firstOrNull { it.optBoolean("selected") } ?: rows.optJSONObject(0)
            show(if (landOnCurrent && current != null) "tile:" + current.optString("id") else null)
        }
    }

    private fun openEpisodes(focus: String? = null) {
        val season = openSeason
        browsing = true; urlOpen = false
        val known = episodeLists[season]
        if (known != null) { show(focus ?: known.firstOrNull()?.let { "ep:" + it.optString("ratingKey") } ?: "eps"); return }
        show("eps")
        bg {
            val list = try { children(season).second.filter { it.optString("type") == "episode" } } catch (ex: Exception) { SpLog.swallowed(ex); emptyList() }
            episodeLists[season] = list
            if (browsing && season == openSeason) show(list.firstOrNull()?.let { "ep:" + it.optString("ratingKey") } ?: "eps")
        }
    }

    private fun pickTarget(to: String, toType: String, focus: String, landOnCurrent: Boolean = false) {
        targetKey = to; targetType = toType; browsing = false; urlOpen = false; kind = "poster"
        loadArtwork(focus, landOnCurrent)
    }

    /** Back goes up one level: the address box, then an episode, then the episode list, and only then out. */
    private fun artworkBack() {
        when {
            urlOpen -> { urlOpen = false; show("addurl") }
            browsing -> pickTarget(openSeason, "season", "eps")
            targetType == "episode" && openSeason.isNotEmpty() && family -> openEpisodes("ep:$targetKey")
            else -> close()
        }
    }

    private fun loadFields() {
        bg {
            try {
                val data = call(key, "fields", "GET") ?: return@bg
                fieldType = data.optString("type"); original = data.optJSONObject("fields")
                show("")
            } catch (e: Exception) { toast(errorText(e), true) }
        }
    }

    private fun search() {
        mLoading = true; picked = null; show("")
        val ti = mTitle; val yr = mYear
        bg {
            val rows = try {
                call(key, "matches", "GET", "title=" + java.net.URLEncoder.encode(ti.trim(), "UTF-8") + "&year=" + java.net.URLEncoder.encode(yr.trim(), "UTF-8"))?.optJSONArray("items") ?: JSONArray()
            } catch (e: Exception) { toast(errorText(e), true); JSONArray() }
            mRows = rows; mLoading = false; show("")
        }
    }

    private fun loadHistory() {
        show("")
        bg {
            hRows = try { call(key, "history", "GET")?.optJSONArray("items") ?: JSONArray() } catch (e: Exception) { toast(errorText(e), true); JSONArray() }
            show("close")
        }
    }

    // ---- rendering -----------------------------------------------------------------------------------------------------

    private fun heading() = if (type == "episode") (item.optString("showTitle").takeIf { it.isNotEmpty() && it != "null" }?.let { "$it · " }.orEmpty() + title) else title

    private var lastFocus = "close"

    private fun show(focus: String?, keepScroll: Boolean = false) {
        if (focus != null) lastFocus = focus.ifEmpty { "close" }
        val name = if (view == "artwork" && family) showItem?.let { clean(it, "title") }?.takeIf { it.isNotEmpty() } ?: heading() else heading()
        val o = JSONObject().put("eyebrow", eyebrow).put("title", name).put("logo", if (type == "episode" || type == "season") "" else logo).put("focus", lastFocus)
            .put("keepScroll", keepScroll).put("keepFocus", focus == null)
        when (view) {
            "artwork" -> artwork(o)
            "edit" -> edit(o)
            "match" -> match(o)
            else -> history(o)
        }
        plugin?.showManageJson(o.toString())
    }

    private fun tab(label: String, k: String, on: Boolean) = JSONObject().put("l", label).put("k", k).put("on", on)

    private fun episodeName(r: JSONObject) = r.optInt("index", 0).let { if (it > 0) "$it. " else "" } + clean(r, "title")

    private fun seasonName(k: String) = seasons.firstOrNull { it.optString("ratingKey") == k }?.let { clean(it, "title") } ?: if (k == key) title else ""

    private fun rail(): JSONArray {
        val rows = JSONArray()
        fun row(k: String, label: String, img: String, on: Boolean, child: Boolean = false) =
            rows.put(JSONObject().put("k", k).put("l", label).put("img", img).put("on", on).put("child", child))
        if (!family || showKey.isEmpty()) return rows
        row("t:$showKey", t("manageArtworkShow"), showItem?.let { clean(it, "thumb") }.orEmpty(), targetKey == showKey && !browsing)
        val list = seasons.ifEmpty { if (openSeason.isNotEmpty()) listOf(JSONObject().put("ratingKey", openSeason).put("title", seasonName(openSeason))) else emptyList() }
        list.forEach { r ->
            val k = r.optString("ratingKey")
            row("t:$k", clean(r, "title"), clean(r, "thumb"), targetKey == k && !browsing)
            if (k == openSeason) row("eps", t("manageArtworkEpisodes"), "", browsing || targetType == "episode", child = true)
        }
        return rows
    }

    private fun artwork(o: JSONObject) {
        val art = JSONObject().put("rail", rail())
        o.put("art", art)
        if (browsing) {
            val list = episodeLists[openSeason]
            val tiles = JSONArray()
            list.orEmpty().forEach { r -> tiles.put(JSONObject().put("k", "ep:" + r.optString("ratingKey")).put("img", clean(r, "thumb")).put("label", episodeName(r))) }
            art.put("head", listOf(seasonName(openSeason), t("manageArtworkEpisodes")).filter { it.isNotEmpty() }.joinToString(" · "))
                .put("ratio", "ep").put("tiles", tiles).put("empty", if (list == null) t("loading") else t("manageNoArtwork"))
            return
        }
        val episode = targetType == "episode"
        val head = when {
            !family -> ""
            episode -> episodeLists[openSeason]?.firstOrNull { it.optString("ratingKey") == targetKey }?.let { episodeName(it) } ?: title
            targetKey == showKey -> t("manageArtworkShow")
            else -> seasonName(targetKey)
        }
        val kinds = if (episode) listOf("poster") else listOf("poster", "art", "logo")
        val kindTabs = JSONArray()
        kinds.forEach { id -> kindTabs.put(tab(if (episode) t("manageArtworkEpisode") else t(kindLabel(id)), "tab:$id", kind == id)) }
        val sorted = ArrayList<JSONObject>()
        if (!artLoading) for (i in 0 until artRows.length()) sorted.add(artRows.getJSONObject(i))
        sorted.sortByDescending { if (it.optBoolean("selected")) 1 else 0 }
        val tiles = JSONArray()
        sorted.forEach { r -> tiles.put(JSONObject().put("k", "tile:" + r.optString("id")).put("img", r.optString("thumb")).put("full", r.optString("full")).put("sel", r.optBoolean("selected"))) }
        art.put("head", head).put("kinds", kindTabs)
            .put("ratio", if (episode) "art" else when (kind) { "poster" -> "poster"; "logo" -> "logo"; else -> "art" })
            .put("tiles", tiles).put("empty", if (artLoading) t("loading") else t("manageNoArtwork")).put("current", t("manageArtworkCurrent"))
        if (!artLoading) art.put("add", t("manageArtworkFromUrl"))
        if (urlOpen) art.put("url", JSONObject().put("v", urlText).put("hint", t("manageArtworkUrl")).put("btn", t("manageArtworkAddUrl")).put("dis", busy))
    }

    private fun kindLabel(id: String) = when (id) { "poster" -> "manageArtworkPoster"; "art" -> "manageArtworkBackground"; else -> "manageArtworkLogo" }

    private val fieldRows = listOf(
        Triple("title", "manageFieldTitle", null), Triple("titleSort", "manageFieldSortTitle", listOf("movie", "show", "episode", "season")),
        Triple("originallyAvailableAt", "manageFieldReleased", listOf("movie", "show", "episode", "season")), Triple("tagline", "manageFieldTagline", listOf("movie", "show")),
        Triple("studio", "manageFieldStudio", listOf("movie", "show")), Triple("contentRating", "manageFieldRating", listOf("movie", "show", "episode")), Triple("summary", "manageFieldSummary", null),
    )

    private fun edit(o: JSONObject) {
        val orig = original
        if (orig == null) { o.put("body", JSONObject().put("t", "msg").put("text", t("loading"))); return }
        val fields = JSONArray()
        fieldRows.filter { it.third == null || fieldType in it.third!! }.forEach { (k, label, _) ->
            fields.put(JSONObject().put("k", k).put("l", t(label)).put("v", orig.optString(k)).put("area", k == "summary").put("full", k == "summary" || k == "title")
                .put("hint", if (k == "originallyAvailableAt") "YYYY-MM-DD" else ""))
        }
        o.put("body", JSONObject().put("t", "form").put("fields", fields).put("note", t("manageLockNote")))
        o.put("bar", JSONObject().put("buttons", JSONArray().put(JSONObject().put("l", t("manageSave")).put("k", "save").put("p", true).put("dis", busy)).put(JSONObject().put("l", t("manageCancel")).put("k", "cancel"))))
    }

    private fun matchName(r: JSONObject) = r.optString("name") + r.optString("year").takeIf { it.isNotEmpty() && it != "null" }?.let { " ($it)" }.orEmpty()

    private fun match(o: JSONObject) {
        val rows = JSONArray()
        for (i in 0 until mRows.length()) {
            val r = mRows.getJSONObject(i)
            rows.put(JSONObject().put("k", "m:" + r.optString("guid")).put("img", r.optString("thumb")).put("name", matchName(r)).put("summary", r.optString("summary")).put("score", Math.round(r.optDouble("score", 0.0)).toInt()).put("sel", picked?.optString("guid") == r.optString("guid")))
        }
        o.put("body", JSONObject().put("t", "match").put("title", mTitle).put("year", mYear).put("titleHint", t("manageFieldTitle")).put("yearHint", t("manageFieldYear")).put("btn", t("manageSearch"))
            .put("loading", mLoading).put("loadingText", t("loading")).put("empty", t("manageNoMatches")).put("rows", rows))
        val p = picked
        val buttons = JSONArray()
        val bar = JSONObject()
        if (p != null) {
            bar.put("text", t("manageMatchConfirm", mapOf("name" to matchName(p))))
            buttons.put(JSONObject().put("l", t("manageApplyMatch")).put("k", "apply").put("p", true).put("dis", busy)).put(JSONObject().put("l", t("manageCancel")).put("k", "cancel-pick"))
        } else if (confirmUnmatch) {
            bar.put("text", t("manageUnmatchConfirm"))
            buttons.put(JSONObject().put("l", t("manageUnmatch")).put("k", "unmatch").put("p", true).put("dis", busy)).put(JSONObject().put("l", t("manageCancel")).put("k", "cancel-unmatch"))
        } else buttons.put(JSONObject().put("l", t("manageUnmatch")).put("k", "unmatch-ask"))
        o.put("bar", bar.put("buttons", buttons))
    }

    private fun history(o: JSONObject) {
        val rows = JSONArray()
        val list = hRows
        if (list == null) { o.put("body", JSONObject().put("t", "msg").put("text", t("loading"))); return }
        val df = DateFormat.getDateInstance(DateFormat.MEDIUM); val tf = DateFormat.getTimeInstance(DateFormat.SHORT)
        for (i in 0 until list.length()) {
            val r = list.getJSONObject(i)
            val at = r.optLong("viewedAt", 0L)
            rows.put(JSONObject().put("title", r.optString("title")).put("user", r.optString("user")).put("sub", listOf(r.optString("user"), r.optString("device")).filter { it.isNotEmpty() }.joinToString(" · "))
                .put("date", if (at > 0) df.format(Date(at)) else "").put("time", if (at > 0) tf.format(Date(at)) else ""))
        }
        o.put("body", JSONObject().put("t", "history").put("rows", rows).put("empty", t("manageNoHistory")))
    }

    // ---- keys ----------------------------------------------------------------------------------------------------------

    fun onKey(k: String) {
        when {
            k == "close" || k == "cancel" -> close()
            k == "backkey" -> if (view == "artwork") artworkBack() else close()
            k.startsWith("tab:") -> { kind = k.removePrefix("tab:"); urlOpen = false; loadArtwork(k) }
            k.startsWith("t:") -> {
                val to = k.removePrefix("t:")
                if (to != showKey) openSeason = to
                pickTarget(to, if (to == showKey) "show" else "season", k)
            }
            k == "eps" -> openEpisodes()
            k == "addurl" -> { urlOpen = true; show("url") }
            k == "back" -> artworkBack()
            k.startsWith("tile:") -> choose(JSONObject().put("id", k.removePrefix("tile:")), k)
            k.startsWith("url:") -> k.removePrefix("url:").trim().takeIf { it.isNotEmpty() }?.let { urlText = it; choose(JSONObject().put("url", it), null) }
            k.startsWith("ep:") -> pickTarget(k.removePrefix("ep:"), "episode", "tab:poster", landOnCurrent = true)
            k.startsWith("save:") -> save(JSONObject(k.removePrefix("save:")))
            k.startsWith("search:") -> { val v = JSONObject(k.removePrefix("search:")); mTitle = v.optString("title"); mYear = v.optString("year"); search() }
            k.startsWith("m:") -> { val g = k.removePrefix("m:"); for (i in 0 until mRows.length()) if (mRows.getJSONObject(i).optString("guid") == g) picked = mRows.getJSONObject(i); confirmUnmatch = false; show("apply") }
            k == "cancel-pick" -> { val g = picked?.optString("guid").orEmpty(); picked = null; show("m:$g") }
            k == "unmatch-ask" -> { confirmUnmatch = true; show("unmatch") }
            k == "cancel-unmatch" -> { confirmUnmatch = false; show("unmatch-ask") }
            k == "apply" -> apply()
            k == "unmatch" -> unmatch()
        }
    }

    private fun close() {
        up = false
        NativeHomePlugin.instance?.showManageJson(null)
        onClosed(dirty)
    }

    private fun choose(choice: JSONObject, focus: String?) {
        if (busy) return
        busy = true
        val want = targetKey; val k = kind
        bg {
            var applied = false
            try {
                choice.put("kind", k)
                call(want, "artwork", "POST", "", choice)
                dirty = true
                applied = true
                NativeBoot.artworkChanged(context, want, serverId)
                toast(t("manageArtworkApplied"))
                urlText = ""; urlOpen = false
            } catch (e: Exception) { toast(errorText(e), true) }
            busy = false
            // the chosen picture becomes the one in use and keeps the remote; a failed address stays in its box
            if (applied && want == targetKey && k == kind && !browsing) loadArtwork(focus ?: "tab:$k", landOnCurrent = true) else show(null)
        }
    }

    private fun save(values: JSONObject) {
        val orig = original ?: return
        if (busy) return
        val changed = JSONObject()
        for (name in values.keys()) if (values.optString(name) != orig.optString(name)) changed.put(name, values.optString(name))
        val date = changed.optString("originallyAvailableAt")
        if (changed.has("originallyAvailableAt") && !Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) { toast(t("manageDateFormat"), true); return }
        if (changed.length() == 0) { close(); return }
        busy = true
        bg {
            try {
                call(key, "fields", "PUT", "", JSONObject().put("fields", changed))
                dirty = true
                toast(t("manageSaved"))
                busy = false
                close()
            } catch (e: Exception) { busy = false; toast(errorText(e), true) }
        }
    }

    private fun apply() {
        val p = picked ?: return
        if (busy) return
        busy = true
        bg {
            try {
                call(key, "match", "PUT", "", JSONObject().put("guid", p.optString("guid")).put("name", p.optString("name")).put("year", p.optString("year")))
                dirty = true
                toast(t("manageMatchApplied"))
                busy = false
                close()
            } catch (e: Exception) { busy = false; toast(errorText(e), true) }
        }
    }

    private fun unmatch() {
        if (busy) return
        busy = true
        bg {
            try {
                call(key, "unmatch", "PUT")
                dirty = true
                toast(t("manageUnmatched"))
                busy = false
                close()
            } catch (e: Exception) { busy = false; toast(errorText(e), true) }
        }
    }
}
