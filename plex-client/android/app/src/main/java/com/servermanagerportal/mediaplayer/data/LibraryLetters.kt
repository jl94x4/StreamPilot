package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The A-Z side of the Browse grid (stage 3 of the native Library), ported from MediaPlayerLibrary.tsx: which letter a title is
 * filed under, the bar's letters, and which one is marked. The filter option lists the sheet shows already come from the
 * Kotlin route `GET /libraries/{key}/filters`, so only the letter rules are new here.
 */
object LibraryLetters {
    /** `STATIC_ALPHA`: the bar before the library's own letters have loaded. */
    val STATIC: List<Pair<String, String>> = listOf("#" to "#") + ('A'..'Z').map { it.toString() to it.toString() }

    private val article = Regex("^(the|a|an)\\s+", RegexOption.IGNORE_CASE)

    /** `browseLetterOf`: Plex title sort files "The Matrix" under M; anything that is not A-Z is "#". */
    fun letterOf(title: String?): String {
        val ch = Js.str(title).trim().replace(article, "").take(1).uppercase()
        return if (ch.length == 1 && ch[0] in 'A'..'Z') ch else "#"
    }

    /** The bar's `{key, title}` rows: the library's own `letters` list, else the static A-Z. */
    fun bar(letters: JSONArray?): List<Pair<String, String>> {
        val own = (0 until (letters?.length() ?: 0)).mapNotNull { letters!!.optJSONObject(it) }
            .map { Js.str(it.opt("key")) to Js.str(Js.first(it.opt("title"), it.opt("key"))) }
        return own.ifEmpty { STATIC }
    }

    /** `markedLetter`: the letter the scroll is on, else the title of the letter jumped to (by key), else the key itself. */
    fun marked(scrollLetter: String, jumpKey: String, bar: List<Pair<String, String>>): String =
        scrollLetter.ifEmpty { if (jumpKey.isEmpty()) "" else bar.firstOrNull { it.first == jumpKey }?.second ?: jumpKey }.uppercase()

    fun barJson(bar: List<Pair<String, String>>): JSONArray = JSONArray(bar.map { JSONObject().put("key", it.first).put("title", it.second) })
}
