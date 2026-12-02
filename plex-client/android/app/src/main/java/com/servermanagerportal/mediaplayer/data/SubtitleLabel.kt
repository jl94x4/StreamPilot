package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/** Kotlin port of lib/media-player/subtitleLabel.js. */
object SubtitleLabel {
    private val formats = mapOf(
        "pgs" to "PGS", "hdmv" to "PGS", "hdmv_pgs_subtitle" to "PGS",
        "srt" to "SRT", "subrip" to "SRT", "ass" to "ASS", "ssa" to "SSA",
        "vobsub" to "VobSub", "dvd_subtitle" to "VobSub", "dvdsub" to "VobSub",
        "mov_text" to "TX3G", "tx3g" to "TX3G", "webvtt" to "VTT", "vtt" to "VTT",
        "smi" to "SMI", "eia_608" to "CC", "eia_708" to "CC",
    )

    private fun first(vararg v: Any?): Any? = v.firstOrNull { Js.truthy(it) }

    fun formatName(codec: Any?): String {
        val raw = Js.str(codec).trim().lowercase()
        if (raw.isEmpty()) return ""
        return formats[raw] ?: raw.uppercase()
    }

    /** Plex may put the format in codec, format, or the Matroska codecID (S_HDMV/PGS). */
    fun codecFromStream(stream: JSONObject?): String {
        val codec = Js.str(first(stream?.opt("codec"), stream?.opt("format"))).trim().lowercase()
        if (codec.isNotEmpty()) {
            if (codec.contains("pgs") || codec == "hdmv") return "pgs"
            return codec
        }
        val id = Js.str(first(stream?.opt("codecID"), stream?.opt("codecId"))).lowercase()
        if (Regex("pgs|hdmv").containsMatchIn(id)) return "pgs"
        if (Regex("vobsub|dvd").containsMatchIn(id)) return "vobsub"
        if (Regex("\\bass\\b|\\bssa\\b").containsMatchIn(id)) return "ass"
        if (Regex("utf-?8|subrip|\\bsrt\\b").containsMatchIn(id)) return "srt"
        if (Regex("webvtt|\\bvtt\\b").containsMatchIn(id)) return "vtt"
        if (Regex("dvb").containsMatchIn(id)) return "dvbsub"
        if (Regex("mov_text|tx3g").containsMatchIn(id)) return "tx3g"
        return ""
    }

    /** Plex streamType 3, or a row whose codec / codecID is a subtitle format. */
    fun isSubtitleStreamRow(stream: JSONObject?): Boolean {
        val raw = stream?.opt("streamType").takeUnless { Js.isNullish(it) } ?: stream?.opt("StreamType")
        val type = Js.number(raw)
        if (type == 3.0) return true
        if (type == 1.0 || type == 2.0) return false
        val codec = codecFromStream(stream)
        return Regex("^(pgs|hdmv|vobsub|dvd|dvb|ass|ssa|srt|subrip|webvtt|vtt|mov_text|tx3g)", RegexOption.IGNORE_CASE).containsMatchIn(codec) ||
            Regex("pgs|vobsub|hdmv", RegexOption.IGNORE_CASE).containsMatchIn(Js.str(first(stream?.opt("codecID"), stream?.opt("codecId"))))
    }

    /** "English Forced (PGS)": Plex's display title with Forced and the format added when the server left them out. */
    fun trackLabel(stream: JSONObject?): String {
        val display = Js.str(first(stream?.opt("displayTitle"), stream?.opt("extendedDisplayTitle"))).trim()
        val language = Js.str(first(stream?.opt("language"), stream?.opt("languageTag"), stream?.opt("languageCode"))).trim()
        val format = formatName(codecFromStream(stream).ifEmpty { Js.str(stream?.opt("codec")) })
        val f = stream?.opt("forced")
        val forced = f == true || (f is Number && f.toDouble() == 1.0) || f == "1"
        val stripped = Regex("\\s*\\(([^)]*)\\)\\s*$").replace(display) { m ->
            if (format.isNotEmpty() && m.groupValues[1].lowercase().contains(format.lowercase())) "" else m.value
        }.trim()
        var base = stripped.ifEmpty { language }.ifEmpty { "Subtitle" }
        if (forced && !Regex("forced", RegexOption.IGNORE_CASE).containsMatchIn(base)) base = "$base Forced"
        return if (format.isNotEmpty()) "$base ($format)" else base
    }
}
