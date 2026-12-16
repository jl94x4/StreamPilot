package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.DownloadsScreen
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.ScreenStrings
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONObject

/**
 * Downloads on the phone: the files saved on this device, drawn by [DownloadsScreen] (shows by season, movies, the TV Shows / Movies tabs)
 * on the shared page container under the phone bar. Play opens the saved file in the player; Remove deletes it from the device.
 * Nothing here starts a download (the title page's Download button does); a row still in progress shows its percent.
 */
object PhoneDownloads {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var backdrop: View? = null
    private var previous: NativeHomePlugin.Interceptor? = null
    private var tab = ""
    private var openShow = ""
    private var openSeason = Int.MIN_VALUE

    fun open(activity: Activity) {
        close(false)
        this.activity = activity
        isOpen = true
        tab = ""; openShow = ""; openSeason = Int.MIN_VALUE
        NativePhoneHomePlugin.instance?.hideRows()
        val parent = NativePhoneHomePlugin.parentFor(activity)
        val bd = View(activity); bd.setBackgroundColor(NativeTheme.page); bd.isClickable = true
        parent.addView(bd, 0, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        backdrop = bd
        previous = NativeHomePlugin.interceptor
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key -> handle(event, key) }
        render()
        PhoneDownloader.repair(activity)
    }

    /** A copy changed (progress, done, failed): draw the screen again if it is the one showing. */
    fun refresh() { if (isOpen) render() }

    private fun render() {
        val a = activity ?: return
        Thread {
            try {
                val c = a.applicationContext
                val locale = CapacitorPrefs(c).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
                val words = ScreenStrings.downloads(Strings.forLocale(c, locale))
                MediaDownloader.get(c) // first use in this run marks copies cut off by the app closing as failed
                val rows = MediaDownloadsStore(c).list().map { r ->
                    if (r.optString("img").isEmpty() && r.optString("thumbPath").isNotEmpty()) r.put("img", "file://" + r.optString("thumbPath")) else r
                }
                val dm = c.resources.displayMetrics
                val extras = JSONObject().put("accent", NativeTheme.spaced(NativeTheme.accent)).put("vw", dm.widthPixels / dm.density / 2.0)
                    .put("tab", tab).put("openShow", openShow).put("openSeason", openSeason)
                val json = DownloadsScreen().page(rows, words, extras)
                val top = PhoneChrome.barHeight(a)
                a.runOnUiThread {
                    if (!isOpen) return@runOnUiThread
                    NativeHomePlugin.instance?.showPageJson(json.toString(), true, top)
                    PhoneChrome.bringBarToFront()
                }
            } catch (e: Exception) { android.util.Log.w("PhoneDownloads", "failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private fun handle(event: String, key: String): Boolean {
        if (!isOpen) return false
        if (event == "back") { handleBack(); return true }
        if (event != "railOpen") return event == "railFocus" || event == "railActivity" || event == "railLongPress"
        val a = activity ?: return true
        val id = key.removePrefix("page~")
        val arg = id.substringAfter('~', "")
        when {
            id == "dl-back" -> handleBack()
            id.startsWith("tab~") -> { tab = arg; render() }
            id.startsWith("open~") -> { openShow = arg; openSeason = Int.MIN_VALUE; render() }
            id.startsWith("season~") -> { openSeason = arg.toIntOrNull() ?: Int.MIN_VALUE; render() }
            id.startsWith("play~") -> Thread {
                val row = MediaDownloadsStore(a.applicationContext).get(arg)
                if (row != null) PhoneNavigator.playDownload(a.applicationContext, row.optString("ratingKey"), row.optJSONObject("meta")?.optString("serverId")?.takeIf { it.isNotEmpty() })
            }.start()
            id.startsWith("remove~") -> { remove { it.optString("id") == arg } }
            id.startsWith("removeshow~") -> { remove { it.optString("type") == "episode" && showOf(it) == arg } }
            id.startsWith("removeseason~") -> { val s = arg.toIntOrNull(); remove { it.optString("type") == "episode" && showOf(it) == openShow && it.optJSONObject("meta")?.optInt("seasonIndex", 0) == s } }
            id == "removeall" -> remove { it.optString("type") == "episode" && showOf(it) == openShow }
            id.startsWith("retry~") -> Thread {
                val row = MediaDownloadsStore(a.applicationContext).get(arg)
                val key = row?.optString("ratingKey").orEmpty()
                if (key.isNotEmpty()) PhoneDownloader.start(a.applicationContext, key, row?.optString("serverId")?.takeIf { it.isNotEmpty() }, arg) { m -> a.runOnUiThread { AppToast.show(a, m, false) }; refresh() }
            }.start()
        }
        return true
    }

    private fun showOf(r: JSONObject): String {
        val m = r.optJSONObject("meta") ?: JSONObject()
        return m.optString("showRatingKey").ifEmpty { m.optString("showTitle") }.ifEmpty { r.optString("title") }.ifEmpty { r.optString("ratingKey") }
    }

    private fun remove(match: (JSONObject) -> Boolean) {
        val a = activity ?: return
        Thread {
            val store = MediaDownloadsStore(a.applicationContext)
            // delete() also stops a transfer that is still running
            store.list().filter(match).forEach { MediaDownloader.get(a.applicationContext).delete(it.optString("id")) }
            if (openShow.isNotEmpty() && store.list().none { it.optString("type") == "episode" && showOf(it) == openShow }) { openShow = ""; openSeason = Int.MIN_VALUE }
            render()
        }.start()
    }

    fun close(restoreHome: Boolean) {
        if (!isOpen && backdrop == null) return
        isOpen = false
        NativeHomePlugin.interceptor = previous; previous = null
        NativeHomePlugin.instance?.hidePageNative()
        backdrop?.let { (it.parent as? ViewGroup)?.removeView(it) }
        backdrop = null
        val a = activity
        if (restoreHome && a != null && !PhoneChrome.restoreHome(a)) NativeBoot.showHome(a)
    }

    fun handleBack(): Boolean {
        if (!isOpen) return false
        if (openShow.isNotEmpty()) { openShow = ""; openSeason = Int.MIN_VALUE; render(); return true }
        close(true)
        PhoneChrome.active = "Home"
        return true
    }
}
