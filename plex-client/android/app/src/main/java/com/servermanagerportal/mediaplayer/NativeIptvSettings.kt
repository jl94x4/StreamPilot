package com.servermanagerportal.mediaplayer

import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.iptv.IptvAccounts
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
                       var backups: MutableList<String> = ArrayList(), var hls: Boolean = true, var userAgent: String = "")

    /** null: the account list; otherwise the form. */
    private var form: Form? = null
    private var isNew = false
    private var confirmDelete = false
    private var message = ""
    private var messageErr = false
    private var testing = false
    private var testLines: List<String> = emptyList()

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
        val out = JSONArray()
        val f = form
        if (f == null) {
            h(out, "IPTV accounts")
            val store = accounts(c)
            val all = store.list(); val active = store.active()?.id
            if (all.isEmpty()) p(out, "No account yet. Add your own Xtream Codes login (server address, username and password).")
            for (a in all) btn(out, a.name.ifEmpty { host(a.servers.firstOrNull().orEmpty()) } + "  \u00b7  " + host(a.servers.firstOrNull().orEmpty()) + if (a.id == active) "  (in use)" else "", "iptv~edit:" + a.id)
            btn(out, "Add account", "iptv~new")
            if (message.isNotEmpty()) p(out, message, messageErr)
            p(out, "Your login is stored encrypted on this device and is only ever sent to the server you enter. Nothing is included with the app.")
            return out
        }
        btn(out, "Back to accounts", "iptv~back")
        h(out, if (isNew) "New account" else "Edit account")
        input(out, "Name", f.name, f.name, "iptv~in:name", "My IPTV")
        input(out, "Server address", f.server, f.server, "iptv~in:server", "http://example.com:8080")
        input(out, "Username", f.user, f.user, "iptv~in:user", "")
        input(out, "Password", if (f.pass.isEmpty()) "" else "\u2022".repeat(minOf(f.pass.length, 12)), f.pass, "iptv~in:pass", "")
        h(out, "Backup servers")
        p(out, "Tried in order when the main server cannot be reached. They use the same username and password.")
        f.backups.forEachIndexed { i, b -> input(out, "Backup server " + (i + 1), b, b, "iptv~in:bk$i", "http://backup.example.com:8080") }
        if (f.backups.size < 4) input(out, "Add backup server", "", "", "iptv~in:bk" + f.backups.size, "http://backup.example.com:8080")
        h(out, "Playback")
        btn(out, "Live format: " + (if (f.hls) "HLS (m3u8)" else "MPEG-TS") + " (press to change)", "iptv~hls")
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
        form = Form(a.id, a.name, a.servers.firstOrNull().orEmpty(), a.username, a.password, a.servers.drop(1).toMutableList(), a.preferHls, a.userAgent); isNew = false
    }

    private fun build(f: Form): XtreamAccount? {
        val primary = cleanServer(f.server) ?: return null
        val servers = listOf(primary) + f.backups.mapNotNull { cleanServer(it) }.filter { it != primary }
        return XtreamAccount(f.id, f.name.trim().ifEmpty { host(primary) }, servers, f.user.trim(), f.pass, userAgent = f.userAgent.trim(), preferHls = f.hls)
    }

    private fun say(text: String, err: Boolean = false) { message = text; messageErr = err }

    /** A press or an entered value on an IPTV row. [push] redraws the screen. */
    fun apply(c: android.content.Context, key: String, value: String, push: () -> Unit) {
        val f = form
        when {
            key == "iptv~new" -> open(c, null)
            key.startsWith("iptv~edit:") -> open(c, key.removePrefix("iptv~edit:"))
            key == "iptv~back" -> { form = null; message = ""; testLines = emptyList(); confirmDelete = false }
            f == null -> return
            key.startsWith("iptv~in:") -> {
                when (val field = key.removePrefix("iptv~in:")) {
                    "name" -> f.name = value
                    "server" -> f.server = value
                    "user" -> f.user = value
                    "pass" -> f.pass = value
                    "ua" -> f.userAgent = value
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
                if (acc == null || acc.username.isEmpty() || acc.password.isEmpty()) { testLines = emptyList(); say("Enter a server address, username and password first.", true) }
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
                    acc.username.isEmpty() || acc.password.isEmpty() -> say("Enter the username and password.", true)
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

    fun reset() { form = null; message = ""; testLines = emptyList(); confirmDelete = false }
}
