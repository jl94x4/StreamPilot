package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * A library's Browse state (sort, the facet filters, the unwatched / in-progress / HDR / duplicate switches, the movie media
 * filters) as the query the library route takes: the Kotlin port of `libraryQueryParams` (api.ts), so the native Library can
 * hold the state itself (stage 3 of the native Library) instead of being sent a ready-made query.
 * The state is the same object the page keeps per library (`LibraryBrowseState`): `{sort, genre, ..., unwatched, inProgress, hdr, duplicate, media: {...}}`.
 */
object LibraryQueryState {
    /** `LIBRARY_MEDIA_FILTER_KEYS` (types.ts). */
    val MEDIA_KEYS = listOf("videoCodec", "audioCodec", "audioLayout", "bitrate", "dovi", "hdr10plus", "atmos")

    /** The text facets, in the order the page adds them to the query. */
    val FACETS = listOf(
        "genre", "decade", "year", "contentRating", "resolution", "studio", "network", "country", "collection",
        "audioLanguage", "subtitleLanguage", "actor", "director", "writer", "producer", "label",
    )

    /** The query for [state]; [letter] (A-Z jump, "" for none) is the only part that is not in the saved state. */
    fun query(state: JSONObject, letter: String = ""): Map<String, String> {
        val q = LinkedHashMap<String, String>()
        val media = state.optJSONObject("media")
        for (key in MEDIA_KEYS) {
            val v = Js.str(media?.opt(key)).trim()
            if (v.isNotEmpty()) q[key] = v
        }
        fun text(key: String) { val v = Js.str(state.opt(key)); if (v.isNotEmpty()) q[key] = v }
        text("sort")
        for (key in FACETS) text(key)
        if (state.optBoolean("inProgress", false)) q["inProgress"] = "1"
        else if (state.optBoolean("unwatched", false)) q["unwatched"] = "1"
        if (state.optBoolean("hdr", false)) q["hdr"] = "1"
        if (state.optBoolean("duplicate", false)) q["duplicate"] = "1"
        if (letter.isNotEmpty()) q["letter"] = letter
        return q
    }
}
