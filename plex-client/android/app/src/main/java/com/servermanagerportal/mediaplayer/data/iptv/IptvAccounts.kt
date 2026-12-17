package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import org.json.JSONArray
import org.json.JSONObject

/** Encrypts the login before it is written to the app's preferences. The device implementation is [KeystoreCipher]. */
interface SecretCipher {
    fun encrypt(plain: String): String
    fun decrypt(text: String): String
}

/**
 * The saved Xtream accounts. The server list and names are plain; usernames and passwords (the primary's and any backup's) are
 * encrypted with [cipher] and never leave this class unencrypted except inside an [XtreamAccount] handed to a client.
 */
class IptvAccounts(private val store: KeyValueWriter, private val cipher: SecretCipher) {
    companion object { const val KEY = "iptv.accounts"; const val ACTIVE = "iptv.activeAccount" }

    fun list(): List<XtreamAccount> {
        val raw = store.get(KEY) ?: return emptyList()
        val a = try { JSONArray(raw) } catch (_: Exception) { return emptyList() }
        val out = ArrayList<XtreamAccount>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            try { out.add(read(o)) } catch (_: Exception) { /* a record the key can no longer open is dropped, not fatal */ }
        }
        return out
    }

    fun get(id: String): XtreamAccount? = list().firstOrNull { it.id == id }

    fun active(): XtreamAccount? { val all = list(); val id = store.get(ACTIVE); return all.firstOrNull { it.id == id } ?: all.firstOrNull() }
    fun setActive(id: String) = store.put(ACTIVE, id)

    /** Adds, or replaces the account with the same id. */
    fun save(account: XtreamAccount) {
        val all = list().filter { it.id != account.id } + account
        write(all)
        if (store.get(ACTIVE).isNullOrEmpty()) setActive(account.id)
    }

    fun delete(id: String) {
        write(list().filter { it.id != id })
        if (store.get(ACTIVE) == id) store.remove(ACTIVE)
    }

    fun newId(): String = java.util.UUID.randomUUID().toString().take(8)

    private fun write(all: List<XtreamAccount>) {
        val a = JSONArray()
        for (acc in all) a.put(JSONObject()
            .put("id", acc.id).put("name", acc.name).put("servers", JSONArray(acc.servers))
            .put("secret", cipher.encrypt(JSONObject().put("u", acc.username).put("p", acc.password)
                .put("alt", JSONObject().also { m -> acc.altLogins.forEach { (k, v) -> m.put(k.toString(), JSONArray().put(v.first).put(v.second)) } }).toString()))
            .put("ua", acc.userAgent).put("hls", acc.preferHls).put("timeout", acc.timeoutSec).put("kind", acc.kind).put("epg", acc.epgUrl))
        store.put(KEY, a.toString())
    }

    private fun read(o: JSONObject): XtreamAccount {
        val secret = JSONObject(cipher.decrypt(o.getString("secret")))
        val servers = o.optJSONArray("servers")?.let { s -> (0 until s.length()).map { s.optString(it) } } ?: emptyList()
        val alt = HashMap<Int, Pair<String, String>>()
        secret.optJSONObject("alt")?.let { m -> m.keys().forEach { k -> m.optJSONArray(k)?.let { v -> alt[k.toInt()] = v.optString(0) to v.optString(1) } } }
        return XtreamAccount(o.getString("id"), o.optString("name"), servers, secret.optString("u"), secret.optString("p"), alt,
            o.optString("ua"), o.optBoolean("hls", true), o.optInt("timeout", 15), o.optString("kind", "xtream"), o.optString("epg"))
    }
}
