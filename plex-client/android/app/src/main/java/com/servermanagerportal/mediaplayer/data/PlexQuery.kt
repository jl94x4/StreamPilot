package com.servermanagerportal.mediaplayer.data

import java.net.URLDecoder
import java.net.URLEncoder

/** Ordered query string with `URLSearchParams` semantics (form encoding; set replaces the first and drops the rest). */
class PlexQuery(private val pairs: MutableList<Pair<String, String>> = mutableListOf()) {
    fun get(name: String): String? = pairs.firstOrNull { it.first == name }?.second

    fun set(name: String, value: String) {
        val i = pairs.indexOfFirst { it.first == name }
        if (i < 0) { pairs.add(name to value); return }
        pairs[i] = name to value
        var j = pairs.size - 1
        while (j > i) { if (pairs[j].first == name) pairs.removeAt(j); j-- }
    }

    fun remove(name: String) { pairs.removeAll { it.first == name } }

    val isEmpty: Boolean get() = pairs.isEmpty()

    override fun toString(): String = pairs.joinToString("&") { "${enc(it.first)}=${enc(it.second)}" }

    companion object {
        fun parse(raw: String): PlexQuery {
            val list = mutableListOf<Pair<String, String>>()
            for (part in raw.removePrefix("?").split('&')) {
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                val k = if (eq < 0) part else part.substring(0, eq)
                val v = if (eq < 0) "" else part.substring(eq + 1)
                list.add(URLDecoder.decode(k, "UTF-8") to URLDecoder.decode(v, "UTF-8"))
            }
            return PlexQuery(list)
        }

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    }
}
