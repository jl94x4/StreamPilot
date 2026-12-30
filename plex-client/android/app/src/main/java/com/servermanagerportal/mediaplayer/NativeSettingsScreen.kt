package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlayerSettingsModel
import com.servermanagerportal.mediaplayer.data.SettingsDraft
import com.servermanagerportal.mediaplayer.data.SettingsSave
import com.servermanagerportal.mediaplayer.data.SettingsSchema
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * The TV Settings screen with no web page (A4): eyebrow, title, hint, the tab bar, the tab's rows from [SettingsSchema], the Save /
 * Discard bar and the version line go to the shared native settings view as the page's scan used to. Presses run through
 * [SettingsSchema.press] into a [SettingsDraft]; Save is [SettingsSave] on the store the app reads. Not built here yet: the Logs and
 * Account tabs, and typed inputs.
 */
object NativeSettingsScreen {
    @Volatile var open = false
        private set
    private var context: Context? = null
    private var act: Activity? = null
    private var strings: Strings? = null
    private var draft: SettingsDraft? = null
    /** A save (or an immediate toggle) happened: Home is built again when Settings closes, so its rows follow the new settings without a restart. */
    private var changed = false
    private var libs: List<SettingsSchema.Library> = emptyList()
    private var tab = "home"
    private var status = ""
    private var statusErr = false
    private var pickerKeys: List<String> = emptyList()
    private var pickerRow = ""
    private var pickerAt = 0L
    private val baseTabs = listOf("home" to "settingsTabHome", "livetv" to "settingsTabLiveTv", "layout" to "settingsTabMenuLibraries", "playback" to "settingsTabPlayback",
        "audio" to "settingsTabAudioSubtitles", "titles" to "settingsTabTitlePages", "display" to "settingsTabAppearance", "screensaver" to "settingsTabScreensaver",
        "account" to "settingsTabAccount", "logs" to "settingsTabLogs")
    /** Developer mode adds the IPTV tab (before Logs). */
    private val tabs: List<Pair<String, String>> get() {
        val on = context?.let { com.servermanagerportal.mediaplayer.data.iptv.DevMode(AppPrefs(it)).enabled() } == true
        return if (on) baseTabs.flatMap { if (it.first == "logs") listOf("iptv" to "settingsTabIptv", it) else listOf(it) } else baseTabs
    }

    fun open(activity: Activity, libraries: List<NativeChrome.Lib>, startTab: String = "home") {
        val c = activity.applicationContext
        act = activity
        Thread {
            try {
                val prefs = AppPrefs(c)
                val ns = NativeSettings(prefs)
                val prefix = NativeUserData.dataPrefix()
                strings = Strings.forLocale(c, prefs.get(prefix + "discoverUiLocale") ?: "en")
                context = c
                libs = libraries.map { SettingsSchema.Library(it.key, it.title, it.type, it.serverId, it.serverName) }
                val hero = ns.heroConfig()
                draft = SettingsDraft(ns.player(), hero.optBoolean("continueWatchingSeasonPoster", false), hero.optString("mode", "trending_week"),
                    hero.optBoolean("seasonalInWindowOnly", false), prefs.get(SettingsSave.KEY_PORTAL.let { prefix + it }).orEmpty(), prefs.get(prefix + SettingsSave.KEY_RELAY).orEmpty())
                tab = startTab; status = ""; statusErr = false; menuOpen = false; open = true
                push(true)
            } catch (e: Exception) { android.util.Log.w("NativeBoot", "settings failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private var menuOpen = false

    /** The phone draws the screen itself: it gets the payload on every change and picks values from its own list (set before [open]). */
    @Volatile var phoneView: ((JSONObject) -> Unit)? = null
    @Volatile var phoneChoice: ((title: String, labels: List<String>, now: Int) -> Unit)? = null
    /** A row (or tab, or Save / Discard) pressed on the phone. */
    fun phonePress(key: String) {
        if (key.startsWith("tab:")) { val id = key.removePrefix("tab:"); if (id != tab) { tab = id; status = ""; push() }; return }
        press(key)
    }
    fun phonePick(index: Int) {
        if (pickerKeys.isEmpty()) return
        val row = pickerRow; val value = pickerKeys.getOrNull(index)
        pickerKeys = emptyList()
        if (value != null) apply(row, value)
    }
    fun phoneChoiceCancel() { pickerKeys = emptyList() }
    /** Back on the phone: the screen closes (Home is rebuilt when something was saved). */
    fun phoneClose(): Boolean {
        val rebuild = changed; changed = false
        val a = act
        close()
        phoneView = null; phoneChoice = null
        if (rebuild && a != null) NativeBoot.showHome(a)
        return rebuild
    }
    /** The side menu opened or closed over the screen: the page moves right (its left edge with the menu open is 166.5). */
    fun menu(openNow: Boolean) { if (menuOpen != openNow) { menuOpen = openNow; push() } }

    fun currentTab() = tab

    /** All Libraries saved the library order or a heart while Settings sits behind the menu. */
    fun savedElsewhere(now: JSONObject, vararg keys: String) {
        if (!open) return
        draft?.savedElsewhere(now, *keys)
        push()
    }

    /** True once if settings changed since the last call (the caller then builds Home again). */
    fun takeChanged(): Boolean { val c = changed; changed = false; return c }

    fun close() {
        if (!open) return
        open = false
        NativeHomePlugin.instance?.endThemePreview(true)
        context?.let { try { NativeAppearance.apply(it) } catch (ex: Exception) { SpLog.swallowed(ex) } } // unsaved previews are dropped
        NativeHomePlugin.instance?.hideSettingsNative()
    }

    private fun t(key: String) = strings!!.t("mediaPlayerPage.$key")

    private fun schema() = SettingsSchema(draft!!.draft, strings!!)
    private fun rows(): JSONArray = if (tab == "logs") logsRows() else if (tab == "iptv") NativeIptvSettings.rows(context!!) else if (tab == "account") schema().account(accountInfo()).also { aboutRows(it) } else schema().rows(tab, libs, draft!!.cwSeasonPoster) ?: JSONArray()

    /** The end of the Account tab: a button that opens the release notes (What's new) on demand (the version shows under the tabs). */
    private fun aboutRows(out: JSONArray) {
        out.put(JSONObject().put("k", "p").put("err", false).put("t", "Pair your phone with your TV to use it as a remote, send titles to the TV, and share SPTV channels. Both must be on the same Wi-Fi."))
        out.put(JSONObject().put("k", "btn").put("t", "Companion devices").put("style", "accent").put("keys", JSONArray().put("app~companion")).put("labels", JSONArray().put("Companion devices")).put("dis", JSONArray().put(false)))
        val label = t("apkWhatsNewTitle")
        out.put(JSONObject().put("k", "btn").put("t", label).put("style", "").put("keys", JSONArray().put("app~whatsnew")).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))
    }

    /** The Logs tab: this device, Home loads, server problems and other events from this launch (NativeAppLog), and Clear logs. */
    private var devModeHolder: com.servermanagerportal.mediaplayer.data.iptv.DevMode? = null
    private fun devMode(c: android.content.Context) = devModeHolder ?: com.servermanagerportal.mediaplayer.data.iptv.DevMode(AppPrefs(c)).also { devModeHolder = it }

    private fun buildPressed() {
        val c = context ?: return
        val toast = { text: String -> NativeHomePlugin.instance?.activity?.let { AppToast.show(it, text, false) } }
        when (val r = devMode(c).press()) {
            is com.servermanagerportal.mediaplayer.data.iptv.DevMode.Result.AlreadyOn -> toast("Developer mode is already on")
            is com.servermanagerportal.mediaplayer.data.iptv.DevMode.Result.Unlocked -> { toast("Developer mode unlocked"); push(); NativeChrome.refresh() }
            is com.servermanagerportal.mediaplayer.data.iptv.DevMode.Result.Counting -> if (r.announce) toast("" + r.left + " more press" + (if (r.left == 1) "" else "es") + " to unlock developer mode")
        }
    }

    private fun logsRows(): JSONArray {
        val out = JSONArray()
        fun h(x: String) = out.put(JSONObject().put("k", "h").put("t", x))
        fun p(x: String) = out.put(JSONObject().put("k", "p").put("t", x).put("err", false))
        out.put(JSONObject().put("k", "btn").put("t", "Clear logs").put("style", "").put("keys", JSONArray().put("logs~clear")).put("labels", JSONArray().put("Clear logs")).put("dis", JSONArray().put(false)))
        val c = context!!
        val v = try { c.packageManager.getPackageInfo(c.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
        val m = c.resources.displayMetrics
        val names = com.servermanagerportal.mediaplayer.data.MirroredPlexState(AppPrefs(c)).allServers().map { it.name }
        h("This device")
        p("Version " + v.ifEmpty { "unknown" })
        // Build number: press it five times to unlock developer mode (Android's own gesture). Once on, the same row shows the state and a button turns it off.
        val code = try { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(c.packageManager.getPackageInfo(c.packageName, 0)).toString() } catch (_: Exception) { "?" }
        val dev = devMode(c).enabled()
        out.put(JSONObject().put("k", "btn").put("t", "Build number " + code + if (dev) " (developer mode on)" else "").put("style", "").put("keys", JSONArray().put("logs~build")).put("labels", JSONArray().put("Build number " + code)).put("dis", JSONArray().put(false)))
        if (dev) out.put(JSONObject().put("k", "btn").put("t", "Turn developer mode off").put("style", "").put("keys", JSONArray().put("logs~devoff")).put("labels", JSONArray().put("Turn developer mode off")).put("dis", JSONArray().put(false)))
        val kind = if (c.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)) "TV" else if (m.widthPixels / m.density >= 600f) "Tablet" else "Phone"
        p(kind + if (names.isNotEmpty()) ", servers: " + names.joinToString(", ") else "")
        p("Screen " + m.widthPixels + "x" + m.heightPixels + " px, density " + m.density + ", no web page")
        fun group(title: String, empty: String, test: (NativeAppLog.Entry) -> Boolean) {
            h(title)
            val l = NativeAppLog.lines(6, test)
            if (l.isEmpty()) p(empty) else l.forEach { p(it) }
        }
        group("Home loads", "Nothing yet. Open Home and come back.") { it.kind == "home" }
        group("Server problems", "No failed requests recorded.") { it.kind == "server" }
        group("Events and errors", "Nothing recorded.") { it.kind != "home" && it.kind != "server" }
        return out
    }

    /** The Account tab: auto sign-in and the server list write at once (device stores); the portal address is a draft until Save. */
    private fun accountInfo(): SettingsSchema.AccountInfo {
        val c = context!!; val prefs = AppPrefs(c); val state = com.servermanagerportal.mediaplayer.data.MirroredPlexState(prefs)
        val ids = state.enabledIds()
        val servers = state.allServers().map { SettingsSchema.Server(it.id, it.name, ids.isEmpty() || it.id in ids) }
        val d = draft!!
        return SettingsSchema.AccountInfo(true, prefs.get(com.servermanagerportal.mediaplayer.data.PlexAuthService.KEY_AUTO_SIGN_IN) == "1", servers, true, d.portalUrl, d.savedPortalUrl.isNotEmpty(), "", true, prefs.get("smp.allowPublicHttp") == "1")
    }

    private fun accountApply(key: String, value: String) {
        val d = draft ?: return; val c = context ?: return
        val info = accountInfo()
        val rows = rows()
        val row = (0 until rows.length()).map { rows.getJSONObject(it) }.firstOrNull { o -> o.optJSONArray("keys")?.let { ks -> (0 until ks.length()).any { ks.optString(it) == key } } == true }
        if (row?.optString("k") == "input") { d.portalUrl = value; push(); return }
        val e = SettingsSchema(d.draft, strings!!).accountPress(info, key) ?: return
        val prefs = AppPrefs(c)
        e.allowPublicHttp?.let { on ->
            if (on) prefs.put("smp.allowPublicHttp", "1") else prefs.remove("smp.allowPublicHttp")
            com.servermanagerportal.mediaplayer.data.PlainHttp.allowPublic = on
        }
        e.autoSignIn?.let { if (it) prefs.put(com.servermanagerportal.mediaplayer.data.PlexAuthService.KEY_AUTO_SIGN_IN, "1") else prefs.remove(com.servermanagerportal.mediaplayer.data.PlexAuthService.KEY_AUTO_SIGN_IN) }
        e.serverIds?.let { ids -> com.servermanagerportal.mediaplayer.data.ServerSelection(prefs).save(JSONObject().put("enabledIds", JSONArray(ids))); changed = true; NativeChrome.refresh() }
        if (e.clearPortal) d.portalUrl = ""
        if (e.navigate != null) { close(); NativeWatchTogether.openJoin(c); return }
        push()
    }

    private fun payload(): JSONObject {
        val d = draft!!
        val out = JSONArray()
        out.put(JSONObject().put("k", "eyebrow").put("t", strings!!.t("navigation.mediaPlayer")))
        out.put(JSONObject().put("k", "title").put("t", t("settings")))
        out.put(JSONObject().put("k", "hint").put("t", t("settingsHintTv")))
        val keys = JSONArray(); val labels = JSONArray(); val dis = JSONArray()
        var sel = 0
        tabs.forEachIndexed { i, (id, label) -> keys.put("tab:$id"); labels.put(t(label)); dis.put(false); if (id == tab) sel = i }
        out.put(JSONObject().put("k", "tabs").put("keys", keys).put("labels", labels).put("sel", sel).put("dis", dis))
        val r = rows()
        for (i in 0 until r.length()) out.put(r.get(i))
        if (tab == "logs" || tab == "iptv") return JSONObject().put("accent", accent()).put("editing", "").put("rows", out)
        val msg = if (d.dirty) t("unsavedSettings") else status
        if (msg.isNotEmpty()) out.put(JSONObject().put("k", "status").put("t", msg).put("err", !d.dirty && statusErr))
        out.put(JSONObject().put("k", "save").put("keys", JSONArray().put("save").put("discard")).put("labels", JSONArray().put(t("saveSettings")).put(t("discardChanges")))
            .put("dis", JSONArray().put(!d.dirty).put(!d.dirty)))
        val v = try { context!!.packageManager.getPackageInfo(context!!.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
        if (v.isNotEmpty()) out.put(JSONObject().put("k", "ver").put("t", t("appVersion").replace("{version}", v)))
        return JSONObject().put("accent", accent()).put("editing", "").put("rows", out)
    }

    private fun accent() = draft!!.draft.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }

    private fun push(first: Boolean = false) {
        if (!open) return
        phoneView?.let { it(payload()); return }
        NativeHomePlugin.instance?.showSettingsJson(payload().toString(), if (menuOpen) 178.25f else 60.75f, if (menuOpen) 768.25f else 885.75f, 960f)
        if (first) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeHomePlugin.instance?.focusSettingsKey("tab:$tab") }, 200)
    }

    private fun rowKind(key: String): String {
        val r = rows()
        for (i in 0 until r.length()) { val o = r.getJSONObject(i); if (o.optJSONArray("keys")?.let { ks -> (0 until ks.length()).any { ks.optString(it) == key } } == true) return o.optString("k") }
        return ""
    }

    /** True when the event was the screen's. */
    fun handle(event: String, rowId: String, key: String): Boolean {
        if (!open) return false
        when (event) {
            "dialogPick" -> { pick(key); return true }
            "menuPick" -> { if (pickerKeys.isEmpty()) return false; pick("pk~" + rowId); return true }
            "menuBack" -> { if (pickerKeys.isEmpty()) return false; closePicker(); NativeHomePlugin.instance?.endThemePreview(true); return true }
            "menuFocus" -> {
                // walking the Theme (or Decorations) list shows that choice behind Settings straight away
                val isTheme = "christmas" in pickerKeys
                val isLevel = !isTheme && "still" in pickerKeys && "lights" in pickerKeys
                if (!isTheme && !isLevel) return false
                val value = rowId.toIntOrNull()?.let { pickerKeys.getOrNull(it) } ?: return true
                val d = draft ?: return true
                val theme = if (isTheme) value else d.draft.optString("theme", "auto")
                val level = if (isLevel) value else d.draft.optString("themeDecorations", "full")
                NativeHomePlugin.instance?.previewThemeNative(theme, level)
                return true
            }
            "back" -> {
                if (pickerKeys.isNotEmpty()) { closePicker(); NativeHomePlugin.instance?.endThemePreview(true); return true }
                val rebuild = changed; changed = false
                val a = act
                close(); NativeHomePlugin.instance?.restoreHome(); NativeChrome.setActive("Home"); NativeChrome.cover(false)
                if (rebuild && a != null) NativeBoot.showHome(a)
                return true
            }
            "railHandoff" -> if (key.startsWith("settings~") && rowId == "left") { NativeChrome.openMenu(); return true }
            "railFocus", "railOpen" -> {
                if (!key.startsWith("settings~")) return false
                val k = key.removePrefix("settings~")
                if (k.startsWith("tab:")) { val id = k.removePrefix("tab:"); if (id != tab) { tab = id; status = ""; push() }; return true }
                if (event == "railFocus") return true
                press(k)
                return true
            }
            "railActivity" -> return true
        }
        return false
    }

    private fun press(key: String) {
        val d = draft ?: return
        val c = context ?: return
        if (System.currentTimeMillis() - pickerAt < 500 && pickerKeys.isNotEmpty()) return
        if (key == "save") {
            Thread {
                try {
                    val res = SettingsSave(AppPrefs(c), NativeUserData.dataPrefix()).save(d)
                    NativeHomePlugin.instance?.endThemePreview(true) // the saved theme is applied below, from the theme that was on before the preview
                    if (res.ok) { changed = true; NativeAppearance.apply(c); NativeChrome.refresh() }
                    status = if (res.ok) t("settingsSaved") else res.error.ifEmpty { t("settingsSaveError") }
                    statusErr = !res.ok
                } catch (e: Exception) { status = t("settingsSaveError"); statusErr = true }
                push()
            }.start()
            return
        }
        if (key == "discard") { d.discard(); NativeHomePlugin.instance?.endThemePreview(true); try { NativeAppearance.apply(context!!) } catch (ex: Exception) { SpLog.swallowed(ex) }; status = ""; push(); return }
        when (rowKind(key)) {
            "input" -> {
                val a = act ?: return
                val row = (0 until rows().length()).map { rows().getJSONObject(it) }.firstOrNull { it.optJSONArray("keys")?.optString(0) == key }
                val current = (if (row?.has("ev") == true) row.optString("ev") else row?.optString("v")).orEmpty().let { if (it == "null") "" else it }
                val label = row?.optString("t").orEmpty()
                val hint = row?.optString("d").orEmpty().let { if (it == "null") "" else it }
                a.runOnUiThread {
                    val edit = android.widget.EditText(a).apply { setText(current); setSingleLine(true); this.hint = hint; setSelection(text.length); inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI }
                    TvTyping.attach(edit, label)
                    val dlg = android.app.AlertDialog.Builder(a).setTitle(label).setView(edit)
                        .setPositiveButton(android.R.string.ok) { _, _ -> apply(key, edit.text.toString().trim()); android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeHomePlugin.instance?.focusSettingsKey(key) }, 150) }
                        .setNegativeButton(android.R.string.cancel, null).create()
                    dlg.setOnShowListener { edit.requestFocus(); dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE) }
                    dlg.show()
                }
                return
            }
            "choice" -> {
                val s = schema()
                val values = s.choices(tab, key, libs, d.cwSeasonPoster)
                val labels = s.choiceLabels(tab, key, libs, d.cwSeasonPoster)
                if (values.isEmpty()) return
                pickerKeys = values; pickerRow = key; pickerAt = System.currentTimeMillis()
                phoneChoice?.let { pc ->
                    val r0 = rows().let { r -> (0 until r.length()).map { r.getJSONObject(it) }.firstOrNull { it.optJSONArray("keys")?.optString(0) == key } }
                    val now0 = r0?.optString("v").orEmpty()
                    pc(r0?.optString("t").orEmpty(), labels, labels.indices.firstOrNull { labels[it] == now0 || values.getOrNull(it) == now0 } ?: -1)
                    return
                }
                // The same scrolling context menu the titles use on Home (it scrolls long lists and opens on the value that is on now).
                val row = rows().let { r -> (0 until r.length()).map { r.getJSONObject(it) }.firstOrNull { it.optJSONArray("keys")?.optString(0) == key } }
                val title = row?.optString("t").orEmpty()
                val now = row?.optString("v").orEmpty()
                val items = JSONArray()
                labels.forEachIndexed { i, l -> val cur = l == now || values.getOrNull(i) == now; items.put(JSONObject().put("k", "row").put("label", l).put("icon", "").put("chev", false).put("dis", false).put("sub", false).put("cur", cur).put("tick", cur)) }
                NativeHomePlugin.instance?.showMenuJson(JSONObject().put("title", title).put("server", "").put("logoUrl", "").put("logoData", "").put("items", items).toString())
                return
            }
        }
        apply(key, "")
    }

    private fun apply(key: String, value: String) {
        if (tab == "iptv") { NativeIptvSettings.apply(context!!, key, value) { push() }; return }
        if (tab == "logs") {
            if (key == "logs~clear") { NativeAppLog.clear(); push() }
            else if (key == "logs~build") buildPressed()
            else if (key == "logs~devoff") { context?.let { devMode(it).set(false) }; NativeIptvSettings.reset(); push(); NativeChrome.refresh() }
            return
        }
        if (key == "app~companion") { CompanionPresence.current?.let { a -> a.runOnUiThread { if (a.packageManager.hasSystemFeature("android.software.leanback")) close(); NativeSptvSyncUi.open(a) { } } }; return }
        if (key == "app~whatsnew") { NativeHomePlugin.instance?.activity?.let { NativeWhatsNewView.show(it) }; return }
        if (tab == "account") { accountApply(key, value); return }
        val d = draft ?: return
        val patch = schema().press(tab, key, value, libs, d.cwSeasonPoster) ?: return
        d.apply(patch)
        if (!patch.immediate) {
            try { NativeAppearance.apply(context!!, d.draft) } catch (ex: Exception) { SpLog.swallowed(ex) } // live preview of the look
            // redrawing Home and the menu behind Settings takes the remote away: put it back on the row just pressed
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            for (ms in longArrayOf(120, 400)) h.postDelayed({ if (open) NativeHomePlugin.instance?.refocusSettingsIfLost() }, ms)
        }
        if (key == "navigationSound" && value.isNotEmpty()) NativeNavSound.preview(value)
        if (patch.immediate) try { SettingsSave(AppPrefs(context!!), NativeUserData.dataPrefix()).saveNow(d.draft); changed = true; NativeAppearance.apply(context!!); NativeChrome.refresh() } catch (ex: Exception) { SpLog.swallowed(ex) }
        push()
    }

    private fun closePicker() { pickerKeys = emptyList(); NativeHomePlugin.instance?.showMenuJson(null); NativeHomePlugin.instance?.showDialogJson(null) }

    private fun pick(key: String) {
        if (pickerKeys.isEmpty()) return
        if (System.currentTimeMillis() - pickerAt < 600) return
        val at = key.removePrefix("pk~").toIntOrNull()
        val row = pickerRow
        val value = at?.let { pickerKeys.getOrNull(it) }
        closePicker()
        if (value == null) NativeHomePlugin.instance?.endThemePreview(true)
        if (value != null) apply(row, value)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ NativeHomePlugin.instance?.focusSettingsKey(row) }, 120)
    }
}
