package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.LiveTvScreen
import com.servermanagerportal.mediaplayer.data.LiveTvService
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexFreeTv
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Live TV on the phone: the guide (a channel list, each channel a sideways row of its programmes) and On Now / Up next posters, laid out by
 * [LiveTvScreen] on the shared page container under the phone bar. Tapping a programme tunes that channel and opens the player.
 */
object PhoneLiveTv {
    @Volatile var isOpen = false
        private set
    private var activity: Activity? = null
    private var backdrop: View? = null
    private var previous: NativeHomePlugin.Interceptor? = null
    private var tab = "guide"
    private var guideRows: List<JSONObject> = emptyList()
    private var onNowItems: List<JSONObject> = emptyList()
    private var strings: Strings? = null
    private var server = ""
    private var seq = 0
    private var busy = false
    private var airs = ArrayList<JSONObject>()

    fun open(activity: Activity) {
        close(false)
        this.activity = activity
        isOpen = true; tab = "guide"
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
                strings = Strings.forLocale(c, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                push("loading", "")
                val state = MirroredPlexState(prefs)
                val service = LiveTvService(PlexClient(state, HttpUrlTransport()), state, free = PlexFreeTv.forApp(prefs))
                val guide = service.guide(mapOf("hours" to "4"))
                val groups = Js.list(guide.opt("guides"))
                guideRows = groups.flatMap { Js.list(it.opt("rows")) }
                server = groups.firstOrNull()?.optJSONObject("source")?.optString("serverName").orEmpty()
                onNowItems = try { Js.list(service.onNow(emptyMap()).opt("items")) } catch (_: Exception) { emptyList() }
                if (mine == seq) push("", if (guideRows.isEmpty()) t("liveTvEmpty") else "")
            } catch (e: Exception) {
                android.util.Log.w("PhoneLiveTv", "failed: ${SpLog.msg(e)}")
                if (mine == seq) push("error", e.message ?: t("liveTvError"))
            }
        }.start()
    }

    private fun t(key: String) = strings?.t("mediaPlayerPage.$key").orEmpty()
    private fun s(v: Any?) = Js.str(v).let { if (it == "null") "" else it }
    private fun clock(unix: Long) = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(unix * 1000))
    private fun channelName(title: String, number: String): String {
        var name = title.trim(); val num = number.trim()
        while (num.isNotEmpty() && name.startsWith("$num ") && name.length > num.length + 1) name = name.substring(num.length + 1).trim()
        return name
    }
    private fun airingTitle(a: JSONObject): String =
        if (s(a.opt("showTitle")).isNotEmpty() && s(a.opt("episodeTitle")).isNotEmpty()) s(a.opt("showTitle")) else s(a.opt("episodeTitle")).ifEmpty { s(a.opt("title")) }.ifEmpty { s(a.opt("showTitle")) }

    private fun withCh(a: JSONObject, row: JSONObject): JSONObject {
        val ch = row.getJSONObject("channel"); val o = JSONObject(a.toString())
        for ((k, ck) in listOf("liveChannelId" to "id", "liveChannelNumber" to "number", "liveChannelTitle" to "title", "liveDvrId" to "dvrId", "serverId" to "serverId"))
            if (s(o.opt(k)).isEmpty()) o.put(k, ch.opt(ck))
        return o
    }

    private fun push(state: String, message: String) {
        val a = activity ?: return
        if (!isOpen) return
        val nowSec = System.currentTimeMillis() / 1000
        val at = nowSec / 60 * 60
        airs = ArrayList()
        fun reg(o: JSONObject): Int { airs.add(o); return airs.size - 1 }
        fun poster(it: JSONObject, upNext: Boolean): JSONObject {
            val from = it.optLong("liveStartsAt"); val to = it.optLong("liveEndsAt")
            val chName = channelName(s(it.opt("liveChannelTitle")), s(it.opt("liveChannelNumber")))
            val p = JSONObject().put("k", reg(it)).put("title", airingTitle(it))
                .put("sub", (if (upNext && from > 0) clock(from) + " · " else "") + listOf(s(it.opt("liveChannelNumber")), chName).filter { x -> x.isNotEmpty() }.joinToString(" · "))
                .put("img", s(it.opt("thumb")).ifEmpty { s(it.opt("art")) })
            if (!upNext && to > from && from > 0) p.put("progress", ((at - from).toDouble() / (to - from)).coerceIn(0.0, 1.0))
            return p
        }
        val nowRow = guideRows.mapNotNull { row -> Js.list(row.opt("airings")).firstOrNull { it.optLong("liveStartsAt") <= at && it.optLong("liveEndsAt") > at }?.let { withCh(it, row) } }.ifEmpty { onNowItems }
        val nextRow = guideRows.mapNotNull { row -> Js.list(row.opt("airings")).firstOrNull { it.optLong("liveStartsAt") > at }?.let { withCh(it, row) } }
        val now = JSONArray().also { arr -> nowRow.take(40).forEach { arr.put(poster(it, false)) } }
        val next = JSONArray().also { arr -> nextRow.take(40).forEach { arr.put(poster(it, true)) } }
        val rows = JSONArray()
        guideRows.take(120).forEach { row ->
            val ch = row.getJSONObject("channel")
            val cells = JSONArray()
            Js.list(row.opt("airings")).take(14).forEach { air ->
                val from = air.optLong("liveStartsAt"); val to = air.optLong("liveEndsAt")
                cells.put(JSONObject().put("k", reg(withCh(air, row))).put("title", airingTitle(air))
                    .put("time", if (from > 0) clock(from) + (if (to > 0) " – " + clock(to) else "") else "").put("live", from <= at && to > at))
            }
            rows.put(JSONObject().put("num", s(ch.opt("number"))).put("name", channelName(s(ch.opt("title")), s(ch.opt("number"))).ifEmpty { s(ch.opt("callSign")) })
                .put("logo", s(ch.opt("thumb"))).put("cells", cells))
        }
        val words = mapOf("liveTv" to t("liveTv"), "guide" to t("liveTvGuide"), "onNow" to t("liveTvOnNow"), "onAir" to t("liveTvOnAir"), "upNext" to t("liveTvUpNext"),
            "empty" to t("liveTvEmpty"), "onNowEmpty" to t("liveTvOnNowEmpty"), "loading" to t("loading"))
        val dm = a.resources.displayMetrics
        val extras = JSONObject().put("accent", NativeTheme.spaced(NativeTheme.accent)).put("vw", dm.widthPixels / dm.density / 2.0).put("tab", tab).put("server", server).put("state", state).put("message", message)
        val json = LiveTvScreen().page(JSONObject().put("rows", rows).put("now", now).put("next", next), words, extras)
        val top = PhoneChrome.barHeight(a)
        a.runOnUiThread {
            if (!isOpen) return@runOnUiThread
            NativeHomePlugin.instance?.showPageJson(json.toString(), true, top)
            PhoneChrome.bringBarToFront()
        }
    }

    private fun handle(event: String, key: String): Boolean {
        if (!isOpen) return false
        if (event == "back") { handleBack(); return true }
        if (event != "railOpen") return event == "railFocus" || event == "railActivity" || event == "railLongPress"
        val a = activity ?: return true
        val id = key.removePrefix("page~")
        when {
            id == "lt-back" -> handleBack()
            id.startsWith("tab~") -> { tab = if (id.endsWith("onnow")) "onnow" else "guide"; Thread { push("", if (guideRows.isEmpty()) t("liveTvEmpty") else "") }.start() }
            id.startsWith("air~") -> airs.getOrNull(id.substringAfter('~').toIntOrNull() ?: -1)?.let { play(a, it) }
        }
        return true
    }

    private fun play(a: Activity, item: JSONObject) {
        if (busy) return
        busy = true
        Thread {
            try {
                val intent = PlayerLauncher.liveIntent(a.applicationContext, item)
                if (intent == null) { a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) }; return@Thread }
                a.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    a.startActivity(intent)
                    a.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) {
                android.util.Log.w("PhoneLiveTv", "tune failed: ${SpLog.msg(e)}")
                a.runOnUiThread { AppToast.show(a, "Could not tune that channel.", false) }
            } finally { busy = false }
        }.start()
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
