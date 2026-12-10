package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * Settings library order applied to Home rows, ported from media-player/playerSettings.ts
 * (`normalizeLibraryNavOrder`, `applyLibraryNavOrder`, `classifyPlayerHomeHub`, `applyLibraryNavOrderToHubs`).
 * Continue Watching stays first, because-you-watched and playlists go last, typed rows follow the library order.
 */
object LibraryNavOrder {
    private val bareKeyRe = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val multiKeyRe = Regex("^[A-Za-z0-9._-]{1,64}::\\d{1,16}$")

    private fun bare(v: Any?) = Js.strNullish(v).split("::").last().replace(Regex("\\D"), "")

    fun isLibraryKey(id: String) = bareKeyRe.matches(id) || multiKeyRe.matches(id)

    fun normalize(raw: List<Any?>?): List<String> {
        if (raw == null) return emptyList()
        val seen = HashSet<String>()
        val out = mutableListOf<String>()
        for (v in raw) {
            val id = Js.str(v).trim()
            if (!isLibraryKey(id) || !seen.add(id)) continue
            out.add(id)
        }
        return out.take(40)
    }

    /** `applyLibraryNavOrder`: libraries in the saved order (matched by key, else bare section id), the rest after. */
    fun applyToLibraries(libraries: List<JSONObject>, order: List<String>): List<JSONObject> {
        val list = libraries.filter { Js.str(it.opt("key")).trim().isNotEmpty() }
        val byKey = LinkedHashMap<String, JSONObject>()
        list.forEach { byKey.putIfAbsent(Js.str(it.opt("key")), it) }
        val byBare = LinkedHashMap<String, JSONObject>()
        list.forEach { row -> bare(row.opt("key")).takeIf { it.isNotEmpty() }?.let { byBare.putIfAbsent(it, row) } }
        val seen = HashSet<String>()
        val out = mutableListOf<JSONObject>()
        for (key in normalize(order)) {
            val b = key.split("::").last().replace(Regex("\\D"), "")
            val row = byKey[key] ?: (if (b.isNotEmpty()) byBare[b] else null) ?: continue
            if (!seen.add(Js.str(row.opt("key")))) continue
            out.add(row)
        }
        for (row in list) {
            if (!seen.add(Js.str(row.opt("key")))) continue
            out.add(row)
        }
        return out
    }

    private fun mediaType(value: Any?): String? = when (Js.str(value).trim().lowercase()) {
        "show", "tv", "episode", "season" -> "show"
        "artist", "album", "track", "music", "audio" -> "artist"
        "movie", "film" -> "movie"
        else -> null
    }

    private fun identifierCore(identifier: String): String {
        val low = identifier.trim().lowercase()
        if (!low.contains(':')) return low
        return if (Regex(":(?:movie|film|tv|show|artist|music|album)\\.").containsMatchIn(low)) low.replaceFirst(Regex("^[^:]+:"), "") else low
    }

    private val continueRe = Regex("continue\\s*watch|ondeck|on[.\\s_-]?deck|in[.\\s_-]?progress")
    private val becauseRe = Regex("because\\s+you\\s+watched")
    private val movieIdRe = Regex("(^|[.\\s_-])(movie|film)([.\\s_-]|$)")
    private val showIdRe = Regex("(^|[.\\s_-])(tv|show)([.\\s_-]|$)")
    private val seriesRe = Regex("\\b(series|episode)\\b")
    private val artistIdRe = Regex("(^|[.\\s_-])(music|artist|album|track|audio)([.\\s_-]|$)")

    /** `classifyPlayerHomeHub`. */
    fun classify(hub: JSONObject): String {
        val identifier = Js.str(hub.opt("identifier"))
        val idLower = identifierCore(identifier)
        val blob = "$identifier ${Js.str(hub.opt("title"))}".lowercase()
        if (continueRe.containsMatchIn(blob)) return "continueWatching"
        if (becauseRe.containsMatchIn(blob) || identifier.startsWith("because:") || Regex("^[^:]+:because:").containsMatchIn(identifier)) return "becauseYouWatched"
        if (Js.truthy(hub.opt("playlistRatingKey")) || blob.contains("playlist")) return "playlist"
        if (Regex("^(movie|film)\\.").containsMatchIn(idLower) || movieIdRe.containsMatchIn(idLower)) return "movie"
        if (Regex("^(tv|show)\\.").containsMatchIn(idLower) || showIdRe.containsMatchIn(idLower) || seriesRe.containsMatchIn(blob)) return "show"
        if (Regex("^(artist|music|album)\\.").containsMatchIn(idLower) || artistIdRe.containsMatchIn(idLower)) return "artist"
        val counts = linkedMapOf("movie" to 0, "show" to 0, "artist" to 0)
        for (item in Js.list(hub.opt("items"))) mediaType(item.opt("type"))?.let { counts[it] = counts.getValue(it) + 1 }
        val top = counts.entries.sortedByDescending { it.value }.first()
        if (top.value > 0) return top.key
        if (artistIdRe.containsMatchIn(blob)) return "artist"
        if (movieIdRe.containsMatchIn(blob)) return "movie"
        if (showIdRe.containsMatchIn(blob)) return "show"
        return "other"
    }

    private fun hubSection(hub: JSONObject): String = HomeLibraries.hubLibrarySection(hub)

    /** `applyLibraryNavOrderToHubs`. */
    fun applyToHubs(hubs: List<JSONObject>, libraries: List<JSONObject>, order: List<String>): List<JSONObject> {
        if (hubs.size < 2) return hubs
        val ordered = applyToLibraries(libraries, order)
        if (ordered.isEmpty()) return hubs
        val libraryRank = HashMap<String, Int>()
        val typeRank = HashMap<String, Int>()
        ordered.forEachIndexed { index, library ->
            val key = Js.str(library.opt("key")).trim()
            val b = bare(key)
            if (key.isNotEmpty()) libraryRank[key] = index
            if (b.isNotEmpty()) libraryRank[b] = index
            mediaType(library.opt("type"))?.let { typeRank.putIfAbsent(it, index) }
        }
        fun rank(hub: JSONObject, index: Int): Triple<Int, Int, Int> {
            val kind = classify(hub)
            if (kind == "continueWatching") return Triple(-2, 0, index)
            if (kind == "becauseYouWatched") return Triple(2, 0, index)
            if (kind == "playlist") return Triple(1, 0, index)
            val section = hubSection(hub)
            if (section.isNotEmpty() && libraryRank.containsKey(section)) return Triple(0, libraryRank.getValue(section), index)
            if (kind != "other" && typeRank.containsKey(kind)) return Triple(0, typeRank.getValue(kind), index)
            return Triple(1, 1, index)
        }
        return hubs.mapIndexed { i, h -> h to rank(h, i) }
            .sortedWith(compareBy({ it.second.first }, { it.second.second }, { it.second.third }))
            .map { it.first }
    }
}
