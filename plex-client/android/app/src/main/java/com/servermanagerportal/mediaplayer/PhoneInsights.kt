package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.ActivityPages
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.InsightsScreen
import com.servermanagerportal.mediaplayer.data.InsightsStrings
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONObject

/**
 * Insights on the phone: the same [InsightsScreen] page the TV draws (its phone layout: one column of cards, two tiles a row, narrow rails),
 * shown on the shared page container with fingers on, under the phone top bar. A poster opens the phone title page; Back (the link or the
 * system Back) returns to Home.
 */
object PhoneInsights {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var backdrop: View? = null
    private var previous: NativeHomePlugin.Interceptor? = null
    private var seq = 0

    fun reload() { val a = activity ?: return; if (isOpen) open(a) }

    fun open(activity: Activity) {
        close(false)
        this.activity = activity
        isOpen = true
        val mine = ++seq
        NativePhoneHomePlugin.instance?.hideRows()
        val parent = NativePhoneHomePlugin.parentFor(activity)
        val bd = View(activity); bd.setBackgroundColor(NativeTheme.page); bd.isClickable = true
        parent.addView(bd, 0, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        backdrop = bd
        previous = NativeHomePlugin.interceptor
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key -> handle(event, key) }
        Thread {
            try {
                val c = activity.applicationContext
                val prefs = AppPrefs(c)
                val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
                val strings = Strings.forLocale(c, locale)
                val words = InsightsStrings.forPage(strings)
                val state = MirroredPlexState(prefs)
                val transport = HttpUrlTransport()
                val pages = ActivityPages(PlexClient(state, transport), state, transport, accountToken = { state.sessionToken().ifEmpty { state.ownerToken() } })
                val dm = c.resources.displayMetrics
                val vw = dm.widthPixels / dm.density / 2.0
                val top = PhoneChrome.barHeight(activity)
                fun show(items: List<JSONObject>, extras: JSONObject) {
                    if (mine != seq || !isOpen) return
                    val trimmed = items.map { row -> JSONObject(row.toString()).put("img", row.optString("thumb")) }
                    extras.put("accent", NativeTheme.spaced(NativeTheme.accent)).put("phone", true).put("vw", vw).put("backLabel", strings.t("mediaPlayerPage.back"))
                    val json = InsightsScreen().page(trimmed, words, locale, extras)
                    activity.runOnUiThread {
                        if (mine != seq || !isOpen) return@runOnUiThread
                        NativeHomePlugin.instance?.showPageJson(json.toString(), true, top)
                        PhoneChrome.bringBarToFront()
                        if (items.isNotEmpty()) PhonePullRefresh.done()
                    }
                }
                show(emptyList(), JSONObject().put("state", "loading"))
                val quick = pages.insights(true)
                val q = Js.list(quick.opt("items"))
                if (q.isNotEmpty()) show(q, JSONObject().put("readingMore", true).put("incomplete", quick.optBoolean("incomplete")))
                val full = pages.insights(false)
                show(Js.list(full.opt("items")), JSONObject().put("incomplete", full.optBoolean("incomplete")))
            } catch (e: Exception) { android.util.Log.w("PhoneInsights", "failed: ${SpLog.msg(e)}"); PhonePullRefresh.done() }
        }.start()
    }

    private fun handle(event: String, key: String): Boolean {
        if (!isOpen) return false
        val a = activity ?: return false
        if (event == "back") { handleBack(); return true }
        if (event == "railOpen") {
            if (key == "page~insights-back") { handleBack(); return true }
            if (key == "page~retry") { open(a); return true }
            Regex("""page~rail~(\d+)""").matchEntire(key)?.let { m -> Thread { PhoneNavigator.open(a.applicationContext, m.groupValues[1], null) }.start() }
            return true
        }
        return event == "railFocus" || event == "railActivity" || event == "railLongPress"
    }

    fun close(restoreHome: Boolean) {
        if (!isOpen && backdrop == null) return
        isOpen = false; seq++
        NativeHomePlugin.interceptor = previous; previous = null
        NativeHomePlugin.instance?.hidePageNative()
        backdrop?.let { (it.parent as? ViewGroup)?.removeView(it) }
        backdrop = null
        val a = activity
        if (restoreHome && a != null && !PhoneChrome.restoreHome(a)) NativeBoot.showHome(a)
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        close(true)
        PhoneChrome.active = "Home"
        return true
    }
}
