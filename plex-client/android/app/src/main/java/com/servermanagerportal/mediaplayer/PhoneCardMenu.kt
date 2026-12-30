package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONObject

/**
 * Touch and hold on a poster (Home rows, Library, lists): a bottom sheet of the quick actions the web's card menu had. Open, Play, Start over,
 * Mark watched / unwatched, Add to / Remove from Watchlist. Deeper rows (manage, audio, collections) stay on the title page's More menu.
 */
object PhoneCardMenu {
    private var sheet: PhoneRowSheet? = null

    fun show(activity: Activity, key: String, serverId: String?) {
        if (key.isEmpty() || !key.all { it.isDigit() } || sheet != null) return
        Thread {
            try {
                val c = activity.applicationContext
                val item = NativeItemExtras.fetchItem(c, key, serverId, false)?.optJSONObject("item") ?: return@Thread
                val type = item.optString("type")
                if (type !in setOf("movie", "show", "season", "episode")) return@Thread
                val strings = Strings.forLocale(c, AppPrefs(c).get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                fun s(k: String) = strings.t("mediaPlayerPage.$k")
                val offset = Js.number(item.opt("viewOffsetMs")).let { if (it.isNaN()) 0.0 else it }
                val watched = item.opt("watched") == true
                val showKey = Js.str(if (type == "season") item.opt("parentRatingKey") else if (type == "episode") item.opt("grandparentRatingKey") else null).takeIf { it != "null" }.orEmpty()
                val watchlistable = type == "movie" || type == "show" || showKey.isNotEmpty()
                val onList = NativeItemExtras.watchlisted(if (type == "movie" || type == "show") key else showKey)
                val rows = ArrayList<JSONObject>()
                if (type == "movie" || type == "episode") rows.add(JSONObject().put("id", "play").put("label", if (offset > 0) s("resume") else s("watch")))
                if ((type == "movie" || type == "episode") && offset > 0) rows.add(JSONObject().put("id", "start-over").put("label", s("startOver")))
                rows.add(JSONObject().put("id", "open").put("label", s("goToNamed").replace("{title}", Js.str(item.opt("showTitle")).takeIf { it.isNotEmpty() && it != "null" } ?: item.optString("title"))).put("chev", true))
                rows.add(JSONObject().put("id", if (watched) "unwatched" else "watched").put("label", s(if (watched) "markUnwatched" else "markWatched")))
                if (type == "movie" || type == "episode") { val have = PhoneDownloader.saved(c, key); rows.add(JSONObject().put("id", "download").put("label", if (have == null) "Download" else if (have.optString("status") == "complete") "Remove download" else if (have.optString("status") == "error") "Retry download" else "Downloading…")) }
                if (type == "season") rows.add(JSONObject().put("id", "download-season").put("label", "Download season"))
                if (SptvSyncNet.pairedTv(c) != null && key.all { it.isDigit() } && (type == "movie" || type == "episode" || type == "show" || type == "season")) {
                    rows.add(JSONObject().put("id", "show-tv").put("label", "Show on TV").put("chev", false))
                    if (type == "movie" || type == "episode") rows.add(JSONObject().put("id", "play-tv").put("label", "Play on TV"))
                }
                if (watchlistable) rows.add(JSONObject().put("id", "watchlist").put("label", s(if (onList) "removeFromWatchlist" else "addToWatchlist")))
                activity.runOnUiThread {
                    if (sheet != null) return@runOnUiThread
                    val sh = PhoneRowSheet(activity, { id -> pick(activity, id, key, serverId, showKey, onList) }, { close() }, { close() })
                    sheet = sh
                    NativePhoneHomePlugin.parentFor(activity).addView(sh, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                    sh.bringToFront()
                    sh.bind(item.optString("title"), false, NativeTheme.gold, rows, false)
                    sh.open()
                }
            } catch (e: Exception) { android.util.Log.w("PhoneCardMenu", "failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** Asks which size to make a copy at, then starts it ([season]: every episode of the season key). */
    fun chooseQuality(activity: Activity, key: String, serverId: String?, resumeId: String = "", season: Boolean = false) {
        activity.runOnUiThread {
            if (sheet != null) return@runOnUiThread
            val c = activity.applicationContext
            val toast = { m: String -> activity.runOnUiThread { AppToast.show(activity, m, false) } }
            val sh = PhoneRowSheet(activity, { id ->
                close()
                if (season) PhoneDownloader.startSeason(c, key, serverId, id, toast) else PhoneDownloader.start(c, key, serverId, resumeId, id, toast)
            }, { close() }, { close() })
            sheet = sh
            NativePhoneHomePlugin.parentFor(activity).addView(sh, ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            sh.bringToFront()
            sh.bind("Download quality", false, NativeTheme.gold, PhoneDownloader.QUALITIES.map { JSONObject().put("id", it.first).put("label", it.second) }, false)
            sh.open()
        }
    }

    val isOpen: Boolean get() = sheet != null

    fun close() { sheet?.let { (it.parent as? ViewGroup)?.removeView(it) }; sheet = null }

    fun handleBack(): Boolean { if (sheet == null) return false; close(); return true }

    private fun pick(activity: Activity, id: String, key: String, serverId: String?, showKey: String, onList: Boolean) {
        close()
        val c = activity.applicationContext
        val q = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")
        when (id) {
            "play" -> PhoneNavigator.playDownload(c, key, serverId)
            "start-over" -> PhoneNavigator.playFrom(c, key, serverId, 0L)
            "open" -> PhoneContainer.openAny(c, activity, key, serverId)
            "show-tv" -> PhoneRemote.sendTitle(activity, key, serverId, false)
            "play-tv" -> PhoneRemote.sendTitle(activity, key, serverId, true)
            "download" -> {
                val have = PhoneDownloader.saved(c, key)
                if (have != null && have.optString("status") == "complete") { PhoneDownloader.remove(c, key); AppToast.show(activity, "Download removed", false) }
                else if (have == null) chooseQuality(activity, key, serverId)
                else if (have.optString("status") == "error") PhoneDownloader.start(c, key, serverId, have.optString("id")) { m -> activity.runOnUiThread { AppToast.show(activity, m, false) } }
            }
            "download-season" -> chooseQuality(activity, key, serverId, season = true)
            else -> Thread {
                try {
                    val routes = NativeItemExtras.routes(c)
                    if (id == "watchlist") {
                        val target = showKey.ifEmpty { key }
                        if (routes.handle("/api/media-player/watchlist", "POST", "", JSONObject().put("ratingKey", target).put("serverId", serverId ?: "").put("remove", onList), setOf("all")) != null) {
                            NativeItemExtras.setWatchlisted(target, !onList)
                            NativeBoot.watchlistChanged(c, target, !onList)
                        }
                    } else routes.handle("/api/media-player/" + (if (id == "watched") "scrobble" else "unscrobble") + "/" + key, "POST", q, JSONObject(), setOf("all"))
                } catch (e: Exception) { android.util.Log.w("PhoneCardMenu", "$id failed: ${SpLog.msg(e)}") }
            }.start()
        }
    }
}
