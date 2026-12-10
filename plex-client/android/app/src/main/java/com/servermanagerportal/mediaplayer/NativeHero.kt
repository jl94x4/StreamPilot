package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.ItemChips
import com.servermanagerportal.mediaplayer.data.ItemImages
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * The Home billboard copy with no web page (A4): clear logo, title, tagline, the date / length / rating line, summary and cast,
 * built from the focused card's item the way `NativeBillboardBridge` in MediaPlayerHome.tsx built it. Rating pills (Rotten Tomatoes,
 * IMDb...) and the streaming-service badge are not drawn yet.
 */
object NativeHero {
    private val items = ConcurrentHashMap<String, JSONObject>()
    private var lastKey = ""
    private var lastRow = ""
    private var strings: Strings? = null
    private var dateFormat = "long"

    @Volatile var firstKey = ""
    fun put(item: JSONObject) { val k = Js.str(item.opt("ratingKey")); if (k.isNotEmpty()) { items[k] = item; if (firstKey.isEmpty()) firstKey = k } }
    private var current = ""
    fun restore() { lastKey = ""; focus(current.ifEmpty { firstKey }) }
    fun showFirst() { lastKey = ""; if (firstKey.isNotEmpty()) focus(firstKey) }

    fun init(context: Context) {
        val prefs = CapacitorPrefs(context)
        strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        dateFormat = NativeSettings(prefs).player().optString("dateFormat", "long").ifEmpty { "long" }
    }

    private fun t(key: String, vars: Map<String, Any?> = emptyMap()): String {
        var s = strings?.t(key).orEmpty()
        for ((k, v) in vars) s = s.replace("{$k}", v.toString())
        return s
    }

    fun focus(key: String) {
        if (key == lastKey) return
        val item = items[key] ?: return
        lastKey = key; current = key
        val plugin = NativeHomePlugin.instance ?: return
        try { plugin.showBillboardJson(payload(item).toString()) } catch (e: Exception) { android.util.Log.w("NativeBoot", "hero failed: ${e.message}") }
    }

    private fun str(v: Any?) = Js.str(v).let { if (it == "null") "" else it }

    private fun payload(item: JSONObject): JSONObject {
        val episode = str(item.opt("type")) == "episode"
        val title = if (episode) str(item.opt("showTitle")).ifEmpty { str(item.opt("title")) } else str(item.opt("title"))
        val season = Js.number(item.opt("parentIndex")).let { if (it.isNaN()) 0.0 else it }
        val ep = Js.number(item.opt("index")).let { if (it.isNaN()) 0.0 else it }
        val epCode = if (episode && season > 0 && ep > 0) "S${season.toInt()} E${ep.toInt()}" else ""
        val epTitle = if (!episode) "" else str(item.opt("episodeTitle")).ifEmpty { if (str(item.opt("showTitle")).isNotEmpty() && str(item.opt("title")).isNotEmpty() && str(item.opt("title")) != str(item.opt("showTitle"))) str(item.opt("title")) else "" }.trim()
        val env = ItemChips.Env({ k, v -> t(k, v) }, "en", dateFormat)
        val dateText = try { ItemChips.date(item.opt("originallyAvailableAt"), env) } catch (_: Exception) { "" }
        val year = if (episode) "" else str(item.opt("year"))
        val parts = JSONArray()
        fun part(text: String, k: String = "") { if (text.isNotEmpty()) parts.put(JSONObject().put("t", text).put("k", k)) }
        part(epCode); part(epTitle, "title"); part(dateText.ifEmpty { year })
        part(ItemChips.duration(item.opt("durationMs"))); part(str(item.opt("contentRating")).trim())
        val directors = item.optJSONArray("directors")?.let { a -> (0 until a.length()).map { str(a.opt(it)) }.filter { it.isNotEmpty() } } ?: emptyList()
        val cast = item.optJSONArray("cast")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> str(o.opt("name")) } }.filter { it.isNotEmpty() } } ?: emptyList()
        val castText = listOf(if (directors.isNotEmpty()) t("mediaPlayerPage.directedByNames", mapOf("names" to directors.take(2).joinToString(", "))) else "", cast.take(4).joinToString(", ")).filter { it.isNotEmpty() }.joinToString("\n")
        return JSONObject().put("key", str(item.opt("ratingKey"))).put("dir", "").put("logo", ItemImages.logo(str(item.opt("logo"))) ?: "").put("title", title)
            .put("tagline", if (epCode.isEmpty() && epTitle.isEmpty()) str(item.opt("tagline")).trim() else "").put("watched", item.optBoolean("watched"))
            .put("meta", parts).put("csm", "").put("pills", JSONArray()).put("summary", str(item.opt("summary")).trim()).put("cast", castText)
            .put("svc", "").put("svcData", "").put("svcColor", "")
    }
}
