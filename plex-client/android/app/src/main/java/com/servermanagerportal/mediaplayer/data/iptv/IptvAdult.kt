package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueStore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Adult categories and channels are hidden by default. Showing them is a switch that asks for the PIN when one is set. The PIN is kept
 * as a salted hash. Its job is to keep children out, not to protect against someone with the device in their hands.
 */
object IptvAdult {
    const val KEY_SHOWN = "iptv.adultShown"
    const val KEY_PIN = "iptv.adultPin"
    private val WORDS = "adult|xxx|18\\+|porn|erotic|sex|playboy|hustler|brazzers"

    fun shown(store: KeyValueStore) = store.get(KEY_SHOWN) == "1"
    fun hasPin(store: KeyValueStore) = !store.get(KEY_PIN).isNullOrEmpty()

    /** The user's rules, with the built-in "hide adult" rules put in front unless adult content is switched on. */
    fun withFilter(userRulesJson: String, shown: Boolean): String {
        if (shown) return userRulesJson
        val extra = JSONArray()
            .put(JSONObject().put("type", IptvRule.HIDE_CATEGORY).put("on", true).put("params", JSONObject().put("match", "\\b($WORDS)\\b").put("regex", true)))
            .put(JSONObject().put("type", IptvRule.HIDE_CHANNEL).put("on", true).put("params", JSONObject().put("match", "\\b(xxx|porn|adult)\\b").put("regex", true)))
        val user = try { JSONArray(userRulesJson.ifBlank { "[]" }) } catch (_: Exception) { JSONArray() }
        for (i in 0 until user.length()) extra.put(user.get(i))
        return extra.toString()
    }

    fun hash(pin: String, salt: String): String = MessageDigest.getInstance("SHA-256").digest((salt + ":" + pin).toByteArray()).joinToString("") { "%02x".format(it) }

    /** Saved as `salt$hash`; an empty PIN removes it. */
    fun encodePin(pin: String, salt: String): String = if (pin.isEmpty()) "" else salt + "$" + hash(pin, salt)
    fun check(stored: String, pin: String): Boolean { if (stored.isEmpty()) return true; val (salt, h) = stored.split('$', limit = 2).let { it[0] to it.getOrElse(1) { "" } }; return hash(pin, salt) == h }
}
