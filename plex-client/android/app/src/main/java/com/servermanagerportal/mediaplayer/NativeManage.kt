package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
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
    private val strings = Strings.forLocale(context, CapacitorPrefs(context).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
    private val type = item.optString("type")
    private fun t(k: String, vars: Map<String, Any?> = emptyMap()) = strings.t("mediaPlayerPage.$k", vars)
    private val plugin get() = NativeHomePlugin.instance

    @Volatile private var dirty = false
    @Volatile private var busy = false

    // artwork
    private var kind = "poster"
    private var artRows = JSONArray()
    private var artLoading = true
    private var seasonTab = "season"
    private var episodes: JSONArray? = null
    private var episode: JSONObject? = null
    private var urlText = ""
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

    fun open() {
        show("")
        when (view) {
            "artwork" -> loadArtwork()
            "edit" -> loadFields()
            "match" -> search()
            "history" -> loadHistory()
        }
    }

    // ---- loading -------------------------------------------------------------------------------------------------------

    private fun artKey() = episode?.optString("ratingKey")?.takeIf { it.isNotEmpty() } ?: key
    private fun artType() = if (episode != null) "episode" else type

    private fun loadArtwork() {
        artLoading = true; artRows = JSONArray(); show("")
        val want = artKey(); val k = kind
        bg {
            val rows = try { call(want, "artwork", "GET", "kind=$k")?.optJSONArray("items") ?: JSONArray() } catch (e: Exception) { toast(errorText(e), true); JSONArray() }
            if (want != artKey() || k != kind) return@bg
            artRows = rows; artLoading = false
            android.util.Log.i("NativeManage", "artwork kind=$k tiles=${rows.length()} selected=" + (0 until rows.length()).map { rows.getJSONObject(it) }.firstOrNull { it.optBoolean("selected") }?.optString("id"))
            // Opening the screen or switching kind lands on the first picture that can be picked.
            val ordered = (0 until rows.length()).map { rows.getJSONObject(it) }.sortedByDescending { if (it.optBoolean("selected")) 1 else 0 }
            show(ordered.firstOrNull { !it.optBoolean("selected") }?.let { "tile:" + it.optString("id") } ?: "")
        }
    }

    private fun loadEpisodes() {
        if (episodes != null) { show("tab:episodes"); return }
        show("")
        bg {
            val list = JSONArray()
            try {
                val page = NativeItemExtras.routes(context).handle("/api/media-player/item/$key", "GET", "core=1", JSONObject().put("serverId", serverId ?: ""), setOf("all"))
                val kids = page?.optJSONArray("children") ?: JSONArray()
                for (i in 0 until kids.length()) kids.optJSONObject(i)?.takeIf { it.optString("type") == "episode" }?.let { list.put(it) }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
            episodes = list
            show("tab:episodes")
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

    private fun show(focus: String, keepScroll: Boolean = false) {
        val o = JSONObject().put("eyebrow", eyebrow).put("title", heading()).put("logo", if (type == "episode") "" else logo).put("focus", focus.ifEmpty { "close" }).put("keepScroll", keepScroll)
        when (view) {
            "artwork" -> artwork(o)
            "edit" -> edit(o)
            "match" -> match(o)
            else -> history(o)
        }
        plugin?.showManageJson(o.toString())
    }

    private fun tab(label: String, k: String, on: Boolean) = JSONObject().put("l", label).put("k", k).put("on", on)

    private fun artwork(o: JSONObject) {
        val ep = episode
        if (type == "season" && ep == null) {
            o.put("tabs", JSONArray().put(tab(title, "tab:season", seasonTab == "season")).put(tab(t("manageArtworkEpisodes"), "tab:episodes", seasonTab == "episodes")))
            if (seasonTab == "episodes") {
                val list = episodes
                if (list == null) { o.put("body", JSONObject().put("t", "msg").put("text", t("loading"))); return }
                val tiles = JSONArray()
                for (i in 0 until list.length()) {
                    val r = list.getJSONObject(i)
                    val idx = r.optString("index").takeIf { it.isNotEmpty() && it != "null" && it != "0" }?.let { "$it. " }.orEmpty()
                    tiles.put(JSONObject().put("k", "ep:" + r.optString("ratingKey")).put("img", r.optString("thumb").takeIf { it != "null" }.orEmpty()).put("label", idx + r.optString("title")))
                }
                o.put("body", JSONObject().put("t", "grid").put("cols", 3).put("ratio", "ep").put("tiles", tiles).put("empty", ""))
                return
            }
        }
        if (ep != null) o.put("backRow", JSONObject().put("l", t("back")).put("title", ep.optString("title")))
        val kinds = if (artType() == "episode") listOf("poster") else listOf("poster", "art", "logo")
        val kindTabs = JSONArray()
        kinds.forEach { id -> kindTabs.put(tab(if (id == "poster" && artType() == "episode") t("manageArtworkEpisode") else t(kindLabel(id)), "tab:$id", kind == id)) }
        o.put("kindTabs", kindTabs)
        val tall = kind == "poster" && artType() != "episode"
        val sorted = ArrayList<JSONObject>()
        if (!artLoading) for (i in 0 until artRows.length()) sorted.add(artRows.getJSONObject(i))
        sorted.sortByDescending { if (it.optBoolean("selected")) 1 else 0 }
        val tiles = JSONArray()
        sorted.forEach { r -> tiles.put(JSONObject().put("k", "tile:" + r.optString("id")).put("img", r.optString("thumb")).put("full", r.optString("full")).put("sel", r.optBoolean("selected"))) }
        val ratio = if (tall) "poster" else if (kind == "logo") "logo" else "art"
        o.put("body", JSONObject().put("t", "grid").put("cols", if (tall) 7 else 4).put("ratio", ratio).put("tiles", tiles).put("empty", if (artLoading) t("loading") else t("manageNoArtwork"))
            .put("url", JSONObject().put("v", urlText).put("hint", t("manageArtworkUrl")).put("btn", t("manageArtworkAddUrl")).put("dis", busy)))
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
            k == "tab:season" -> { seasonTab = "season"; show("tab:season") }
            k == "tab:episodes" -> { seasonTab = "episodes"; loadEpisodes() }
            k.startsWith("tab:") -> { kind = k.removePrefix("tab:"); loadArtwork() }
            k.startsWith("tile:") -> choose(JSONObject().put("id", k.removePrefix("tile:")))
            k.startsWith("url:") -> k.removePrefix("url:").trim().takeIf { it.isNotEmpty() }?.let { choose(JSONObject().put("url", it)) }
            k.startsWith("ep:") -> {
                val id = k.removePrefix("ep:")
                val list = episodes ?: return
                for (i in 0 until list.length()) if (list.getJSONObject(i).optString("ratingKey") == id) episode = list.getJSONObject(i)
                kind = "poster"; loadArtwork()
            }
            k == "back" -> { episode = null; kind = "poster"; seasonTab = "episodes"; show("tab:episodes") }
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
        NativeHomePlugin.instance?.showManageJson(null)
        onClosed(dirty)
    }

    private fun choose(choice: JSONObject) {
        if (busy) return
        busy = true
        val want = artKey(); val k = kind
        bg {
            try {
                choice.put("kind", k)
                call(want, "artwork", "POST", "", choice)
                dirty = true
                toast(t("manageArtworkApplied"))
                urlText = ""
            } catch (e: Exception) { toast(errorText(e), true) }
            busy = false
            loadArtwork()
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
