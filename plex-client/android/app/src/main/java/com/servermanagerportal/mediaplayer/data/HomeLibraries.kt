package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * Home libraries (hearts), ported from media-player/homeLibraries.ts. Home is what is pinned on the Plex server;
 * a library marked false just has its pinned rows left out. Keys are `serverId::sectionId`; missing or true = shown.
 */
object HomeLibraries {
    private val keyRe = Regex("^[^:\\s]+::\\d+$")
    private val alwaysKeptRe = Regex("continue\\s*watch|ondeck|on[.\\s_-]?deck|in[.\\s_-]?progress|because|playlist", RegexOption.IGNORE_CASE)

    fun homeLibraryKey(serverId: Any?, sectionKey: Any?): String {
        val server = Js.str(serverId).trim()
        val section = Js.strNullish(sectionKey).split("::").last().replace(Regex("\\D"), "")
        return if (server.isNotEmpty() && section.isNotEmpty()) "$server::$section" else ""
    }

    /** `normalizeHomeLibraryPicks`: only boolean values under well-formed keys, at most 400 entries. */
    fun normalizePicks(raw: Any?): Map<String, Boolean> {
        val o = raw as? JSONObject ?: return emptyMap()
        val out = LinkedHashMap<String, Boolean>()
        for (key in o.keys().asSequence().take(400)) {
            val v = o.opt(key)
            if (keyRe.matches(key) && v is Boolean) out[key] = v
        }
        return out
    }

    fun shown(picks: Map<String, Boolean>, serverId: Any?, sectionKey: Any?): Boolean {
        val key = homeLibraryKey(serverId, sectionKey)
        return key.isEmpty() || picks[key] != false
    }

    private fun sectionFromPath(text: String): String =
        listOf("/library/sections/(\\d+)/", "/hubs/sections/(\\d+)", "[?&](?:sectionID|sectionId)=(\\d+)", "recentlyadded\\.(\\d+)")
            .firstNotNullOfOrNull { Regex(it, RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1) } ?: ""

    /** `hubLibrarySection`: the library a row belongs to: stamped id, list path, else the clear majority of items. "" when mixed. */
    fun hubLibrarySection(hub: JSONObject): String {
        val stamped = Js.strNullish(hub.opt("librarySectionID")).split("::").last().replace(Regex("\\D"), "")
        if (stamped.isNotEmpty()) return stamped
        val fromPath = sectionFromPath("${Js.str(hub.opt("hubKey"))} ${Js.str(hub.opt("identifier"))}")
        if (fromPath.isNotEmpty()) return fromPath
        val items = Js.list(hub.opt("items"))
        val counts = LinkedHashMap<String, Int>()
        for (item in items) {
            val id = Js.strNullish(item.opt("librarySectionID")).replace(Regex("\\D"), "")
            if (id.isNotEmpty()) counts[id] = (counts[id] ?: 0) + 1
        }
        var best = ""
        var most = 0
        for ((id, count) in counts) if (count > most) { best = id; most = count }
        return if (best.isNotEmpty() && most * 2 > items.size) best else ""
    }

    /** `homeHubHiddenByPicks`: true when the user un-hearted the library this row comes from. */
    fun hiddenByPicks(hub: JSONObject, picks: Map<String, Boolean>): Boolean {
        if (picks.isEmpty() || alwaysKeptRe.containsMatchIn("${Js.str(hub.opt("identifier"))} ${Js.str(hub.opt("title"))}")) return false
        val section = hubLibrarySection(hub)
        if (section.isEmpty()) return false
        val serverId = Js.first(hub.opt("serverId"), Js.list(hub.opt("items")).firstOrNull()?.opt("serverId")) ?: ""
        return !shown(picks, serverId, section)
    }

    /** `applyHomeLibraryPicks`: rows of un-hearted libraries are left out. */
    fun apply(hubs: List<JSONObject>, picks: Map<String, Boolean>, serverId: String): List<JSONObject> {
        if (picks.isEmpty()) return hubs
        return hubs.filter { hub ->
            val h = if (Js.truthy(hub.opt("serverId"))) hub else JSONObject(hub.toString()).put("serverId", serverId)
            !hiddenByPicks(h, picks)
        }
    }
}
