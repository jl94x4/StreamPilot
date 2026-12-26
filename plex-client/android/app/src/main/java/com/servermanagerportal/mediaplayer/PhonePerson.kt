package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.ItemImages
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PersonScreen
import com.servermanagerportal.mediaplayer.data.PersonStrings
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * A person's page on the phone (from a cast card on a title page): photo, biography and the titles of theirs on this server, laid out by
 * [PersonScreen] on the shared page container. The title page underneath is only hidden while this is up; Back puts it back. A title card
 * on the page opens that title (the person page closes first).
 */
object PhonePerson {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var backdrop: View? = null
    private var previous: NativeHomePlugin.Interceptor? = null
    private var id = ""
    private var name = ""
    private var thumb = ""
    private var expanded = false
    private var tab = "about"
    private var res = ""
    private var focusKey = ""
    private var bundleCache: JSONObject? = null
    private var seq = 0

    fun open(activity: Activity, id: String, name: String, thumb: String) {
        closeQuiet()
        this.activity = activity; this.id = id; this.name = name; this.thumb = thumb; expanded = false
        tab = "about"; res = ""; focusKey = ""; bundleCache = null
        isOpen = true
        val parent = NativePhoneHomePlugin.parentFor(activity)
        val bd = View(activity); bd.setBackgroundColor(NativeTheme.page); bd.isClickable = true
        parent.addView(bd, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        backdrop = bd
        previous = NativeHomePlugin.interceptor
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key -> handle(event, key) }
        shell(activity)
        load()
    }

    /** The page at once, from what the card already knows (the name and the photo); the biography and the titles fill in when they arrive. */
    private fun shell(a: Activity) {
        try {
            val c = a.applicationContext
            val prefs = AppPrefs(c)
            val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
            val strings = Strings.forLocale(c, locale)
            val accent = NativeSettings(prefs).player().optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }
            val dm = c.resources.displayMetrics
            val extras = JSONObject().put("phone", true).put("vw", dm.widthPixels / dm.density / 2.0).put("photo", thumb).put("backdrop", "").put("accent", accent).put("name", name)
                .put("initials", name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { p -> p.mapIndexed { i, w -> if (i == 0 || i == p.size - 1) w.take(1).uppercase() else "" }.joinToString("") })
                .put("railTitle", "").put("railCount", "").put("rail", JSONArray()).put("backLabel", strings.t("mediaPlayerPage.back")).put("loading", true)
            val json = PersonScreen().page(name, null, emptyList(), emptyList(), PersonStrings.forPage(strings, name).toMutableMap().also { it["noBiography"] = ""; it["emptyPerson"] = "" }, locale, false, false, extras).toString()
            NativeHomePlugin.instance?.showPageJson(json, true, PhoneChrome.barHeight(a))
        } catch (e: Exception) { android.util.Log.w("PhonePerson", "shell failed: ${SpLog.msg(e)}") }
    }

    fun reload() = load(true)

    private fun load(refetch: Boolean = true) {
        val a = activity ?: return
        val mine = ++seq
        Thread {
            try {
                val c = a.applicationContext
                val routes = NativeItemExtras.routes(c)
                val bundle = bundleCache.takeIf { !refetch } ?: (routes.handle("/api/media-player/person/" + java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20"), "GET",
                    "name=" + java.net.URLEncoder.encode(name, "UTF-8"), JSONObject(), setOf("all")) ?: throw IllegalStateException("no person")).also { bundleCache = it }
                val prefs = AppPrefs(c)
                val settings = NativeSettings(prefs).player()
                val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
                val strings = Strings.forLocale(c, locale)
                val items = bundle.optJSONArray("items") ?: JSONArray()
                val rows = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
                val profile = bundle.optJSONObject("profile")
                val title = bundle.optJSONObject("person")?.optString("name").orEmpty().ifEmpty { name }
                val words = PersonStrings.forPage(strings, title)
                val path = if (profile == null || profile.isNull("profilePath")) "" else profile.optString("profilePath").trim()
                val photo = when {
                    path.isNotEmpty() -> if (path.startsWith("http")) path else "https://image.tmdb.org/t/p/h632" + (if (path.startsWith("/")) path else "/$path")
                    else -> ItemImages.resize(bundle.optJSONObject("person")?.takeIf { !it.isNull("thumb") }?.optString("thumb"), 600, 600, 72) ?.takeIf { it.isNotEmpty() } ?: thumb
                }
                val rail = PersonScreen.railCards(rows) { r -> ItemImages.resize(r.optString("thumb"), 220, 330, 72) ?: "" }
                val accent = settings.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }
                val dm = c.resources.displayMetrics
                val extras = JSONObject().put("phone", true).put("vw", dm.widthPixels / dm.density / 2.0).put("photo", photo).put("backdrop", "").put("accent", accent).put("name", title)
                    .put("initials", title.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.let { p -> p.mapIndexed { i, w -> if (i == 0 || i == p.size - 1) w.take(1).uppercase() else "" }.joinToString("") })
                    .put("railTitle", strings.t("mediaPlayerPage.onThisServer")).put("railCount", if (rows.isEmpty()) "" else strings.t("person.creditCount", mapOf("count" to rows.size)))
                    .put("rail", rail).put("backLabel", strings.t("mediaPlayerPage.back")).put("tab", tab).put("res", res).put("focusKey", focusKey)
                val json = PersonScreen().page(title, profile, rows, emptyList(), words, locale, expanded, false, extras).toString()
                val top = PhoneChrome.barHeight(a)
                a.runOnUiThread {
                    if (mine != seq || !isOpen) return@runOnUiThread
                    NativeHomePlugin.instance?.showPageJson(json, true, top) // the bar is left where it is: raised, it would sit over the title page that comes back
                    PhonePullRefresh.done()
                }
            } catch (e: Exception) {
                android.util.Log.w("PhonePerson", "failed: ${SpLog.msg(e)}")
                a.runOnUiThread { AppToast.show(a, "Could not load that person.", false); handleBack() }
            }
        }.start()
    }

    private fun handle(event: String, key: String): Boolean {
        if (!isOpen) return false
        if (event == "back") { handleBack(); return true }
        if (event != "railOpen") return event == "railFocus" || event == "railActivity" || event == "railLongPress"
        val a = activity ?: return true
        val k = key.removePrefix("page~")
        when {
            k == "person-back" -> handleBack()
            k == "person-bio-more" -> { expanded = !expanded; focusKey = k; load(false) }
            k == "person-tab-server" || k == "person-tab-about" -> { tab = k.removePrefix("person-tab-"); focusKey = k; load(false) }
            k.startsWith("person-res-") -> { res = k.removePrefix("person-res-").let { if (it == "all") "" else it }; focusKey = k; load(false) }
            k.startsWith("rail~") || k.startsWith("credit~") -> {
                val rk = k.substringAfter('~')
                if (rk.all { it.isDigit() } && rk.isNotEmpty()) { closeQuiet(); Thread { PhoneNavigator.open(a.applicationContext, rk, null) }.start() }
            }
        }
        return true
    }

    private fun closeQuiet() {
        if (!isOpen && backdrop == null) return
        isOpen = false; seq++
        NativeHomePlugin.interceptor = previous; previous = null
        NativeHomePlugin.instance?.hidePageNative()
        backdrop?.let { (it.parent as? ViewGroup)?.removeView(it) }
        backdrop = null
    }

    /** Back: the person page goes and the title page it came from is shown again. */
    fun handleBack(): Boolean {
        if (!isOpen) return false
        closeQuiet()
        PhoneNavigator.resume()
        return true
    }
}
