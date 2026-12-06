package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * The native string source (gap list item E): the page's UI catalogs (client/discovery/i18n) as flat dotted-key JSON in
 * assets/i18n/<locale>.json, written by scripts/export-i18n.mjs at build time. Same rules as the page's `createDiscoverTranslate`:
 * a key is looked up in the locale then in English, `_plural` is tried first when `count` is a number other than 1, `{name}`
 * placeholders are replaced (an unknown one stays as written), and a missing key comes back as the key.
 */
class Strings(private val locale: Map<String, String>, private val english: Map<String, String>) {
    fun t(key: String, vars: Map<String, Any?> = emptyMap()): String {
        val count = vars["count"]
        val plural = count is Number && Math.abs(count.toDouble()) != 1.0
        val candidates = if (plural) listOf("${key}_plural", key) else listOf(key)
        for (table in listOf(locale, english)) for (c in candidates) table[c]?.let { return interpolate(it, vars) }
        return key
    }

    companion object {
        val SUPPORTED = listOf("en", "fr", "de", "es", "pt-BR", "it", "ja", "pl", "nl", "ru")
        private val INTERP = Regex("""\{(\w+)\}""")

        fun interpolate(template: String, vars: Map<String, Any?>): String =
            if (vars.isEmpty()) template else INTERP.replace(template) { m -> vars[m.groupValues[1]]?.toString() ?: m.value }

        /** The supported catalog for a locale code or browser tag ("pt_br", "fr-CA"), or "en". Mirrors `matchDiscoverLocale`. */
        fun match(value: String?): String {
            val raw = value.orEmpty().trim().lowercase().replace('_', '-')
            if (raw.isEmpty()) return "en"
            SUPPORTED.firstOrNull { it.lowercase() == raw }?.let { return it }
            val base = raw.substringBefore('-')
            return SUPPORTED.firstOrNull { it.lowercase() == base } ?: "en"
        }

        fun parse(json: String): Map<String, String> {
            val o = JSONObject(json)
            val out = HashMap<String, String>(o.length() * 2)
            val it = o.keys()
            while (it.hasNext()) { val k = it.next(); out[k] = o.getString(k) }
            return out
        }

        private val cache = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()

        /** Reads assets/i18n/<code>.json once. */
        fun load(context: android.content.Context, code: String): Map<String, String> =
            cache.getOrPut(code) {
                try { context.assets.open("i18n/$code.json").bufferedReader(Charsets.UTF_8).use { parse(it.readText()) } } catch (_: Exception) { emptyMap() }
            }

        fun forLocale(context: android.content.Context, value: String?): Strings {
            val code = match(value)
            return Strings(load(context, code), load(context, "en"))
        }
    }
}
