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
        const val DEDUPE = "dedupe"                  // the same station in several qualities (BBC One HD / FHD / 4K) becomes one; keep: best | lowest
        const val RENAME_CATEGORY = "renameCategory" // from -> to
        const val HIDE_ITEMS = "hideItems"           // ids (and kind: live | movies | series) hidden from the page's menu
        const val RENAME_ITEMS = "renameItems"       // names {id: name} (and kind) set from the page's menu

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
    /** Quality read from a name: 4K / UHD highest, then FHD, HD, none, SD, RAW. */
    fun quality(name: String): Int {
        val l = name.lowercase()
        return when {
            Regex("\\b(4k|uhd|2160p?)\\b").containsMatchIn(l) -> 5
            Regex("\\b(fhd|1080p?)\\b").containsMatchIn(l) -> 4
            Regex("\\b(hd|720p?)\\b").containsMatchIn(l) || l.contains("\u1d34\u1d30") -> 3
            Regex("\\braw\\b").containsMatchIn(l) -> 0
            Regex("\\bsd\\b").containsMatchIn(l) -> 1
            else -> 2
        }
    }

    /** What makes two channels "the same station": the name without country prefix, quality tag, case, spaces and punctuation. */
    fun stationKey(name: String): String = name.replace(PREFIX, "").replace(QUALITY, "").lowercase().filter { it.isLetterOrDigit() }

    fun apply(categories: List<LiveCategory>, channels: List<LiveChannel>, rules: List<IptvRule>, kind: String = "live"): SortedLists {
        fun separator(n: String) = n.isBlank() || n.trim().all { it == '#' || it == '-' || it == '=' || it == '*' || it == '_' || it == ' ' } || n.trim().startsWith("###")
        var cats = categories.filterNot { separator(it.name) }
        var chans = channels.filterNot { separator(it.name) }
        val originalName = channels.associate { it.streamId to it.name }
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
                IptvRule.HIDE_ITEMS -> if (r.params.optString("kind", "live") == kind) {
                    val ids = r.params.optJSONArray("ids"); val set = HashSet<String>(); if (ids != null) for (i in 0 until ids.length()) set.add(ids.optString(i))
                    val before = chans.size; chans = chans.filter { it.streamId.toString() !in set }; effect = before - chans.size
                }
                IptvRule.RENAME_ITEMS -> if (r.params.optString("kind", "live") == kind) {
                    val map = r.params.optJSONObject("names")
                    if (map != null) chans = chans.map { c -> val n = map.optString(c.streamId.toString()).trim(); if (n.isNotEmpty() && n != c.name) { effect++; c.copy(name = n) } else c }
                }
                IptvRule.RENAME_CATEGORY -> {
                    val from = r.params.optString("from").trim(); val to = r.params.optString("to").trim()
                    if (from.isNotEmpty() && to.isNotEmpty()) cats = cats.map { c -> if (c.name.trim().equals(from, true) && c.name != to) { effect++; c.copy(name = to) } else c }
                }
                IptvRule.DEDUPE -> {
                    val lowest = r.params.optString("keep", "best") == "lowest"
                    val groups = LinkedHashMap<String, MutableList<LiveChannel>>()
                    for (c in chans) groups.getOrPut(c.categoryId + "|" + stationKey(c.name).ifEmpty { c.streamId.toString() }) { ArrayList() }.add(c)
                    val keep = HashSet<Long>()
                    for (g in groups.values) {
                        val pick = if (g.size == 1) g[0] else if (lowest) g.minByOrNull { quality(originalName[it.streamId] ?: it.name) }!! else g.maxByOrNull { quality(originalName[it.streamId] ?: it.name) }!!
                        keep.add(pick.streamId)
                    }
                    val before = chans.size; chans = chans.filter { it.streamId in keep }; effect = before - chans.size
                }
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
            IptvRule.DEDUPE -> "Merge duplicate channels, keep the " + (if (r.params.optString("keep", "best") == "lowest") "lowest" else "best") + " quality"
            IptvRule.RENAME_CATEGORY -> "Rename category \"" + r.params.optString("from") + "\" to \"" + r.params.optString("to") + "\""
            IptvRule.HIDE_ITEMS -> "Hidden " + r.params.optString("kind", "live") + " items (" + (r.params.optJSONArray("ids")?.length() ?: 0) + ")"
            IptvRule.RENAME_ITEMS -> "Renamed " + r.params.optString("kind", "live") + " items (" + (r.params.optJSONObject("names")?.length() ?: 0) + ")"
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

/** The page's hold-OK menu creates rules, so the menu and the sorter screen are one system. */
object IptvItemEdits {
    fun hide(rules: List<IptvRule>, kind: String, id: Long): List<IptvRule> {
        val i = rules.indexOfFirst { it.type == IptvRule.HIDE_ITEMS && it.params.optString("kind", "live") == kind }
        val ids = if (i >= 0) org.json.JSONArray(rules[i].params.optJSONArray("ids")?.toString() ?: "[]") else org.json.JSONArray()
        if ((0 until ids.length()).none { ids.optString(it) == id.toString() }) ids.put(id.toString())
        val rule = IptvRule(IptvRule.HIDE_ITEMS, JSONObject().put("kind", kind).put("ids", ids))
        return if (i >= 0) rules.toMutableList().also { it[i] = rule } else rules + rule
    }

    /** An empty [name] puts the original name back. */
    fun rename(rules: List<IptvRule>, kind: String, id: Long, name: String): List<IptvRule> {
        val i = rules.indexOfFirst { it.type == IptvRule.RENAME_ITEMS && it.params.optString("kind", "live") == kind }
        val names = JSONObject(if (i >= 0) rules[i].params.optJSONObject("names")?.toString() ?: "{}" else "{}")
        if (name.isBlank()) names.remove(id.toString()) else names.put(id.toString(), name.trim())
        val rule = IptvRule(IptvRule.RENAME_ITEMS, JSONObject().put("kind", kind).put("names", names))
        return if (i >= 0) rules.toMutableList().also { it[i] = rule } else rules + rule
    }
}

/** "My lists": named collections of live channels the user builds from the page's menu, kept per account. */
class IptvLists(private val store: com.servermanagerportal.mediaplayer.data.KeyValueWriter, private val accountId: String) {
    private fun key() = "iptv.lists.$accountId"
    private fun read(): JSONObject = try { JSONObject(store.get(key()) ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun write(o: JSONObject) { if (o.length() == 0) store.remove(key()) else store.put(key(), o.toString()) }
    fun names(): List<String> = read().keys().asSequence().toList().sortedBy { it.lowercase() }
    fun ids(name: String): List<Long> = read().optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).toLongOrNull() } } ?: emptyList()
    fun contains(name: String, id: Long) = id in ids(name)
    fun create(name: String) { val n = name.trim(); if (n.isEmpty()) return; val o = read(); if (!o.has(n)) { o.put(n, org.json.JSONArray()); write(o) } }
    fun add(name: String, id: Long) { val n = name.trim(); if (n.isEmpty()) return; val o = read(); val a = o.optJSONArray(n) ?: org.json.JSONArray(); if (ids(n).contains(id)) return; a.put(id.toString()); o.put(n, a); write(o) }
    fun remove(name: String, id: Long) { val o = read(); val a = o.optJSONArray(name) ?: return; o.put(name, org.json.JSONArray((0 until a.length()).map { a.optString(it) }.filter { it != id.toString() })); write(o) }
    fun delete(name: String) { val o = read(); o.remove(name); write(o) }
    fun rename(old: String, new: String) { val n = new.trim(); if (n.isEmpty() || n == old) return; val o = read(); val a = o.optJSONArray(old) ?: return; o.remove(old); o.put(n, a); write(o) }
    fun toJson(): JSONObject = read()
    fun replaceAll(o: JSONObject) = write(o)
}

/** Rules and lists as one text file, so they can be copied to another device. No logins, no server address. */
object IptvSorterFile {
    fun encode(rules: List<IptvRule>, lists: JSONObject): String = JSONObject().put("format", "streampilot-iptv-sorter").put("version", 1).put("rules", org.json.JSONArray(rules.map { it.toJson() })).put("lists", lists).toString(2)
    /** Null when the text is not such a file. */
    fun decode(text: String): Pair<List<IptvRule>, JSONObject>? = try {
        val o = JSONObject(text)
        if (o.optString("format") != "streampilot-iptv-sorter") null
        else IptvRule.listFromJson(o.optJSONArray("rules")?.toString()) to (o.optJSONObject("lists") ?: JSONObject())
    } catch (_: Exception) { null }
}
