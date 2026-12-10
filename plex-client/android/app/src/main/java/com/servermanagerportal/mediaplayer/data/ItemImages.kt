package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * Page-model stage 4: the artwork URLs a title page uses, derived here (port of `plexBackdropUrl`, `plexLogoUrl`,
 * `resizePlexArtUrl` and `nativeCardImage` for artwork that already is an absolute photo-transcode URL, which is what the
 * Kotlin item mapper hands out). Anything else returns null so a shadow check reports it instead of guessing.
 */
object ItemImages {
    /** What the page reads from the device when it picks a backdrop size (dataset flags, screen, memory, user agent). */
    data class Device(val tv: Boolean, val phone: Boolean, val lite: Boolean, val drawnWidth: Double, val memoryGb: Double, val weakTv: Boolean) {
        companion object {
            fun fromJson(o: JSONObject?) = Device(
                o?.optBoolean("tv") ?: false, o?.optBoolean("phone") ?: false, o?.optBoolean("lite") ?: false,
                o?.optDouble("drawn", 0.0) ?: 0.0, o?.optDouble("memory", 0.0) ?: 0.0, o?.optBoolean("weak") ?: false,
            )
        }
    }

    private val MUSIC_TYPES = setOf("artist", "album", "track", "audio", "music")
    private val transcode = Regex("/photo/:/transcode|/api/plex/image", RegexOption.IGNORE_CASE)

    /** `resizePlexArtUrl(url, width, height, quality)` for an absolute URL. */
    fun resize(url: String?, width: Int, height: Int, quality: Int? = null): String? {
        val value = (url ?: "").trim()
        if (value.isEmpty() || !transcode.containsMatchIn(value)) return value
        if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(value)) return null
        val hash = value.indexOf('#')
        val noHash = if (hash >= 0) value.substring(0, hash) else value
        val q = noHash.indexOf('?')
        val base = if (q >= 0) noHash.substring(0, q) else noHash
        val query = PlexQuery.parse(if (q >= 0) noHash.substring(q + 1) else "")
        query.set("width", width.toString())
        query.set("height", height.toString())
        if (quality != null) query.set("quality", Math.max(1, Math.min(100, quality)).toString())
        return "$base?$query" + if (hash >= 0) value.substring(hash) else ""
    }

    /** `plexBackdropUrl(path)`. */
    fun backdrop(path: String?, d: Device): String? {
        if (path.isNullOrEmpty()) return ""
        if (Regex("^(blob|data):", RegexOption.IGNORE_CASE).containsMatchIn(path)) return path
        val (w, h, q) = when {
            d.phone -> if (d.drawnWidth > 1400) Triple(1920, 1080, 95) else Triple(1280, 720, 95)
            d.lite -> Triple(1280, 720, 75)
            d.tv && (d.weakTv || (d.drawnWidth in 0.1..1599.9) || (d.memoryGb > 0 && d.memoryGb <= 2)) -> {
                val tight = (d.drawnWidth in 0.1..1599.9) || (d.memoryGb > 0 && d.memoryGb <= 1)
                if (tight) Triple(1280, 720, 95) else Triple(1920, 1080, 95)
            }
            else -> Triple(1920, 1080, 95)
        }
        return resize(path, w, h, q)
    }

    /** `plexLogoUrl(path)` on a direct logo URL: unchanged. */
    fun logo(path: String?): String? {
        val v = path ?: ""
        if (v.isEmpty()) return ""
        return if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(v) && !Regex("""/photo/:/transcode\?""").containsMatchIn(v)) v else null
    }

    /** Cast / crew portrait (`plexImageUrl(thumb, 240, 240)` ignores the size for an absolute URL). */
    fun person(thumb: String?): String? {
        val v = thumb ?: ""
        if (v.isEmpty()) return ""
        return if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(v)) v else null
    }

    /** `nativeCardImage(item, '2/3')`; null for hero cards (not ported yet). */
    fun card(item: JSONObject): String? {
        if (item.optBoolean("heroCard")) return null
        // the title page forces the 2/3 poster aspect; only real music items stay square
        val square = item.optString("type").lowercase() in MUSIC_TYPES
        val w = 300
        val h = if (square) 300 else 450
        val source = Js.str(item.opt("thumb"))
        if (source.isEmpty()) return ""
        return resize(source, w, h, 90)
    }
}
