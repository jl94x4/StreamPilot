package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/** Pure mappers from plexDirect.ts: Plex metadata JSON in, the player's JSON out. */
object PlexMapping {
    private fun nul() = JSONObject.NULL

    /** `stampedArtPath`. */
    fun stampedArtPath(ratingKey: Any?, updatedAt: Any?, existingPath: Any?): String {
        val key = Js.str(ratingKey).replace(Regex("\\D"), "")
        val existing = PlexImages.libraryImagePath(Js.str(existingPath))
        if (key.isEmpty()) return existing
        if (existing.isNotEmpty() && !existing.contains("/library/metadata/$key/")) return existing
        if (existing.isNotEmpty() && Regex("/library/metadata/$key/art/\\d+").containsMatchIn(existing)) return existing
        val stamp = Js.strNullish(updatedAt).replace(Regex("\\D"), "")
        if (stamp.isNotEmpty()) return "/library/metadata/$key/art/$stamp"
        return existing.ifEmpty { "/library/metadata/$key/art" }
    }

    /** `stampedThumbPath`. */
    fun stampedThumbPath(ratingKey: Any?, rawPath: Any?, updatedAt: Any? = null): String {
        val key = Js.str(ratingKey).replace(Regex("\\D"), "")
        val existing = PlexImages.libraryImagePath(Js.str(rawPath))
        if (key.isNotEmpty() && existing.contains("/library/metadata/$key/thumb")) return existing
        val stamp = Js.strNullish(updatedAt).replace(Regex("\\D"), "")
        if (key.isNotEmpty() && stamp.isNotEmpty()) return "/library/metadata/$key/thumb/$stamp"
        if (key.isNotEmpty()) return "/library/metadata/$key/thumb"
        return existing
    }

    /** `clearLogo`: the clearLogo image url, else meta.clearLogo, else null. */
    fun clearLogo(meta: JSONObject): Any? {
        val logo = Js.list(meta.opt("Image")).firstOrNull { it.opt("type") == "clearLogo" }
        val url = logo?.opt("url")
        if (Js.truthy(url)) return url
        val own = meta.opt("clearLogo")
        return if (Js.truthy(own)) own else null
    }

    /** `coverArtUrl`: designed 16:9 hero, widest first, https only. */
    fun coverArtUrl(meta: JSONObject?): String {
        val rows = Js.list(meta?.opt("Image")).filter {
            Js.str(it.opt("type")).lowercase() == "coverart" && Js.str(it.opt("url")).trim().isNotEmpty()
        }
        fun size(o: JSONObject): Double {
            val w = Js.number(o.opt("width")); if (!w.isNaN() && w != 0.0) return w
            val h = Js.number(o.opt("height")); if (!h.isNaN() && h != 0.0) return h
            return 0.0
        }
        val sorted = rows.sortedByDescending { size(it) }
        var url = Js.str(sorted.firstOrNull()?.opt("url")).trim()
        if (url.startsWith("//")) url = "https:$url"
        return if (url.startsWith("https://")) url else ""
    }

    fun taggedBackground(meta: JSONObject): String {
        val row = Js.list(meta.opt("Image")).firstOrNull { Regex("^(background|art)$", RegexOption.IGNORE_CASE).matches(Js.str(it.opt("type"))) }
        return Js.str(row?.opt("url").takeIf { Js.truthy(it) } ?: row?.opt("path")).trim()
    }

    /** Plex Square Art, matched loosely (the tag has been spelt a few ways). */
    fun squareArtPath(meta: JSONObject): String {
        val row = Js.list(meta.opt("Image")).firstOrNull {
            Regex("square", RegexOption.IGNORE_CASE).containsMatchIn(Js.str(it.opt("type"))) ||
                Regex("/squareArt", RegexOption.IGNORE_CASE).containsMatchIn(Js.str(it.opt("url")))
        }
        return Js.str(row?.opt("url").takeIf { Js.truthy(it) } ?: row?.opt("path")).trim()
    }

    /** `heroBackdropPath`: show / movie background; episodes and seasons never use their own still. */
    fun heroBackdropPath(meta: JSONObject, type: String): String {
        fun s(k: String) = Js.str(meta.opt(k)).trim()
        if (type == "episode" || type == "season") {
            return s("grandparentArt").ifEmpty { s("parentArt") }.ifEmpty { taggedBackground(meta) }.ifEmpty { s("art") }
        }
        val selected = s("art").ifEmpty { taggedBackground(meta) }.ifEmpty { s("grandparentArt") }
        return stampedArtPath(meta.opt("ratingKey"), meta.opt("updatedAt"), selected)
    }

    private fun scoreNumber(v: Any?): Double? = Js.number(v).takeIf { it.isFinite() }

    private fun toPercent(v: Any?): Any {
        val n = scoreNumber(v) ?: return nul()
        return if (n <= 10) Js.round(n * 10).toLong() else Js.round(n).toLong()
    }

    private fun num(d: Double): Any = if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong() else d

    /** `pickExternalIds`. */
    fun pickExternalIds(meta: JSONObject): JSONObject {
        var imdb: String? = null
        var tmdb: Long? = null
        var tvdb: String? = null
        val blobs = listOf(meta.opt("guid"), meta.opt("grandparentGuid"), meta.opt("parentGuid")) +
            Js.list(meta.opt("Guid")).map { it.opt("id") }
        for (raw in blobs) {
            val id = Js.str(raw)
            Regex("imdb://(tt\\d+)", RegexOption.IGNORE_CASE).find(id)?.let { imdb = it.groupValues[1] }
            Regex("(?:themoviedb|tmdb)://(\\d+)", RegexOption.IGNORE_CASE).find(id)?.let { if (tmdb == null || tmdb == 0L) tmdb = it.groupValues[1].toLong() }
            Regex("(?:thetvdb|tvdb)://(\\d+)", RegexOption.IGNORE_CASE).find(id)?.let { tvdb = it.groupValues[1] }
        }
        return JSONObject().put("imdb", imdb ?: nul()).put("tmdb", tmdb ?: nul()).put("tvdb", tvdb ?: nul())
    }

    /** `mapRatings`: `{ ids, ratings }`. */
    fun mapRatings(meta: JSONObject): JSONObject {
        val ids = pickExternalIds(meta)
        val mediaType = if (Js.str(meta.opt("type")) == "show") "tv" else "movie"
        val out = linkedMapOf<String, JSONObject?>("imdb" to null, "rottenTomatoes" to null, "popcorn" to null, "tmdb" to null, "tvdb" to null)
        fun take(key: String, value: Double?, percent: Any, extra: Map<String, Any?> = emptyMap()) {
            if (out[key] != null || value == null) return
            val o = JSONObject().put("value", num(value)).put("percent", percent)
            extra.forEach { (k, v) -> o.put(k, v ?: nul()) }
            out[key] = o
        }
        val imdbUrl = ids.opt("imdb").takeIf { it != nul() }?.let { "https://www.imdb.com/title/$it/" }
        val tmdbUrl = ids.opt("tmdb").takeIf { it != nul() && Js.truthy(it) }?.let { "https://www.themoviedb.org/$mediaType/$it" }
        val tvdbUrl = ids.opt("tvdb").takeIf { it != nul() }?.let { "https://www.thetvdb.com/?tab=series&id=$it" }

        for (row in Js.list(meta.opt("Rating"))) {
            val image = Js.str(row.opt("image")).lowercase()
            val value = scoreNumber(row.opt("value")) ?: continue
            when {
                image.contains("imdb") -> take("imdb", value, toPercent(value), mapOf("url" to imdbUrl))
                image.contains("themoviedb") || image.contains("tmdb") -> take("tmdb", value, toPercent(value), mapOf("url" to tmdbUrl))
                image.contains("tvdb") -> take("tvdb", value, toPercent(value), mapOf("url" to tvdbUrl))
                image.contains("rottentomatoes") -> {
                    if (image.contains("upright") || image.contains("spilled") || image.contains("popcorn") || row.opt("type") == "audience") {
                        take("popcorn", value, toPercent(value), mapOf("fresh" to (image.contains("upright") || (!image.contains("spilled") && value >= 6))))
                    } else {
                        take("rottenTomatoes", value, toPercent(value), mapOf("fresh" to (image.contains("ripe") || (!image.contains("rotten") && value >= 6))))
                    }
                }
            }
        }
        val ratingImage = Js.str(meta.opt("ratingImage")).lowercase()
        val audienceImage = Js.str(meta.opt("audienceRatingImage")).lowercase()
        val rating = meta.opt("rating")
        if (ratingImage.contains("imdb")) take("imdb", scoreNumber(rating), toPercent(rating), mapOf("url" to imdbUrl))
        if (ratingImage.contains("themoviedb") || ratingImage.contains("tmdb")) take("tmdb", scoreNumber(rating), toPercent(rating), mapOf("url" to tmdbUrl))
        if (ratingImage.contains("tvdb")) take("tvdb", scoreNumber(rating), toPercent(rating), mapOf("url" to tvdbUrl))
        if (audienceImage.contains("rottentomatoes") || audienceImage.contains("upright") || audienceImage.contains("popcorn")) {
            val a = meta.opt("audienceRating")
            take("popcorn", scoreNumber(a), toPercent(a), mapOf("fresh" to !audienceImage.contains("spilled")))
        }
        if (ratingImage.contains("rottentomatoes")) take("rottenTomatoes", scoreNumber(rating), toPercent(rating), mapOf("fresh" to ratingImage.contains("ripe")))

        val ratings = JSONObject()
        out.forEach { (k, v) -> ratings.put(k, v ?: nul()) }
        return JSONObject().put("ids", ids).put("ratings", ratings)
    }

    /** `mapCommonSenseMediaRoot`: official age badge + stars out of 5, or null. */
    fun mapCommonSenseMediaRoot(root: JSONObject?): JSONObject? {
        if (root == null) return null
        val ages = Js.list(root.opt("AgeRating")) + Js.list(root.opt("ageRatings"))
        val official = ages.firstOrNull { Js.str(it.opt("type")).lowercase() == "official" } ?: ages.firstOrNull()
        fun pick(vararg v: Any?): Any? = v.firstOrNull { !Js.isNullish(it) }
        val ageRaw = pick(official?.opt("age"), root.opt("age"), root.opt("ageRating"))
        val starsRaw = pick(official?.opt("rating"), root.opt("rating"), root.opt("stars"))
        val ageNum = Js.number(ageRaw)
        val starsNum = Js.number(starsRaw)
        val age = if (ageNum.isFinite() && ageNum > 0) Js.round(ageNum).toLong() else null
        val stars = if (starsNum.isFinite() && starsNum > 0) starsNum else null
        if (age == null && stars == null) return null
        return JSONObject()
            .put("age", age ?: nul())
            .put("ageLabel", if (age != null) "age $age+" else nul())
            .put("stars", stars?.let { num(it) } ?: nul())
            .put("ageGroup", Js.str(official?.opt("ageGroup").takeIf { Js.truthy(it) } ?: root.opt("ageGroup")).trim().ifEmpty { null } ?: nul())
            .put("oneLiner", Js.str(root.opt("oneLiner")).trim().ifEmpty { null } ?: nul())
    }

    /** `mapCommonSenseMedia`: from the item's own CommonSenseMedia node. */
    fun mapCommonSenseMedia(meta: JSONObject): JSONObject? {
        val v = meta.opt("CommonSenseMedia")
        val root = Js.list(v).firstOrNull()
        return mapCommonSenseMediaRoot(root)
    }

    /** `plexMetadataGuidKey`: the id of the first plex:// guid. */
    fun plexMetadataGuidKey(meta: JSONObject): String {
        val candidates = listOf(Js.str(meta.opt("guid")).trim()) + Js.list(meta.opt("Guid")).map { Js.str(it.opt("id")).trim() }
        for (guid in candidates) {
            if (!guid.startsWith("plex://")) continue
            val id = guid.substringAfterLast('/')
            if (id.isNotEmpty()) return id
        }
        return ""
    }
}
