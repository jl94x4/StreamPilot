package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.ItemService
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexHeaders
import com.servermanagerportal.mediaplayer.data.PlexProfile
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** The side menu's profile row: a two-row popup (View Profile, Switch User) and the profile page over the screen (TV). */
object NativeProfile {
    private var view: NativeProfileView? = null
    private var popup = false
    private var popupAt = 0L
    private var backAt = 0L
    /** How many title pages were up when one was opened from the profile: Back down to that shows the profile again. */
    private var resumeDepth = -1
    /** The menu's highlighted row before the page opened. */
    private var before = ""

    /** The page is up and on screen (not hidden under a title page it opened). */
    val showing: Boolean get() = view?.visibility == View.VISIBLE
    fun focus() { view?.requestFocus() }
    /** The side menu pushes the page right as it opens, as it does Home's rows ([px] in 1920 design pixels). */
    fun shift(px: Float) { view?.shift(px) }
    private val ui = Handler(Looper.getMainLooper())

    private fun strings(activity: Activity): Strings {
        val locale = AppPrefs(activity.applicationContext).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        return Strings.forLocale(activity.applicationContext, locale)
    }

    fun showPopup(activity: Activity) {
        val s = strings(activity)
        val items = JSONArray()
        listOf(s.t("mediaPlayerPage.viewProfile"), s.t("mediaPlayerPage.switchUser")).forEach {
            items.put(JSONObject().put("k", "row").put("label", it).put("icon", "").put("chev", false).put("dis", false).put("sub", false).put("cur", false).put("tick", false))
        }
        popup = true; popupAt = System.currentTimeMillis()
        NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", NativeChrome.userName).put("server", "").put("logoUrl", "").put("logoData", "").put("items", items).toString())
    }

    private fun hidePopup() {
        popup = false
        NativeHomePlugin.instance?.showMenuJson(null)
    }

    /** True when the event was the popup's. */
    fun handle(event: String, rowId: String): Boolean {
        if (!popup) return false
        if (event == "menuBack" || event == "back") {
            backAt = System.currentTimeMillis(); hidePopup()
            ui.postDelayed({ NativeChrome.focusProfileRow() }, 120)
            return true
        }
        if (event != "menuPick") return false
        if (System.currentTimeMillis() - popupAt < 300) return true
        val activity = NativeHomePlugin.instance?.activity ?: return true
        hidePopup()
        if (rowId == "0") { NativeChrome.closeMenu(); open(activity) }
        else NativeChrome.openScreen("Switch User") { NativeChrome.open("Switch User") }
        return true
    }

    private fun open(activity: Activity) {
        if (view != null) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val s = strings(activity)
        val v = NativeProfileView(activity, s, object : NativeProfileView.Listener {
            override fun openMenu() = NativeChrome.openMenu()
            override fun switchUser() { dismiss(); NativeChrome.openScreen("Switch User") { NativeChrome.open("Switch User") } }
            override fun openTitle(title: PlexProfile.Title) = openOnServer(activity, title, s)
        })
        view = v
        // under the side menu, over everything else
        val menu = (0 until content.childCount).firstOrNull { content.getChildAt(it) is NativeChromeView } ?: content.childCount
        content.addView(v, menu, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        before = NativeChrome.activeTitle
        NativeChrome.setActive("Switch User")
        v.requestFocus()
        load(activity, v)
    }

    fun dismiss() {
        val v = view ?: return
        view = null; resumeDepth = -1
        (v.parent as? ViewGroup)?.removeView(v)
        NativeChrome.setActive(before)
    }

    /** The side menu just closed over the page: the same press's second report is not the page's. */
    fun menuClosed() { if (view != null) backAt = System.currentTimeMillis() }

    /** Back, from either of the two places Android reports it (both can fire for one press). */
    @JvmStatic fun backIfOpen(): Boolean {
        if (System.currentTimeMillis() - backAt < 250) return true
        if (popup) { handle("back", ""); return true }
        val v = view ?: return false
        if (v.visibility != View.VISIBLE || NativeChrome.menuOpen) return false // the menu's Back closes the menu first
        backAt = System.currentTimeMillis()
        dismiss()
        NativeChrome.restoreFocus()
        return true
    }

    /** A title page closed, leaving [depth] of them: the profile comes back if it was left from there. */
    fun resume(depth: Int) {
        val v = view ?: return
        if (depth != resumeDepth) return
        resumeDepth = -1
        backAt = System.currentTimeMillis()
        ui.postDelayed({ v.visibility = View.VISIBLE; v.requestFocus() }, 80)
    }

    private fun load(activity: Activity, v: NativeProfileView) {
        val context = activity.applicationContext
        Thread {
            val page = try {
                val state = MirroredPlexState(AppPrefs(context))
                val token = state.sessionToken().ifEmpty { state.ownerToken() }
                val headers = PlexHeaders.build(state.clientId(), token)
                val me = JSONObject(HttpUrlGet.text("https://plex.tv/api/v2/user", headers))
                val reply = JSONObject(HttpUrlGet.post("https://community.plex.tv/api", headers, JSONObject().put("query", PlexProfile.query(me.getString("uuid"))).toString()))
                val parsed = PlexProfile.parse(reply)
                val pass = me.optJSONObject("subscription")?.optBoolean("active") == true
                ui.post { if (view === v) v.show(parsed, pass) }
                // the episode stills arrive after the page is up
                // (with them, how many seasons each listed show has)
                val titles = parsed?.let { it.history + it.watchlist }.orEmpty()
                // twenty at a time: a longer list of ids comes back cut short
                val stills = HashMap<String, String>(); val seasons = HashMap<String, Int>()
                for (ids in titles.map { it.id }.distinct().chunked(20)) {
                    val more = JSONObject(HttpUrlGet.text("https://discover.provider.plex.tv/library/metadata/${ids.joinToString(",")}", headers))
                    stills.putAll(PlexProfile.stills(more)); seasons.putAll(PlexProfile.seasons(more))
                    ui.post {
                        if (view === v && parsed != null) {
                            parsed.history.forEach { t -> stills[t.id]?.let { t.picture = it } }
                            parsed.watchlist.forEach { t -> t.seasons = seasons[t.id] ?: 0 }
                            v.refreshPictures()
                        }
                    }
                }
                return@Thread
            } catch (e: Exception) { android.util.Log.w("NativeNav", "profile failed: ${SpLog.msg(e)}"); null }
            ui.post { if (view === v && page == null) v.failed() }
        }.start()
    }

    /** The title on one of this profile's servers, found by Plex's own id; a message when none has it. */
    private fun openOnServer(activity: Activity, title: PlexProfile.Title, s: Strings) {
        val context = activity.applicationContext
        val v = view ?: return
        Thread {
            var opened = false
            try {
                val state = MirroredPlexState(AppPrefs(context))
                val client = PlexClient(state, com.servermanagerportal.mediaplayer.data.HttpUrlTransport())
                for (server in state.enabledServers()) {
                    val meta = try {
                        client.pms("/library/all?guid=" + java.net.URLEncoder.encode(title.guid, "UTF-8"), server, 5000)
                            ?.optJSONObject("MediaContainer")?.optJSONArray("Metadata")?.optJSONObject(0)
                    } catch (_: Exception) { null } ?: continue
                    // an episode or a season opens its show's page, as a Home card does
                    val key = meta.optString("grandparentRatingKey").ifEmpty { if (title.type == "season") meta.optString("parentRatingKey") else meta.optString("ratingKey") }
                    if (view !== v) return@Thread
                    val depth = NativeNavigator.depth
                    opened = NativeNavigator.openFromScreen(context, key, server.id, "")
                    if (opened) ui.post { if (view === v) { resumeDepth = depth; v.visibility = View.GONE; NativeHomePlugin.instance?.focusPageNative() } }
                    break
                }
            } catch (e: Exception) { android.util.Log.w("NativeNav", "profile open failed: ${SpLog.msg(e)}") }
            if (!opened) ui.post { AppToast.show(activity, s.t("mediaPlayerPage.profileNotOnServer"), false) }
        }.start()
    }
}

private object HttpUrlGet {
    fun text(url: String, headers: Map<String, String>) = request(url, headers, null)
    fun post(url: String, headers: Map<String, String>, body: String) = request(url, headers, body)

    private fun request(url: String, headers: Map<String, String>, body: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 10_000; c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setRequestProperty("accept", "application/json")
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
