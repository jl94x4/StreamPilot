package com.servermanagerportal.mediaplayer

import android.app.Activity
import com.servermanagerportal.mediaplayer.data.ActivityPages
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.InsightsScreen
import com.servermanagerportal.mediaplayer.data.InsightsStrings
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/** The TV Insights page with no web page (A4): history from [ActivityPages], numbers and layout from [InsightsScreen], drawn by the page container. The detail sheets are not wired yet. */
object NativeInsights {
    @Volatile var open = false
        private set

    fun open(activity: Activity) {
        open = true
        Thread {
            try {
                val c = activity.applicationContext
                val prefs = CapacitorPrefs(c)
                val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
                val words = InsightsStrings.forPage(Strings.forLocale(c, locale))
                val state = MirroredPlexState(prefs)
                val transport = HttpUrlTransport()
                val pages = ActivityPages(PlexClient(state, transport), state, transport, accountToken = { state.sessionToken().ifEmpty { state.ownerToken() } })
                fun show(items: List<JSONObject>, extras: JSONObject) {
                    if (!open) return
                    val trimmed = items.map { row -> JSONObject(row.toString()).put("img", row.optString("thumb")) }
                    val json = InsightsScreen().page(trimmed, words, locale, extras.put("accent", NativeTheme.spaced(NativeTheme.accent)))
                    NativeHomePlugin.instance?.showPageJson(json.toString(), false, 0)
                }
                show(emptyList(), JSONObject().put("state", "loading"))
                val quick = pages.insights(true)
                val q = Js.list(quick.opt("items"))
                if (q.isNotEmpty()) show(q, JSONObject().put("readingMore", true).put("incomplete", quick.optBoolean("incomplete")))
                val full = pages.insights(false)
                val f = Js.list(full.opt("items"))
                android.util.Log.i("NativeBoot", "insights items=${f.size}")
                show(f, JSONObject().put("incomplete", full.optBoolean("incomplete")))
            } catch (e: Exception) {
                android.util.Log.w("NativeBoot", "insights failed: ${SpLog.msg(e)}")
            }
        }.start()
    }

    fun close() { if (!open) return; open = false; NativeHomePlugin.instance?.hidePageNative() }

    fun handle(event: String): Boolean {
        if (!open || event != "back") return false
        close(); NativeHomePlugin.instance?.restoreHome(); NativeChrome.setActive("Home"); return true
    }
}
