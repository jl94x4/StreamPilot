package com.servermanagerportal.mediaplayer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.ItemImages
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.ScreenStrings
import com.servermanagerportal.mediaplayer.data.Strings
import com.servermanagerportal.mediaplayer.data.WatchTogetherScreen
import com.servermanagerportal.mediaplayer.owp.RoutesOwpLibrary
import com.servermanagerportal.mediaplayer.owp.WatchTogetherSession
import org.json.JSONObject

/**
 * The Watch Together lobby with no web page (TV): hosts the room on the Kotlin Open Watch Party session ([WatchTogetherSession]) and draws it
 * with [WatchTogetherScreen] on the shared native page container, taking the screen's keys (`wt-back`, `wt-copy`, `wt-start`, `wt-retry`,
 * `wt-offer-yes` / `wt-offer-no`). It does what `WatchTogetherLobby.tsx` did for the native room, and, from Settings > Account > Join, the guest side ([openJoin]).
 */
object NativeWatchTogether {
    @Volatile var active = false
        private set

    private var context: Context? = null
    private var ratingKey = ""
    private var serverId = ""
    private var title = ""
    private var backdrop = ""
    private var logo = ""
    private var positionMs = 0L
    private var userName = "Guest"
    private var userThumb = ""
    private var strings: Strings? = null
    private var lastKey = ""
    private var starting = false
    private var startError = ""
    private var joinMode = false
    private var joinCode = ""
    private var phone = false
    private var phoneBackdrop: android.view.View? = null
    private var phonePrevious: NativeHomePlugin.Interceptor? = null

    /** Phone: the lobby on the shared page container (fingers on, under the top bar) over a backdrop; Back leaves the room. */
    private fun enterPhone(plugin: NativeHomePlugin) {
        phone = NativePhoneHomePlugin.instance != null
        if (!phone) return
        val a = plugin.activity ?: return
        a.runOnUiThread {
            NativePhoneHomePlugin.instance?.hideRows()
            if (phoneBackdrop == null) {
                val bd = android.view.View(a); bd.setBackgroundColor(NativeTheme.page); bd.isClickable = true
                NativePhoneHomePlugin.parentFor(a).addView(bd, 0, android.view.ViewGroup.MarginLayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
                phoneBackdrop = bd
            }
        }
    }

    /** A menu pick while the phone lobby is up: leave the room without returning to the title page. */
    fun closeForMenu() { if (active && phone) { ratingKey = ""; leave() } }

    fun handleBack(): Boolean { if (!active || !phone) return false; leave(); return true }

    /** Opens the lobby for [key] as host: loads the title, shows the setting-up card and creates the room. Returns false when no page can be shown. */
    fun open(ctx: Context, key: String, server: String?): Boolean {
        val plugin = NativeHomePlugin.instance ?: return false
        context = ctx.applicationContext
        ratingKey = key
        serverId = server.orEmpty()
        lastKey = ""
        starting = false
        startError = ""
        joinMode = false; joinCode = ""
        active = true
        enterPhone(plugin)
        if (phone && phonePrevious == null) phonePrevious = NativeHomePlugin.interceptor
        val prefs = AppPrefs(ctx)
        strings = Strings.forLocale(ctx, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, rowId, k -> handle(event, rowId, k) }
        render()
        Thread({
            try {
                val library = RoutesOwpLibrary(playerRoutes(ctx.applicationContext))
                val item = library.page(key, serverId.ifEmpty { null }, true).let { it.optJSONObject("item") ?: it }
                title = item.optString("title")
                positionMs = item.optLong("viewOffsetMs", item.optLong("viewOffset", 0L))
                val dev = NativeItemExtras.device(ctx, NativeSettings(prefs).player().optBoolean("liteBillboard"))
                backdrop = ItemImages.backdrop(item.optString("art").takeIf { it != "null" }, dev).orEmpty()
                logo = ItemImages.logo(item.optString("logo").takeIf { it != "null" }).orEmpty()
                val me = try { NativeItemExtras.routes(ctx).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all")) } catch (_: Exception) { null }
                userName = me?.optString("username").orEmpty().trim().ifEmpty { "Guest" }
                userThumb = me?.optString("thumb").orEmpty().takeIf { it.startsWith("http") }.orEmpty()
            } catch (_: Exception) { /* the room still opens; the title shows once it loads */ }
            create()
        }, "wt-lobby-open").apply { isDaemon = true }.start()
        return true
    }

    /** Settings > Account > Join: the lobby as a guest. The code field opens Android's text box; Join room contacts the relay and the room replaces the form. */
    fun openJoin(ctx: Context): Boolean {
        val plugin = NativeHomePlugin.instance ?: return false
        context = ctx.applicationContext
        ratingKey = ""; serverId = ""; title = ""; backdrop = ""; positionMs = 0L
        lastKey = ""; starting = false; startError = ""; joinMode = true; joinCode = ""
        active = true
        enterPhone(plugin)
        if (phone && phonePrevious == null) phonePrevious = NativeHomePlugin.interceptor
        val prefs = AppPrefs(ctx)
        strings = Strings.forLocale(ctx, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        WatchTogetherSession.leaveRoom()
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, rowId, k -> handle(event, rowId, k) }
        render()
        Thread({
            try {
                val me = NativeItemExtras.routes(ctx).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all"))
                userName = me?.optString("username").orEmpty().trim().ifEmpty { "Guest" }
                userThumb = me?.optString("thumb").orEmpty().takeIf { it.startsWith("http") }.orEmpty()
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }, "wt-join-me").apply { isDaemon = true }.start()
        return true
    }

    private fun askCode() {
        val a = NativeHomePlugin.instance?.activity ?: return
        a.runOnUiThread {
            val edit = android.widget.EditText(a).apply {
                setText(joinCode); setSingleLine(true); hint = "ABC123"; setSelection(text.length)
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            TvTyping.attach(edit, t("watchTogetherInviteCode"))
            val dlg = android.app.AlertDialog.Builder(a).setTitle(t("watchTogetherInviteCode")).setView(edit)
                .setPositiveButton(android.R.string.ok) { _, _ -> joinCode = edit.text.toString().trim().uppercase(); lastKey = "wt-join"; render() }
                .setNegativeButton(android.R.string.cancel, null).create()
            dlg.setOnShowListener { edit.requestFocus(); dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE) }
            dlg.show()
        }
    }

    private fun join() {
        val ctx = context ?: return
        if (joinCode.isEmpty()) { askCode(); return }
        startError = ""
        WatchTogetherSession.joinRoom(ctx, userName, joinCode) { render() }
    }

    private fun create() {
        val ctx = context ?: return
        WatchTogetherSession.createRoom(ctx, userName, ratingKey, serverId, positionMs) { render() }
    }

    private fun t(key: String): String = strings?.t("mediaPlayerPage.$key").orEmpty()

    private fun labels(): Map<String, String> = mapOf(
        "title" to title.ifEmpty { t("watchTogether") },
        "subtitle" to t(if (joinMode) "watchTogetherJoinHint" else "watchTogetherShareHint"),
        "busyTitle" to t("watchTogetherSettingUp"),
        "connecting" to t("watchTogetherConnecting"),
    )

    /** The player closed: draw the lobby again (the room is still up). */
    fun redraw() { render() }

    private fun render() {
        val ctx = context ?: return
        if (!active) return
        val plugin = NativeHomePlugin.instance ?: return
        val data = WatchTogetherSession.lobbyNow(labels())
        data.optJSONObject("offer")?.let { offer ->
            val delta = offer.optLong("deltaMs")
            val minutes = Math.max(1L, Math.round(Math.abs(delta) / 60000.0))
            offer.put("text", t(if (delta >= 0) "watchTogetherOfferLonger" else "watchTogetherOfferShorter").replace("{minutes}", minutes.toString()))
        }
        if (startError.isNotEmpty() && !data.has("error")) data.put("error", startError).put("canRetry", false)
        if (starting) data.put("busy", true)
        data.optJSONObject("join")?.put("code", joinCode)
        data.optJSONObject("room")?.optJSONArray("roster")?.let { roster ->
            for (i in 0 until roster.length()) roster.optJSONObject(i)?.let { p -> if (p.optString("name") == userName && p.optString("thumb").isEmpty() && userThumb.isNotEmpty()) p.put("thumb", userThumb) }
        }
        val settings = NativeSettings(AppPrefs(ctx)).player()
        val accent = settings.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }
        val dm = ctx.resources.displayMetrics
        val extras = JSONObject().put("tv", !phone).put("vw", if (phone) dm.widthPixels / dm.density / 2.0 else 960.0).put("focus", lastKey).put("accent", accent).put("backdrop", backdrop).put("logo", logo)
        val map = strings?.let { ScreenStrings.watchTogether(it) } ?: emptyMap()
        val json = WatchTogetherScreen().page(data, map, extras).toString()
        if (phone) {
            val a = plugin.activity ?: return
            a.runOnUiThread { plugin.showPageJson(json, true, PhoneChrome.barHeight(a)); PhoneChrome.bringBarToFront() }
        } else plugin.showPageJson(json, false, 0, backdrop)
    }

    private fun handle(event: String, rowId: String, key: String): Boolean {
        if (!active) return false
        when (event) {
            "back" -> { leave(); return true }
            "railOpen" -> {
                if (!key.startsWith("page~")) return true
                val k = key.removePrefix("page~")
                lastKey = k
                when (k) {
                    "wt-back" -> leave()
                    "wt-copy" -> copy()
                    "wt-start" -> start()
                    "wt-code" -> askCode()
                    "wt-join" -> join()
                    "wt-retry" -> { WatchTogetherSession.leaveRoom(); startError = ""; if (joinMode) render() else create() }
                    "wt-offer-yes" -> WatchTogetherSession.answerOffer(true)
                    "wt-offer-no" -> WatchTogetherSession.answerOffer(false)
                }
                return true
            }
            "activity", "focus", "railFocus", "railActivity" -> return false
        }
        return false
    }

    private fun copy() {
        val ctx = context ?: return
        val code = WatchTogetherSession.lobbyNow(emptyMap()).optJSONObject("room")?.optString("code").orEmpty()
        if (code.isEmpty()) return
        try {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Invite code", code))
        } catch (ex: Exception) { SpLog.swallowed(ex) }
        NativeHomePlugin.instance?.activity?.let { a -> a.runOnUiThread { AppToast.show(a, t("watchTogetherCodeCopied"), false) } }
    }

    /** Opens the player on this viewer's copy of the room's title, at the room's position (what the plugin's `watchTogetherStart` does). */
    private fun start() {
        val ctx = context ?: return
        if (starting) return
        starting = true
        startError = ""
        render()
        Thread({
            try {
                val own = WatchTogetherSession.awaitChoice(15000)
                val key = own?.optString("ratingKey").orEmpty()
                if (own == null || key.isEmpty()) throw IllegalStateException(t("watchTogetherNotInLibrary"))
                val offset = WatchTogetherSession.roomPositionMs()
                val intent = PlayerLauncher.intent(ctx, key, own.optString("serverId").ifEmpty { null }, offset, null, true, false)
                    ?: throw IllegalStateException(t("watchTogetherError"))
                val activity = NativeHomePlugin.instance?.activity ?: throw IllegalStateException(t("watchTogetherError"))
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) {
                startError = e.message ?: t("watchTogetherError")
            } finally {
                starting = false
                render()
            }
        }, "wt-lobby-start").apply { isDaemon = true }.start()
    }

    /** Leaves the room and hands the screen back to Home. */
    fun leave() {
        if (!active) return
        active = false
        WatchTogetherSession.leaveRoom()
        val plugin = NativeHomePlugin.instance ?: return
        if (phone) {
            val a = plugin.activity
            val fromTitle = ratingKey.isNotEmpty()
            a?.runOnUiThread {
                phoneBackdrop?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; phoneBackdrop = null
                plugin.hidePageNative()
                NativeHomePlugin.interceptor = phonePrevious; phonePrevious = null
                if (fromTitle) PhoneNavigator.resume() else PhoneChrome.restoreHome(a)
            }
            return
        }
        NativeNavigator.restoreInterceptor()
        plugin.hidePageNative()
        NativeChrome.setActive("Home")
        plugin.restoreHome()
    }
}
