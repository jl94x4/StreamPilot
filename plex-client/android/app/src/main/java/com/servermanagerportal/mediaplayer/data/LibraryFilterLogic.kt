package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * What a pick in the Library's Sort / Filters sheet does to the browse state (stage 4c of the native Library), ported from
 * MediaPlayerLibrary.tsx: the rules that were scattered over its `onChange` handlers (decade and year exclude each other,
 * unwatched and in progress exclude each other, a picked sort flips when it is picked again, the media filters live in
 * `media`). Pure: state in, new state out; [LibraryStates] holds the result.
 */
object LibraryFilterLogic {
    /** Filter groups that sit at the top level of the state (the rest of the groups, the media filters, sit in `media`). */
    private val TOP_GROUPS = LibraryQueryState.FACETS.toSet()
    private val MEDIA_GROUPS = setOf("bitrate", "videoCodec", "audioCodec", "audioLayout")
    private val MEDIA_TOGGLES = setOf("dovi", "hdr10plus", "atmos")

    private fun copy(state: JSONObject) = JSONObject(state.toString())

    private fun setMedia(state: JSONObject, key: String, value: String) {
        val media = state.optJSONObject("media") ?: JSONObject().also { state.put("media", it) }
        if (value.isEmpty()) media.remove(key) else media.put(key, value)
    }

    private fun sortBase(sort: String) = sort.replace(Regex(":(asc|desc)$"), "")

    /** A group's value picked ("" = All). Decade and year clear each other. */
    fun pick(state: JSONObject, group: String, value: String): JSONObject {
        val next = copy(state)
        when (group) {
            in MEDIA_GROUPS -> setMedia(next, group, value)
            in TOP_GROUPS -> next.put(group, value)
            else -> return next
        }
        if (group == "decade" && value.isNotEmpty()) next.put("year", "")
        if (group == "year" && value.isNotEmpty()) next.put("decade", "")
        return next
    }

    /** A switch flipped. Unwatched and in progress exclude each other; Dolby Vision / HDR10+ / Atmos live in `media` as "1". */
    fun toggle(state: JSONObject, id: String): JSONObject {
        val next = copy(state)
        when (id) {
            "unwatched" -> { next.put("unwatched", !state.optBoolean("unwatched", false)); next.put("inProgress", false) }
            "inProgress" -> { next.put("inProgress", !state.optBoolean("inProgress", false)); next.put("unwatched", false) }
            "hdr" -> next.put("hdr", !state.optBoolean("hdr", false))
            "duplicates", "duplicate" -> next.put("duplicate", !state.optBoolean("duplicate", false))
            in MEDIA_TOGGLES -> setMedia(next, id, if (state.optJSONObject("media")?.optString(id) == "1") "" else "1")
        }
        return next
    }

    /** A sort picked: the selected sort again flips its direction (Title flips back to ascending), a new one is taken as given. */
    fun sort(state: JSONObject, value: String): JSONObject {
        val next = copy(state)
        val current = Js.str(state.opt("sort")).ifEmpty { "titleSort" }
        next.put("sort", if (sortBase(value) == sortBase(current)) {
            val base = sortBase(current)
            if (current.endsWith(":desc")) { if (base == "titleSort") "titleSort" else "$base:asc" } else "$base:desc"
        } else value)
        return next
    }

    /** Clear all: every group and switch and the media filters, not the sort. */
    fun clear(state: JSONObject): JSONObject {
        val next = copy(state)
        for (g in LibraryQueryState.FACETS) if (next.has(g)) next.put(g, "")
        for (t in listOf("unwatched", "inProgress", "hdr", "duplicate")) next.put(t, false)
        next.put("media", JSONObject())
        return next
    }

    /** How many filters are on (the Filters button's count): groups with a value plus switches that are on. */
    fun activeCount(state: JSONObject): Int {
        var n = LibraryQueryState.FACETS.count { Js.str(state.opt(it)).isNotEmpty() }
        n += listOf("unwatched", "inProgress", "hdr", "duplicate").count { state.optBoolean(it, false) }
        val media = state.optJSONObject("media")
        if (media != null) n += (MEDIA_GROUPS + MEDIA_TOGGLES).count { Js.str(media.opt(it)).isNotEmpty() }
        return n
    }

    /** Apply one sheet action `{kind: "pick"|"toggle"|"sort"|"clear", id?, value?}`. */
    fun apply(state: JSONObject, action: JSONObject): JSONObject = when (action.optString("kind")) {
        "pick" -> pick(state, action.optString("id"), action.optString("value"))
        "toggle" -> toggle(state, action.optString("id"))
        "sort" -> sort(state, action.optString("value"))
        "clear" -> clear(state)
        else -> copy(state)
    }
}
