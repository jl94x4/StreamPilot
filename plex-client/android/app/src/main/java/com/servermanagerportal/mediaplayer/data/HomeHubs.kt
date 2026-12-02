package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Hub identity and merge helpers for Home, ported from plexDirect.ts. A hub is the JSON the JS builds:
 * title, identifier, items (array of mapped items), hubKey, labels, heroRow, randomOrder, collectionRatingKey, serverId.
 * Keys the JS leaves `undefined` are left out here, as `JSON.stringify` would.
 */
object HomeHubs {
    private val continueRe = Regex("continue\\s*watch|ondeck|on[.\\s_-]?deck|in[.\\s_-]?progress", RegexOption.IGNORE_CASE)
    private val becauseIdRe = Regex("^because:", RegexOption.IGNORE_CASE)
    private val becauseTitleRe = Regex("because you watched", RegexOption.IGNORE_CASE)
    private val playlistRe = Regex("playlist", RegexOption.IGNORE_CASE)
    private val recentIdRe = Regex("^recentlyadded\\.", RegexOption.IGNORE_CASE)
    private val heroLabelRe = Regex("^(hero|heros|heroes)$", RegexOption.IGNORE_CASE)
    private val toolLabelRe = Regex("^(kometa|pmm|overlay|trending|collexions|network|streaming)$", RegexOption.IGNORE_CASE)

    private fun s(h: JSONObject, k: String) = Js.str(h.opt(k))
    private fun itemsOf(h: JSONObject): List<JSONObject> = Js.list(h.opt("items"))
    private fun itemCount(h: JSONObject) = (h.opt("items") as? JSONArray)?.length() ?: 0

    fun continueHub(hub: JSONObject) = continueRe.containsMatchIn("${s(hub, "identifier")} ${s(hub, "title")}")

    fun becauseHub(hub: JSONObject) = becauseIdRe.containsMatchIn(s(hub, "identifier")) || becauseTitleRe.containsMatchIn(s(hub, "title"))

    fun playlistHomeHub(hub: JSONObject) = playlistRe.containsMatchIn("${s(hub, "identifier")} ${s(hub, "title")}")

    fun contentHomeHub(hub: JSONObject) = itemCount(hub) > 0 && !continueHub(hub) && !becauseHub(hub) && !playlistHomeHub(hub)

    /** Per-library Recently Added the app invents when Plex sent no pins. Not a pin. */
    fun syntheticRecentHub(hub: JSONObject) = recentIdRe.containsMatchIn(s(hub, "identifier"))

    fun realPinnedHub(hub: JSONObject) = contentHomeHub(hub) && !syntheticRecentHub(hub)

    fun isReservedHomeMergeLabel(value: Any?): Boolean {
        val tag = Js.str(value).trim()
        if (tag.isEmpty()) return true
        if (heroLabelRe.matches(tag)) return true
        return toolLabelRe.matches(tag)
    }

    /** `hubShellKey`: hubIdentifier is often shared across every pin, so key and title are part of it. */
    fun hubShellKey(hub: JSONObject): String {
        val id = Js.str(hub.opt("hubIdentifier")).trim().lowercase()
        val key = Js.str(Js.first(hub.opt("key"), hub.opt("hubKey"))).trim().lowercase()
        val title = Js.str(hub.opt("title")).trim().lowercase()
        return listOf(id, key, title).filter { it.isNotEmpty() }.joinToString("|")
    }

    fun uniqueHubShells(vararg lists: List<JSONObject>): List<JSONObject> {
        val seen = HashSet<String>()
        val out = mutableListOf<JSONObject>()
        for (list in lists) for (hub in list) {
            val key = hubShellKey(hub)
            if (key.isEmpty() || !seen.add(key)) continue
            out.add(hub)
        }
        return out
    }

    /** `uniquifyHubs`: a repeated identifier gets `:index` appended; a missing one becomes `hub-index`. */
    fun uniquifyHubs(rows: List<JSONObject>): List<JSONObject> {
        val seen = HashSet<String>()
        return rows.mapIndexed { index, hub ->
            var id = Js.first(hub.opt("identifier"))?.let { Js.str(it) } ?: "hub-$index"
            if (id in seen) id = "$id:$index"
            seen.add(id)
            copy(hub).put("identifier", id)
        }
    }

    /** `mergeHomeHubs`: primary rows, then extra rows whose identifier / title is new and that have items. */
    fun mergeHomeHubs(primary: List<JSONObject>, extra: List<JSONObject>): List<JSONObject> {
        fun id(h: JSONObject) = Js.str(Js.first(h.opt("identifier"), h.opt("title"))).trim().lowercase()
        val seen = primary.map { id(it) }.filter { it.isNotEmpty() }.toHashSet()
        val out = primary.toMutableList()
        for (hub in extra) {
            val key = id(hub)
            if (key.isEmpty() || key in seen || itemCount(hub) == 0) continue
            seen.add(key)
            out.add(hub)
        }
        return out
    }

    /**
     * `dropRepeatTitles`: one copy of each title (by Plex guid) in a row, from the earliest server in [serverOrder],
     * in the place the title first shows. Continue Watching rows are left alone.
     */
    fun dropRepeatTitles(hub: JSONObject, serverOrder: List<String>): JSONObject {
        val items = itemsOf(hub)
        if (items.size < 2 || continueHub(hub)) return hub
        fun rank(i: JSONObject): Int {
            val at = serverOrder.indexOf(Js.str(i.opt("serverId")))
            return if (at < 0) serverOrder.size else at
        }
        fun guid(i: JSONObject) = Js.str(i.opt("plexGuid")).trim()
        val best = HashMap<String, JSONObject>()
        items.forEach { i ->
            val g = guid(i)
            if (g.isEmpty()) return@forEach
            val kept = best[g]
            if (kept == null || rank(i) < rank(kept)) best[g] = i
        }
        val placed = HashSet<String>()
        val out = mutableListOf<JSONObject>()
        items.forEach { i ->
            val g = guid(i)
            if (g.isEmpty()) { out.add(i); return@forEach }
            if (!placed.add(g)) return@forEach
            out.add(best[g] ?: i)
        }
        val same = out.size == items.size && out.indices.all { out[it] === items[it] }
        return if (same) hub else copy(hub).put("items", JSONArray(out))
    }

    private fun copy(o: JSONObject) = JSONObject(o.toString())

    private fun shuffle(rows: List<JSONObject>): List<JSONObject> = rows.shuffled()

    /** `mergeHubItemLists`: the group's items in order, de-duplicated by dedupeKey / ratingKey, under the first hub's fields. */
    fun mergeHubItemLists(
        group: List<JSONObject>,
        title: String? = null,
        randomOrder: Boolean = false,
        shuffler: (List<JSONObject>) -> List<JSONObject> = ::shuffle,
    ): JSONObject {
        val seen = HashSet<String>()
        val items = mutableListOf<JSONObject>()
        group.forEach { hub ->
            itemsOf(hub).forEach { item ->
                val id = Js.str(Js.first(item.opt("dedupeKey"), item.opt("ratingKey")))
                if (id.isEmpty() || !seen.add(id)) return@forEach
                items.add(item)
            }
        }
        val out = copy(group[0])
        if (title != null) out.put("title", title)
        if (group.any { Js.truthy(it.opt("heroRow")) }) out.put("heroRow", true) else out.remove("heroRow")
        if (randomOrder) out.put("randomOrder", true) else out.remove("randomOrder")
        out.put("items", JSONArray(if (randomOrder) shuffler(items) else items))
        return out
    }

    private fun labelsOf(h: JSONObject): List<String> = (h.opt("labels") as? JSONArray)?.let { a -> (0 until a.length()).map { Js.str(a.opt(it)) } } ?: emptyList()

    /** `mergeSameLabelHubs`: collections sharing a non-reserved Plex Label become one row titled with that label. */
    fun mergeSameLabelHubs(
        rows: List<JSONObject>,
        shuffler: (List<JSONObject>) -> List<JSONObject> = ::shuffle,
    ): List<JSONObject> {
        class Stat(var count: Int, val display: String)
        val stats = LinkedHashMap<String, Stat>()
        rows.forEach { hub ->
            val seenOnHub = HashSet<String>()
            labelsOf(hub).forEach { raw ->
                val display = raw.trim()
                if (display.isEmpty() || isReservedHomeMergeLabel(display)) return@forEach
                val key = display.lowercase()
                if (!seenOnHub.add(key)) return@forEach
                val cur = stats.getOrPut(key) { Stat(0, display) }
                cur.count += 1
            }
        }
        val shared = stats.filter { it.value.count >= 2 }.keys
        if (shared.isEmpty()) return rows

        fun mergeKey(hub: JSONObject): String {
            val candidates = labelsOf(hub).map { it.trim() }
                .filter { it.isNotEmpty() && !isReservedHomeMergeLabel(it) }
                .map { it.lowercase() }.filter { it in shared }
                .sortedWith { a, b ->
                    val byCount = (stats[b]?.count ?: 0) - (stats[a]?.count ?: 0)
                    if (byCount != 0) byCount else a.compareTo(b)
                }
            return candidates.firstOrNull() ?: ""
        }

        val order = mutableListOf<Pair<Boolean, Any>>() // (isHub, index or key)
        val groups = LinkedHashMap<String, MutableList<JSONObject>>()
        rows.forEachIndexed { index, hub ->
            val key = mergeKey(hub)
            if (key.isEmpty()) { order.add(true to index); return@forEachIndexed }
            if (!groups.containsKey(key)) { groups[key] = mutableListOf(); order.add(false to key) }
            groups[key]!!.add(hub)
        }
        return order.mapNotNull { (isHub, ref) ->
            if (isHub) return@mapNotNull rows[ref as Int]
            val group = groups[ref as String] ?: emptyList()
            if (group.size < 2) return@mapNotNull group.firstOrNull()
            val random = group.any { Js.truthy(it.opt("randomOrder")) }
            val display = stats[ref]?.display ?: Js.str(group[0].opt("title")).ifEmpty { ref }
            val labels = JSONArray(group.flatMap { labelsOf(it) }.map { it.trim() }.filter { it.isNotEmpty() }.distinct())
            mergeHubItemLists(group, display, random, shuffler)
                .put("labels", labels)
                .put("identifier", "label:$ref")
                .put("collectionRatingKey", group.firstOrNull { Js.truthy(it.opt("collectionRatingKey")) }?.opt("collectionRatingKey") ?: JSONObject.NULL)
                .put("hubKey", group.firstOrNull { Js.truthy(it.opt("hubKey")) }?.opt("hubKey") ?: JSONObject.NULL)
        }
    }

    /** `mergeSameTitleHubs`: rows with the same title (case-insensitive) become one; rows with no title are dropped. */
    fun mergeSameTitleHubs(
        rows: List<JSONObject>,
        shuffler: (List<JSONObject>) -> List<JSONObject> = ::shuffle,
    ): List<JSONObject> {
        val order = mutableListOf<String>()
        val groups = HashMap<String, MutableList<JSONObject>>()
        rows.forEach { hub ->
            val key = Js.str(hub.opt("title")).trim().lowercase()
            if (key.isEmpty()) return@forEach
            if (!groups.containsKey(key)) { groups[key] = mutableListOf(); order.add(key) }
            groups[key]!!.add(hub)
        }
        return order.map { key ->
            val group = groups[key]!!
            val random = group.any { Js.truthy(it.opt("randomOrder")) }
            if (group.size == 1) {
                val hub = group[0]
                if (!random || itemCount(hub) < 2) hub
                else copy(hub).put("items", JSONArray(shuffler(itemsOf(hub))))
            } else {
                mergeHubItemLists(group, null, random, shuffler)
            }
        }
    }
}
