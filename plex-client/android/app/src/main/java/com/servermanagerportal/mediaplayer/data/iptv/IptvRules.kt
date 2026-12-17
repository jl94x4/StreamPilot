package com.servermanagerportal.mediaplayer.data.iptv

import org.json.JSONArray
import org.json.JSONObject

/** One sorter rule: a [type], its settings and whether it is on. Rules run in order on the provider's raw lists; the raw data is never changed. */
data class IptvRule(val type: String, val params: JSONObject = JSONObject(), val enabled: Boolean = true) {
    fun toJson(): JSONObject = JSONObject().put("type", type).put("params", params).put("on", enabled)

    companion object {
        const val STRIP_PREFIX = "stripPrefix"       // "UK| BBC One" -> "BBC One"
        const val STRIP_QUALITY = "stripQuality"     // "BBC One FHD" -> "BBC One"
        const val TIDY = "tidy"                      // collapse spaces, trim, optionally Title Case
        const val REMOVE_TEXT = "removeText"         // delete text (comma separated, or a regex) from channel names
        const val HIDE_CATEGORY = "hideCategory"     // hide categories (and their channels) whose name matches
        const val ONLY_CATEGORY = "onlyCategory"     // keep only categories whose name matches
        const val HIDE_CHANNEL = "hideChannel"       // hide channels whose name matches
        const val HIDE_NO_EPG = "hideNoEpg"          // hide channels with no guide id
        const val PIN_CATEGORY = "pinCategory"       // move matching categories to the top
        const val SORT_CATEGORIES = "sortCategories" // by: name | count | provider

        fun fromJson(o: JSONObject) = IptvRule(o.optString("type"), o.optJSONObject("params") ?: JSONObject(), o.optBoolean("on", true))
        fun listFromJson(text: String?): List<IptvRule> = try {
            val a = JSONArray(text ?: "[]"); (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::fromJson) }
        } catch (_: Exception) { emptyList() }
        fun listToJson(rules: List<IptvRule>): String = JSONArray(rules.map { it.toJson() }).toString()
    }
}

/** The lists after the rules, plus how much each rule changed (for the preview beside it). */
class SortedLists(val categories: List<LiveCategory>, val channels: List<LiveChannel>, val effects: List<Int>)

object IptvRules {
    private val PREFIX = Regex("^\\s*(?:\\|[A-Za-z]{2,3}\\|\\s*|\\[[A-Za-z]{2,3}\\]\\s*|\\([A-Za-z]{2,3}\\)\\s*|[A-Za-z]{2,3}\\s*[:|]\\s*|[A-Za-z]{2,3}\\s+-\\s+)")
    private val QUALITY = Regex("(?i)(?:[\\s\\-|\\[(]+(?:4k|uhd|fhd|hd|sd|raw|hevc|h265|1080p?|720p?)\\b[\\])]*|\\s*[ᴴᴰᶠᵁᴻᴿᵂᴰ]+)+\\s*$")
    private val SPACES = Regex("\\s+")

    /** A text matcher: comma separated terms, any of them contained (case ignored); or one regular expression when [regex]. */
    fun matcher(params: JSONObject): (String) -> Boolean {
        val pattern = params.optString("match").trim()
        if (pattern.isEmpty()) return { false }
        if (params.optBoolean("regex", false)) {
            val re = try { Regex(pattern, RegexOption.IGNORE_CASE) } catch (_: Exception) { return { false } }
            return { re.containsMatchIn(it) }
        }
        val terms = pattern.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return { text -> val t = text.lowercase(); terms.any { t.contains(it) } }
    }

    fun titleCase(s: String): String = s.split(' ').joinToString(" ") { w ->
        if (w.length > 1 && w == w.uppercase() && w.any { it.isLetter() } && w.length <= 4 && w.all { it.isLetterOrDigit() }) w // keeps BBC, ITV, CNN, 4K
        else w.lowercase().replaceFirstChar { it.uppercase() }
    }

    fun cleanName(name: String, rule: IptvRule): String = when (rule.type) {
        IptvRule.STRIP_PREFIX -> name.replace(PREFIX, "")
        IptvRule.STRIP_QUALITY -> name.replace(QUALITY, "")
        IptvRule.TIDY -> name.replace(SPACES, " ").trim().let { if (rule.params.optBoolean("titleCase", false)) titleCase(it) else it }
        IptvRule.REMOVE_TEXT -> {
            val p = rule.params.optString("match").trim()
            if (p.isEmpty()) name else if (rule.params.optBoolean("regex", false)) try { name.replace(Regex(p, RegexOption.IGNORE_CASE), "") } catch (_: Exception) { name }
            else p.split(',').map { it.trim() }.filter { it.isNotEmpty() }.fold(name) { acc, t -> acc.replace(t, "", ignoreCase = true) }
        }
        else -> name
    }

    private fun tidy(s: String) = s.replace(SPACES, " ").trim()

    /** Runs the enabled rules in order. Separator rows (names made of #, - or = and nothing else) always go. */
    fun apply(categories: List<LiveCategory>, channels: List<LiveChannel>, rules: List<IptvRule>): SortedLists {
        fun separator(n: String) = n.isBlank() || n.trim().all { it == '#' || it == '-' || it == '=' || it == '*' || it == '_' || it == ' ' } || n.trim().startsWith("###")
        var cats = categories.filterNot { separator(it.name) }
        var chans = channels.filterNot { separator(it.name) }
        val effects = ArrayList<Int>()
        for (r in rules) {
            if (!r.enabled) { effects.add(0); continue }
            var effect = 0
            when (r.type) {
                IptvRule.STRIP_PREFIX, IptvRule.STRIP_QUALITY, IptvRule.TIDY, IptvRule.REMOVE_TEXT -> {
                    chans = chans.map { c -> val n = cleanName(c.name, r).let { x -> if (r.type == IptvRule.TIDY) x else tidy(x) }; if (n != c.name && n.isNotEmpty()) { effect++; c.copy(name = n) } else c }
                    if (r.type != IptvRule.TIDY) cats = cats.map { c -> val n = tidy(cleanName(c.name, r)); if (n != c.name && n.isNotEmpty()) c.copy(name = n) else c }
                }
                IptvRule.HIDE_CATEGORY, IptvRule.ONLY_CATEGORY -> {
                    val m = matcher(r.params); val keep = { c: LiveCategory -> if (r.type == IptvRule.HIDE_CATEGORY) !m(c.name) else m(c.name) }
                    val gone = cats.filterNot(keep).map { it.id }.toSet()
                    val before = chans.size
                    cats = cats.filter(keep); chans = chans.filter { it.categoryId !in gone }
                    effect = before - chans.size
                }
                IptvRule.HIDE_CHANNEL -> { val m = matcher(r.params); val before = chans.size; chans = chans.filterNot { m(it.name) }; effect = before - chans.size }
                IptvRule.HIDE_NO_EPG -> { val before = chans.size; chans = chans.filter { it.epgId.isNotBlank() }; effect = before - chans.size }
                IptvRule.PIN_CATEGORY -> { val m = matcher(r.params); val (top, rest) = cats.partition { m(it.name) }; cats = top + rest; effect = top.size }
                IptvRule.SORT_CATEGORIES -> {
                    val counts = chans.groupingBy { it.categoryId }.eachCount()
                    cats = when (r.params.optString("by", "name")) {
                        "count" -> cats.sortedByDescending { counts[it.id] ?: 0 }
                        "provider" -> categories.filter { c -> cats.any { it.id == c.id } }.map { c -> cats.first { it.id == c.id } }
                        else -> cats.sortedBy { it.name.lowercase() }
                    }
                    effect = cats.size
                }
            }
            effects.add(effect)
        }
        // categories that now share a name (UK| NEWS, DE| NEWS -> NEWS) become one
        val first = HashMap<String, String>(); val remap = HashMap<String, String>()
        for (c in cats) { val k = c.name.trim().lowercase(); val f = first.getOrPut(k) { c.id }; if (f != c.id) remap[c.id] = f }
        if (remap.isNotEmpty()) { cats = cats.filter { it.id !in remap }; chans = chans.map { c -> remap[c.categoryId]?.let { c.copy(categoryId = it) } ?: c } }
        // a category left with no channels is not shown
        val used = chans.map { it.categoryId }.toSet()
        return SortedLists(cats.filter { it.id in used }, chans, effects)
    }

    /** A rule in words, for the rules list. */
    fun describe(r: IptvRule): String {
        val m = r.params.optString("match")
        return when (r.type) {
            IptvRule.STRIP_PREFIX -> "Remove country prefixes (UK|, [US], DE:)"
            IptvRule.STRIP_QUALITY -> "Remove quality tags (HD, FHD, 4K, RAW)"
            IptvRule.TIDY -> if (r.params.optBoolean("titleCase", false)) "Tidy spaces and use Title Case" else "Tidy spaces"
            IptvRule.REMOVE_TEXT -> "Remove \"$m\" from names"
            IptvRule.HIDE_CATEGORY -> "Hide categories containing \"$m\""
            IptvRule.ONLY_CATEGORY -> "Only show categories containing \"$m\""
            IptvRule.HIDE_CHANNEL -> "Hide channels containing \"$m\""
            IptvRule.HIDE_NO_EPG -> "Hide channels with no guide"
            IptvRule.PIN_CATEGORY -> "Put categories containing \"$m\" first"
            IptvRule.SORT_CATEGORIES -> "Sort categories by " + when (r.params.optString("by", "name")) { "count" -> "size"; "provider" -> "provider order"; else -> "name" }
            else -> r.type
        }
    }
}

/** The rules of each account, kept in the app's preferences as JSON (no logins in them). */
class IptvRuleStore(private val store: com.servermanagerportal.mediaplayer.data.KeyValueWriter) {
    private fun key(accountId: String) = "iptv.rules.$accountId"
    fun rules(accountId: String): List<IptvRule> = IptvRule.listFromJson(store.get(key(accountId)))
    fun save(accountId: String, rules: List<IptvRule>) { if (rules.isEmpty()) store.remove(key(accountId)) else store.put(key(accountId), IptvRule.listToJson(rules)) }
    fun raw(accountId: String): String = store.get(key(accountId)).orEmpty()
}
