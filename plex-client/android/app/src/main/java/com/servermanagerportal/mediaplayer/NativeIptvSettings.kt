package com.servermanagerportal.mediaplayer

import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.iptv.IptvAccounts
import com.servermanagerportal.mediaplayer.data.iptv.IptvAdult
import com.servermanagerportal.mediaplayer.data.iptv.IptvLists
import com.servermanagerportal.mediaplayer.data.iptv.IptvSorterFile
import com.servermanagerportal.mediaplayer.data.iptv.IptvRule
import com.servermanagerportal.mediaplayer.data.iptv.IptvRuleStore
import com.servermanagerportal.mediaplayer.data.iptv.IptvRules
import com.servermanagerportal.mediaplayer.data.iptv.LiveCategory
import com.servermanagerportal.mediaplayer.data.iptv.LiveChannel
import com.servermanagerportal.mediaplayer.data.iptv.SortedLists
import com.servermanagerportal.mediaplayer.data.iptv.XtreamSource
import com.servermanagerportal.mediaplayer.data.iptv.KeystoreCipher
import com.servermanagerportal.mediaplayer.data.iptv.XtreamAccount
import com.servermanagerportal.mediaplayer.data.iptv.XtreamClient
import com.servermanagerportal.mediaplayer.data.iptv.XtreamException
import com.servermanagerportal.mediaplayer.data.iptv.XtreamStreams
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/**
 * Settings > IPTV (developer mode only): the Xtream Codes accounts. The list of accounts, and a form to add or edit one (name,
 * server, login, backup servers, stream format) with a Test connection button that asks every server on its own. English only.
 * Logins are saved encrypted ([IptvAccounts]); nothing here is logged.
 */
object NativeIptvSettings {
    private class Form(var id: String = "", var name: String = "", var server: String = "", var user: String = "", var pass: String = "",
                       var backups: MutableList<String> = ArrayList(), var hls: Boolean = true, var userAgent: String = "",
                       var playlist: Boolean = false, var epgUrl: String = "")

    /** null: the account list; otherwise the form. */
    private var form: Form? = null
    private var isNew = false
    private var confirmDelete = false
    private var message = ""
    private var messageErr = false
    private var testing = false
    private var testLines: List<String> = emptyList()
    private var pinMsg = ""
    private var cacheCleared = false
    private var pinAsk = false
    private fun pinLocked(p: AppPrefs) = IptvAdult.hasPin(p) && !IptvAdult.shown(p)

    // ---- Playlist sorter (rules) ----
    private var sorter = false
    private var sel = -1
    private var adding = false
    private var confirmRuleDel = false
    private var raw: Triple<String, List<LiveCategory>, List<LiveChannel>>? = null
    private var rawState = ""   // "", "loading", "failed"
    private var preview: Triple<String, SortedLists, List<String>>? = null
    private var lastPush: (() -> Unit)? = null

    private val ruleTypes = listOf(
        IptvRule.STRIP_PREFIX to "Remove country prefixes (UK|, [US], DE:)", IptvRule.STRIP_QUALITY to "Remove quality tags (HD, FHD, 4K, RAW)",
        IptvRule.TIDY to "Tidy spaces / Title Case", IptvRule.REMOVE_TEXT to "Remove text from names...",
        IptvRule.HIDE_CATEGORY to "Hide categories containing...", IptvRule.ONLY_CATEGORY to "Only show categories containing...",
        IptvRule.HIDE_CHANNEL to "Hide channels containing...", IptvRule.HIDE_NO_EPG to "Hide channels with no guide",
        IptvRule.PIN_CATEGORY to "Put categories containing... first", IptvRule.SORT_CATEGORIES to "Sort categories",
        IptvRule.DEDUPE to "Merge duplicate channels (HD / FHD / 4K)", IptvRule.RENAME_CATEGORY to "Rename a category...")
    private var lsel = ""
    private var lconfirm = false
    private var fileMsg = ""
    private fun sorterFile(c: android.content.Context) = java.io.File(c.getExternalFilesDir(null), "iptv-sorter.json")
    private fun textRule(t: String) = t == IptvRule.REMOVE_TEXT || t == IptvRule.HIDE_CATEGORY || t == IptvRule.ONLY_CATEGORY || t == IptvRule.HIDE_CHANNEL || t == IptvRule.PIN_CATEGORY
    private fun ruleStore(c: android.content.Context) = IptvRuleStore(AppPrefs(c))
    private fun activeId(c: android.content.Context) = accounts(c).active()?.id.orEmpty()

    private fun loadRaw(c: android.content.Context) {
        val acc = accounts(c).active() ?: return
        if (raw?.first == acc.id || rawState == "loading") return
        rawState = "loading"
        Thread {
            try {
                val cl = XtreamClient(acc, HttpUrlTransport())
                raw = Triple(acc.id, cl.liveCategories(), cl.liveChannels()); rawState = ""
            } catch (_: Exception) { rawState = "failed" }
            NativeHomePlugin.instance?.activity?.runOnUiThread { lastPush?.invoke() }
        }.start()
    }

    private var effects: Pair<String, List<Int>>? = null
    private fun sorted(rules: List<IptvRule>): SortedLists? {
        val r = raw ?: return null
        val key = r.first + IptvRule.listToJson(rules)
        preview?.let { if (it.first == key) return it.second }
        val out = IptvRules.apply(r.second, r.third, rules)
        val before = r.third.associateBy { it.streamId }
        val ex = out.channels.asSequence().mapNotNull { ch -> before[ch.streamId]?.takeIf { it.name != ch.name }?.let { it.name + "  \u2192  " + ch.name } }.take(4).toList()
        preview = Triple(key, out, ex)
        return out
    }

    private fun sorterRows(c: android.content.Context): JSONArray {
        val out = JSONArray()
        val rules = ruleStore(c).rules(activeId(c))
        if (lsel.isNotEmpty()) {
            val lists = IptvLists(AppPrefs(c), activeId(c))
            btn(out, "Back to the rules", "iptv~lback")
            h(out, "List: " + lsel + "  (" + lists.ids(lsel).size + " channels)")
            input(out, "Name", lsel, lsel, "iptv~lname", "")
            btn(out, if (lconfirm) "Press again to delete this list" else "Delete this list", "iptv~ldel")
            p(out, "Hold OK on a channel while this list is showing to take it out of the list.")
            return out
        }
        btn(out, "Back to accounts", "iptv~back")
        h(out, "Playlist sorter")
        p(out, "Rules run top to bottom on your provider's lists. Your provider's data is never changed, only how it is shown in the IPTV tab of Live TV.")
        loadRaw(c)
        val r = raw
        val s = sorted(rules)
        if (r == null && rawState == "failed") p(out, "Could not load the provider's lists, so there is no preview. Your rules still apply.", true)
        else if (r == null || s == null) p(out, "Loading your provider's lists to show what each rule does...")
        else p(out, "Provider: " + r.second.size + " categories, " + r.third.size + " channels.  After the rules: " + s.categories.size + " categories, " + s.channels.size + " channels.")
        val eff = if (r != null) IptvRules.apply(r.second, r.third, rules).effects else emptyList()
        if (adding) {
            h(out, "Add a rule")
            for ((t, label) in ruleTypes) btn(out, label, "iptv~rnew:" + t)
            btn(out, "Cancel", "iptv~radd0")
            return out
        }
        if (sel in rules.indices) {
            val rule = rules[sel]
            btn(out, "Back to the rules", "iptv~rback")
            h(out, "Rule " + (sel + 1) + ": " + IptvRules.describe(rule))
            val e = eff.getOrNull(sel)
            if (e != null && rule.enabled) p(out, "This rule affects " + e + " item" + (if (e == 1) "" else "s") + ".")
            btn(out, if (rule.enabled) "Rule is ON (press to turn off)" else "Rule is OFF (press to turn on)", "iptv~rtoggle")
            if (textRule(rule.type)) {
                val m = rule.params.optString("match")
                input(out, "Text to match", m, m, "iptv~rmatch", "words separated by commas, e.g. adult, xxx")
                btn(out, "Matching: " + (if (rule.params.optBoolean("regex", false)) "regular expression" else "words, any of them") + " (press to change)", "iptv~ropt")
            }
            if (rule.type == IptvRule.RENAME_CATEGORY) {
                val f = rule.params.optString("from"); val t = rule.params.optString("to")
                input(out, "Category name to find", f, f, "iptv~rfrom", "e.g. NEWS")
                input(out, "New name", t, t, "iptv~rto", "e.g. Headlines")
            }
            if (rule.type == IptvRule.DEDUPE) btn(out, "Keep the: " + (if (rule.params.optString("keep", "best") == "lowest") "lowest quality" else "best quality") + " (press to change)", "iptv~ropt")
            if (rule.type == IptvRule.TIDY) btn(out, "Title Case: " + (if (rule.params.optBoolean("titleCase", false)) "on" else "off") + " (press to change)", "iptv~ropt")
            if (rule.type == IptvRule.SORT_CATEGORIES) btn(out, "Sort by: " + when (rule.params.optString("by", "name")) { "count" -> "size, biggest first"; "provider" -> "provider order"; else -> "name" } + " (press to change)", "iptv~ropt")
            if (sel > 0) btn(out, "Move up", "iptv~rup")
            if (sel < rules.size - 1) btn(out, "Move down", "iptv~rdown")
            btn(out, if (confirmRuleDel) "Press again to delete this rule" else "Delete this rule", "iptv~rdel")
            return out
        }
        h(out, if (rules.isEmpty()) "No rules yet" else "Rules")
        rules.forEachIndexed { i, rule ->
            val e = if (rule.enabled) eff.getOrNull(i) else null
            btn(out, (i + 1).toString() + ".  " + (if (rule.enabled) "" else "(off)  ") + IptvRules.describe(rule) + (if (e != null && e > 0) "   [" + e + "]" else ""), "iptv~rsel:" + i)
        }
        btn(out, "Add a rule", "iptv~radd")
        if (rules.isEmpty()) btn(out, "Quick clean-up (prefixes, quality tags, spaces)", "iptv~rpreset")
        val lists = IptvLists(AppPrefs(c), activeId(c))
        h(out, "My lists")
        if (lists.names().isEmpty()) p(out, "No lists yet. Hold OK on a channel in the IPTV tab of Live TV and choose Add to a list.")
        for (n in lists.names()) btn(out, "\u2605 " + n + "  (" + lists.ids(n).size + ")", "iptv~lsel:" + n)
        h(out, "Share these rules")
        btn(out, "Save the rules and lists to a file", "iptv~rsave")
        btn(out, "Load the rules and lists from the file", "iptv~rload")
        p(out, "File: " + sorterFile(c).absolutePath + "  (no login is in it)")
        if (fileMsg.isNotEmpty()) p(out, fileMsg)
        val ex = preview?.third.orEmpty()
        if (ex.isNotEmpty()) { h(out, "Examples of renamed channels"); for (e in ex) p(out, e) }
        return out
    }

    private fun sorterApply(c: android.content.Context, key: String, value: String) {
        val id = activeId(c); val store = ruleStore(c); val rules = store.rules(id).toMutableList()
        fun save() { store.save(id, rules); XtreamSource.clearCaches() }
        when {
            key == "iptv~sorter" -> { sorter = true; sel = -1; adding = false; raw = null; rawState = ""; preview = null }
            key == "iptv~rsave" -> {
                fileMsg = try { sorterFile(c).writeText(IptvSorterFile.encode(rules, IptvLists(AppPrefs(c), id).toJson())); "Saved " + rules.size + " rules." } catch (e: Exception) { "Could not write the file." }
            }
            key == "iptv~rload" -> {
                val f = sorterFile(c)
                val got = try { if (f.exists()) IptvSorterFile.decode(f.readText()) else null } catch (_: Exception) { null }
                if (got == null) fileMsg = "There is no valid rules file at that path."
                else { rules.clear(); rules.addAll(got.first); save(); IptvLists(AppPrefs(c), id).replaceAll(got.second); fileMsg = "Loaded " + got.first.size + " rules and " + got.second.length() + " lists." }
            }
            key.startsWith("iptv~lsel:") -> { lsel = key.removePrefix("iptv~lsel:"); lconfirm = false }
            key == "iptv~lback" -> lsel = ""
            key == "iptv~lname" && lsel.isNotEmpty() -> { val n = value.trim(); if (n.isNotEmpty()) { IptvLists(AppPrefs(c), id).rename(lsel, n); lsel = n } }
            key == "iptv~ldel" && lsel.isNotEmpty() -> { if (!lconfirm) { lconfirm = true; return } else { IptvLists(AppPrefs(c), id).delete(lsel); lsel = ""; lconfirm = false } }
            key == "iptv~radd" -> adding = true
            key == "iptv~radd0" -> adding = false
            key.startsWith("iptv~rnew:") -> {
                val t = key.removePrefix("iptv~rnew:")
                rules.add(IptvRule(t, if (t == IptvRule.SORT_CATEGORIES) JSONObject().put("by", "name") else JSONObject())); save(); adding = false; sel = rules.size - 1
            }
            key == "iptv~rpreset" -> { rules.add(IptvRule(IptvRule.STRIP_PREFIX)); rules.add(IptvRule(IptvRule.STRIP_QUALITY)); rules.add(IptvRule(IptvRule.TIDY, JSONObject().put("titleCase", true))); save() }
            key.startsWith("iptv~rsel:") -> sel = key.removePrefix("iptv~rsel:").toIntOrNull() ?: -1
            key == "iptv~rback" -> sel = -1
            sel !in rules.indices -> {}
            key == "iptv~rtoggle" -> { rules[sel] = rules[sel].copy(enabled = !rules[sel].enabled); save() }
            key == "iptv~rmatch" -> { rules[sel] = rules[sel].copy(params = JSONObject(rules[sel].params.toString()).put("match", value.trim())); save() }
            key == "iptv~rfrom" -> { rules[sel] = rules[sel].copy(params = JSONObject(rules[sel].params.toString()).put("from", value.trim())); save() }
            key == "iptv~rto" -> { rules[sel] = rules[sel].copy(params = JSONObject(rules[sel].params.toString()).put("to", value.trim())); save() }
            key == "iptv~ropt" -> {
                val r = rules[sel]; val p = JSONObject(r.params.toString())
                when (r.type) {
                    IptvRule.DEDUPE -> p.put("keep", if (p.optString("keep", "best") == "lowest") "best" else "lowest")
                    IptvRule.TIDY -> p.put("titleCase", !p.optBoolean("titleCase", false))
                    IptvRule.SORT_CATEGORIES -> p.put("by", when (p.optString("by", "name")) { "name" -> "count"; "count" -> "provider"; else -> "name" })
                    else -> p.put("regex", !p.optBoolean("regex", false))
                }
                rules[sel] = r.copy(params = p); save()
            }
            key == "iptv~rup" && sel > 0 -> { rules.add(sel - 1, rules.removeAt(sel)); sel--; save() }
            key == "iptv~rdown" && sel < rules.size - 1 -> { rules.add(sel + 1, rules.removeAt(sel)); sel++; save() }
            key == "iptv~rdel" -> { if (!confirmRuleDel) { confirmRuleDel = true; return } else { rules.removeAt(sel); sel = -1; save() } }
        }
        confirmRuleDel = false
    }

    private fun accounts(c: android.content.Context) = IptvAccounts(AppPrefs(c), KeystoreCipher())

    /** The server written as `http(s)://host[:port]`, or null when it is not an address. */
    fun cleanServer(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.contains("://")) s = "http://$s"
        return Regex("^(https?://[^/\\s?#]+)", RegexOption.IGNORE_CASE).find(s)?.groupValues?.get(1)?.trimEnd('/')
    }

    private fun host(s: String) = s.substringAfter("://").substringBefore('/')

    private fun btn(out: JSONArray, label: String, key: String) =
        out.put(JSONObject().put("k", "btn").put("t", label).put("style", "").put("keys", JSONArray().put(key)).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))

    private fun input(out: JSONArray, label: String, shown: String, edit: String, key: String, hint: String) =
        out.put(JSONObject().put("k", "input").put("t", label).put("v", shown).put("ev", edit).put("d", hint)
            .put("keys", JSONArray().put(key)).put("labels", JSONArray().put(label)).put("dis", JSONArray().put(false)))

    private fun h(out: JSONArray, t: String) = out.put(JSONObject().put("k", "h").put("t", t))
    private fun p(out: JSONArray, t: String, err: Boolean = false) = out.put(JSONObject().put("k", "p").put("t", t).put("err", err))

    fun rows(c: android.content.Context): JSONArray {
        if (sorter) return sorterRows(c)
        val out = JSONArray()
        val f = form
        if (f == null) {
            h(out, "IPTV accounts")
            val store = accounts(c)
            val all = store.list(); val active = store.active()?.id
            if (all.isEmpty()) p(out, "No account yet. Add your own Xtream Codes login (server address, username and password).")
            for (a in all) btn(out, a.name.ifEmpty { host(a.servers.firstOrNull().orEmpty()) } + "  \u00b7  " + host(a.servers.firstOrNull().orEmpty()) + if (a.id == active) "  (in use)" else "", "iptv~edit:" + a.id)
            btn(out, "Add account", "iptv~new")
            btn(out, "Add a playlist (M3U address)", "iptv~newm3u")
            if (active != null) { h(out, "Playlist"); btn(out, "Playlist sorter (hide, rename and order channels)", "iptv~sorter") }
            h(out, "Adult content")
            val prefs = AppPrefs(c)
            btn(out, "Adult categories and channels: " + (if (IptvAdult.shown(prefs)) "shown" else "hidden") + " (press to change)", "iptv~adult")
            input(out, "PIN to show adult content (4+ digits, empty to remove)", if (IptvAdult.hasPin(prefs)) "set" else "not set", "", "iptv~pinset", "e.g. 1234")
            if (pinAsk) input(out, "Enter the PIN to show adult content", "", "", "iptv~pincheck", "PIN")
            if (pinMsg.isNotEmpty()) p(out, pinMsg, true)
            h(out, "Sports")
            btn(out, "Club and league logos: " + (if (com.servermanagerportal.mediaplayer.data.iptv.SportsLogos.enabled(prefs)) "on" else "off") + " (press to change)", "iptv~logos")
            p(out, "Logos come from TheSportsDB, a free public sports database. Only team and league names are sent, never your login or channels. Answers are kept on this device.", false)
            h(out, "Sports")
            btn(out, "Club and league logos: " + (if (com.servermanagerportal.mediaplayer.data.iptv.SportsLogos.enabled(prefs)) "on" else "off") + " (press to change)", "iptv~logos")
            p(out, "Logos come from TheSportsDB, a free public sports database. Only team and league names are sent, never your login or channels. Answers are kept on this device.", false)
            h(out, "Cache")
            p(out, XtreamSource.cacheInfo())
            btn(out, if (cacheCleared) "Cleared. Lists reload on the next look" else "Clear cached lists and guide", "iptv~cache")
            if (message.isNotEmpty()) p(out, message, messageErr)
            p(out, "Your login is stored encrypted on this device and is only ever sent to the server you enter. Nothing is included with the app.")
            return out
        }
        btn(out, "Back to accounts", "iptv~back")
        h(out, (if (isNew) "New " else "Edit ") + (if (f.playlist) "playlist" else "account"))
        input(out, "Name", f.name, f.name, "iptv~in:name", "My IPTV")
        if (f.playlist) {
            input(out, "Playlist address (M3U)", f.server, f.server, "iptv~in:server", "http://example.com/playlist.m3u")
            input(out, "Guide address (XMLTV, optional)", f.epgUrl, f.epgUrl, "iptv~in:epg", "Leave empty to use the playlist's own")
            p(out, "A playlist gives live channels only. It goes through the same sorter and guide as an Xtream account.")
        } else {
        input(out, "Server address", f.server, f.server, "iptv~in:server", "http://example.com:8080")
        input(out, "Username", f.user, f.user, "iptv~in:user", "")
        input(out, "Password", if (f.pass.isEmpty()) "" else "\u2022".repeat(minOf(f.pass.length, 12)), f.pass, "iptv~in:pass", "")
        h(out, "Backup servers")
        p(out, "Tried in order when the main server cannot be reached. They use the same username and password.")
        f.backups.forEachIndexed { i, b -> input(out, "Backup server " + (i + 1), b, b, "iptv~in:bk$i", "http://backup.example.com:8080") }
        if (f.backups.size < 4) input(out, "Add backup server", "", "", "iptv~in:bk" + f.backups.size, "http://backup.example.com:8080")
        input(out, "Guide address (XMLTV, optional)", f.epgUrl, f.epgUrl, "iptv~in:epg", "Leave empty to use the server's xmltv.php")
        h(out, "Playback")
        btn(out, "Live format: " + (if (f.hls) "HLS (m3u8)" else "MPEG-TS") + " (press to change)", "iptv~hls")
        }
        input(out, "User agent (optional)", f.userAgent, f.userAgent, "iptv~in:ua", "Leave empty for the default")
        h(out, "Check and save")
        btn(out, if (testing) "Testing..." else "Test connection", "iptv~test")
        for (l in testLines) p(out, l, l.contains("failed") || l.contains("Could not") || l.contains("refused"))
        btn(out, "Save account", "iptv~save")
        if (!isNew) {
            btn(out, "Use this account", "iptv~use")
            btn(out, if (confirmDelete) "Press again to delete this account" else "Delete account", "iptv~delete")
        }
        if (message.isNotEmpty()) p(out, message, messageErr)
        return out
    }

    private fun open(c: android.content.Context, id: String?) {
        message = ""; testLines = emptyList(); confirmDelete = false
        if (id == null) { form = Form(id = accounts(c).newId()); isNew = true; return }
        val a = accounts(c).get(id) ?: return
        form = Form(a.id, a.name, a.servers.firstOrNull().orEmpty(), a.username, a.password, a.servers.drop(1).toMutableList(), a.preferHls, a.userAgent, a.isPlaylist, a.epgUrl); isNew = false
    }

    private fun build(f: Form): XtreamAccount? {
        if (f.playlist) {
            val u = f.server.trim().let { if (it.contains("://")) it else "http://$it" }
            if (!Regex("^https?://[^/\\s]+", RegexOption.IGNORE_CASE).containsMatchIn(u)) return null
            return XtreamAccount(f.id, f.name.trim().ifEmpty { host(u) }, listOf(u), "", "", userAgent = f.userAgent.trim(), kind = "m3u", epgUrl = f.epgUrl.trim())
        }
        val primary = cleanServer(f.server) ?: return null
        val servers = listOf(primary) + f.backups.mapNotNull { cleanServer(it) }.filter { it != primary }
        return XtreamAccount(f.id, f.name.trim().ifEmpty { host(primary) }, servers, f.user.trim(), f.pass, userAgent = f.userAgent.trim(), preferHls = f.hls, epgUrl = f.epgUrl.trim())
    }

    private fun say(text: String, err: Boolean = false) { message = text; messageErr = err }

    /** A press or an entered value on an IPTV row. [push] redraws the screen. */
    fun apply(c: android.content.Context, key: String, value: String, push: () -> Unit) {
        val f = form
        lastPush = push
        if (key.startsWith("iptv~r") || key.startsWith("iptv~l") || key == "iptv~sorter") { sorterApply(c, key, value); push(); return }
        when {
            key == "iptv~new" -> open(c, null)
            key == "iptv~newm3u" -> { open(c, null); form?.playlist = true }
            key == "iptv~logos" -> { val prefs = AppPrefs(c); prefs.put(com.servermanagerportal.mediaplayer.data.iptv.SportsLogos.ON, if (com.servermanagerportal.mediaplayer.data.iptv.SportsLogos.enabled(prefs)) "0" else "1"); NativeIptvVod.reload() }
            key == "iptv~logos" -> { val prefs = AppPrefs(c); prefs.put(com.servermanagerportal.mediaplayer.data.iptv.SportsLogos.ON, if (com.servermanagerportal.mediaplayer.data.iptv.SportsLogos.enabled(prefs)) "0" else "1"); NativeIptvVod.reload() }
            key == "iptv~adult" -> {
                val prefs = AppPrefs(c)
                if (IptvAdult.shown(prefs)) { prefs.put(IptvAdult.KEY_SHOWN, "0"); XtreamSource.clearCaches(); NativeIptvVod.reload() }
                else if (!IptvAdult.hasPin(prefs)) { prefs.put(IptvAdult.KEY_SHOWN, "1"); XtreamSource.clearCaches(); NativeIptvVod.reload() }
                else pinAsk = true
                pinMsg = ""
            }
            key == "iptv~pincheck" -> {
                val prefs = AppPrefs(c)
                if (IptvAdult.check(prefs.get(IptvAdult.KEY_PIN).orEmpty(), value.trim())) { prefs.put(IptvAdult.KEY_SHOWN, "1"); pinAsk = false; pinMsg = ""; XtreamSource.clearCaches(); NativeIptvVod.reload() } else pinMsg = "That PIN is not right."
            }
            key == "iptv~pinset" -> {
                val prefs = AppPrefs(c); val v = value.trim()
                if (pinLocked(prefs)) pinMsg = "Show adult content with the PIN first, then you can change or remove it."
                else if (v.isNotEmpty() && (v.length < 4 || !v.all { it.isDigit() })) pinMsg = "Use 4 or more digits."
                else { prefs.put(IptvAdult.KEY_PIN, IptvAdult.encodePin(v, java.util.UUID.randomUUID().toString().take(8))); pinMsg = if (v.isEmpty()) "PIN removed." else "PIN saved." }
            }
            key == "iptv~cache" -> { XtreamSource.clearCaches(); NativeIptvVod.reload(); cacheCleared = true }
            key.startsWith("iptv~edit:") -> open(c, key.removePrefix("iptv~edit:"))
            key == "iptv~back" && sorter -> { sorter = false; sel = -1; adding = false }
            key == "iptv~back" -> { form = null; message = ""; testLines = emptyList(); confirmDelete = false }
            f == null -> return
            key.startsWith("iptv~in:") -> {
                when (val field = key.removePrefix("iptv~in:")) {
                    "name" -> f.name = value
                    "server" -> f.server = value
                    "user" -> f.user = value
                    "pass" -> f.pass = value
                    "ua" -> f.userAgent = value
                    "epg" -> f.epgUrl = value
                    else -> field.removePrefix("bk").toIntOrNull()?.let { i ->
                        if (value.isEmpty()) { if (i < f.backups.size) f.backups.removeAt(i) }
                        else if (i < f.backups.size) f.backups[i] = value else f.backups.add(value)
                    }
                }
                testLines = emptyList(); message = ""
            }
            key == "iptv~hls" -> f.hls = !f.hls
            key == "iptv~test" -> {
                if (testing) return
                val acc = build(f)
                if (acc == null || (!acc.isPlaylist && (acc.username.isEmpty() || acc.password.isEmpty()))) { testLines = emptyList(); say("Enter a server address, username and password first.", true) }
                else {
                    testing = true; testLines = listOf("Contacting " + acc.servers.size + " server" + if (acc.servers.size > 1) "s" else "" + "...")
                    Thread {
                        val lines = ArrayList<String>()
                        val client = XtreamClient(acc, HttpUrlTransport())
                        for (i in acc.servers.indices) {
                            val label = (if (i == 0) "Main server " else "Backup $i ") + host(acc.servers[i]) + ": "
                            lines.add(label + try {
                                val s = client.status(i)
                                when {
                                    !s.ok -> "login refused (check the username and password)"
                                    s.status.equals("Active", true) -> "OK. Expires " + (if (s.expires > 0) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(s.expires * 1000)) else "never") +
                                        ", " + s.activeConnections + " of " + s.maxConnections + " connections in use" + if (s.trial) ", trial" else ""
                                    else -> "account is " + s.status.ifEmpty { "not active" }
                                }
                            } catch (e: XtreamException) { "Could not connect (" + XtreamStreams.redact(e.message.orEmpty()) + ")" } catch (e: Exception) { "Could not connect" })
                        }
                        testing = false; testLines = lines
                        NativeHomePlugin.instance?.activity?.runOnUiThread { push() }
                    }.start()
                }
            }
            key == "iptv~save" -> {
                val acc = build(f)
                when {
                    acc == null -> say("Enter a valid server address, for example http://example.com:8080", true)
                    !acc.isPlaylist && (acc.username.isEmpty() || acc.password.isEmpty()) -> say("Enter the username and password.", true)
                    else -> { accounts(c).save(acc); form = null; say("Saved " + acc.name); testLines = emptyList(); NativeChrome.refresh() }
                }
            }
            key == "iptv~use" -> { accounts(c).setActive(f.id); say("This account is now the one in use."); }
            key == "iptv~delete" -> {
                if (!confirmDelete) { confirmDelete = true }
                else { accounts(c).delete(f.id); form = null; confirmDelete = false; say("Account deleted.") }
            }
        }
        if (key != "iptv~delete") confirmDelete = false
        push()
    }

    fun reset() { pinAsk = false; pinMsg = ""; cacheCleared = false; lsel = ""; fileMsg = ""; sorter = false; sel = -1; adding = false; raw = null; preview = null; form = null; message = ""; testLines = emptyList(); confirmDelete = false }
}
