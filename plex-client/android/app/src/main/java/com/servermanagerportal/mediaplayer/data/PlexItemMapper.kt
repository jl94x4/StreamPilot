package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** Kotlin port of `mapItem` and its helpers in plexDirect.ts. [server] plays the role of the JS `mapServer`. */
class PlexItemMapper(private val server: PlexServer?) {
    private val nul = JSONObject.NULL

    class Streams(val video: JSONObject, val audio: List<JSONObject>, val subtitles: List<JSONObject>)

    /** `String(x || index)`. */
    private fun idOr(v: Any?, index: Int): String = if (Js.truthy(v)) Js.str(v) else index.toString()

    private fun truthyBool(v: Any?) = v == true || (v is Number && v.toDouble() == 1.0)

    fun mapStreams(part: JSONObject?): Streams {
        val nested = Js.list(part?.opt("Stream")) + Js.list(part?.opt("stream"))
        val streams = nested.flatMap { row ->
            if (Js.isNullish(row.opt("streamType")) && Js.isNullish(row.opt("codec")) &&
                (Js.truthy(row.opt("Stream")) || Js.truthy(row.opt("stream")))
            ) Js.list(row.opt("Stream")) + Js.list(row.opt("stream")) else listOf(row)
        }
        val video = streams.firstOrNull { Js.number(it.opt("streamType")) == 1.0 } ?: JSONObject()
        val audio = streams.filter { Js.number(it.opt("streamType")) == 2.0 }
        val subs = streams.filter { SubtitleLabel.isSubtitleStreamRow(it) }.map { stream ->
            val copy = JSONObject(stream.toString())
            val codec = SubtitleLabel.codecFromStream(stream).ifEmpty { "" }
            val chosen: Any? = if (codec.isNotEmpty()) codec else stream.opt("codec")
            if (chosen != null) copy.put("codec", chosen) else copy.remove("codec")
            copy
        }
        return Streams(video, audio, subs)
    }

    fun mapMarkers(meta: JSONObject): JSONObject {
        val markers = Js.list(meta.opt("Marker")) + Js.list(meta.opt("marker"))
        var intro: JSONObject? = null
        val allCredits = ArrayList<JSONObject>()
        for (row in markers) {
            val startMs = Js.numOr0(row.opt("startTimeOffset").takeUnless { Js.isNullish(it) } ?: row.opt("start"))
            val endMs = Js.numOr0(row.opt("endTimeOffset").takeUnless { Js.isNullish(it) } ?: row.opt("end"))
            if (endMs <= startMs) continue
            val type = Js.str(row.opt("type").takeIf { Js.truthy(it) } ?: row.opt("markerType")).lowercase()
            fun marker() = JSONObject().put("startMs", Js.json(startMs)).put("endMs", Js.json(endMs))
            if ((type == "intro" || type == "introend") && intro == null) intro = marker()
            // "final": these credits run to the end. Without it (and with time left after them) something follows them.
            if (type == "credits" || type == "credit" || type == "creditsend")
                allCredits.add(marker().apply { if (Js.truthy(row.opt("final"))) put("final", true) })
        }
        // A film can have several stretches of credits with picture between them. A few seconds of text on its own is not worth a button.
        val worth = if (allCredits.size < 2) allCredits
            else allCredits.filter { it.optBoolean("final") || it.optLong("endMs") - it.optLong("startMs") >= 15_000 }.sortedBy { it.optLong("startMs") }
        val out = JSONObject().put("intro", intro ?: nul).put("credits", worth.firstOrNull() ?: nul)
        if (worth.size > 1) out.put("creditsList", JSONArray(worth))
        return out
    }

    /** `mapTheme`: themeKey and a direct tokened PMS URL for the theme song. */
    fun mapTheme(meta: JSONObject): JSONObject {
        for (value in listOf(meta.opt("theme"), meta.opt("grandparentTheme"), meta.opt("parentTheme"))) {
            val path = Js.str(value).trim()
            val m = Regex("^/library/metadata/(\\d+)/theme\\b", RegexOption.IGNORE_CASE).find(path) ?: continue
            val key = m.groupValues[1]
            if (server == null || server.uri.isEmpty() || server.accessToken.isEmpty()) {
                return JSONObject().put("themeKey", key).put("themeUrl", nul)
            }
            return try {
                val base = if (server.uri.endsWith("/")) server.uri else "${server.uri}/"
                val resolved = URI(base).resolve(path).toString()
                val q = PlexQuery.parse(resolved.substringAfter('?', ""))
                q.set("X-Plex-Token", server.accessToken)
                JSONObject().put("themeKey", key).put("themeUrl", "${resolved.substringBefore('?')}?$q")
            } catch (_: Exception) {
                JSONObject().put("themeKey", key).put("themeUrl", nul)
            }
        }
        return JSONObject().put("themeKey", nul).put("themeUrl", nul)
    }

    /** `personThumb`: library paths stay relative; plex.tv CDN thumbs are allowed, anything else is dropped. */
    fun personThumb(raw: Any?): Any {
        val value = Js.str(raw).trim()
        if (value.isEmpty()) return nul
        val library = PlexImages.libraryImagePath(value)
        if (library.isNotEmpty()) return library
        if (!Regex("^https://", RegexOption.IGNORE_CASE).containsMatchIn(value)) return nul
        return try {
            val u = URI(value)
            val host = (u.host ?: return nul).lowercase()
            val allowed = host == "metadata-static.plex.tv" || host == "images.plex.tv" ||
                host == "provider-static.plex.tv" || host.endsWith(".plex.tv")
            if (!allowed) return nul
            val q = PlexQuery.parse(u.rawQuery ?: "")
            q.remove("X-Plex-Token")
            val path = if (u.rawPath.isNullOrEmpty()) "/" else u.rawPath
            val port = if (u.port >= 0) ":${u.port}" else ""
            "https://$host$port$path" + if (q.isEmpty) "" else "?$q"
        } catch (_: Exception) {
            nul
        }
    }

    fun normalizeItemType(meta: JSONObject): String {
        val raw = Js.strNullish(meta.opt("type")).trim().lowercase()
        when (raw) {
            "1" -> return "movie"
            "2" -> return "show"
            "3" -> return "season"
            "4" -> return "episode"
            "5", "12", "trailer", "clip" -> return "clip"
            "8", "artist" -> return "artist"
            "9", "album" -> return "album"
            "10", "track" -> return "track"
        }
        if (!Js.isNullish(meta.opt("extraType")) || Js.str(meta.opt("subtype")).trim().isNotEmpty()) return "clip"
        return Js.str(meta.opt("type").takeIf { Js.truthy(it) } ?: meta.opt("librarySectionType")).ifEmpty { "movie" }
    }

    fun extraRatingKey(meta: JSONObject): String {
        val own = Js.str(meta.opt("ratingKey")).trim()
        if (own.isNotEmpty()) return own
        return Regex("/metadata/([^/?]+)").find(Js.str(meta.opt("key")))?.groupValues?.get(1) ?: ""
    }

    private fun uniqueViewedLeafCount(meta: JSONObject): Double {
        val leaf = Math.max(0.0, Js.numOr0(meta.opt("leafCount")))
        val unviewed = Js.number(meta.opt("unviewedLeafCount"))
        if (unviewed.isFinite()) return Math.max(0.0, Math.min(leaf, leaf - Math.max(0.0, unviewed)))
        val viewed = Js.numOr0(meta.opt("viewedLeafCount"))
        return if (leaf > 0) Math.max(0.0, Math.min(leaf, viewed)) else Math.max(0.0, viewed)
    }

    private fun viewOffsetMs(meta: JSONObject): Double {
        val direct = Js.number(meta.opt("viewOffset"))
        if (!direct.isNaN() && direct != 0.0) return direct
        val raw = meta.opt("UserState").takeIf { Js.truthy(it) } ?: meta.opt("userState")
        val user = if (raw is JSONArray) raw.optJSONObject(0) else raw as? JSONObject
        val nested = Js.number(user?.opt("viewOffset").takeIf { Js.truthy(it) } ?: user?.opt("viewOffsetMs"))
        return if (nested.isFinite()) nested else 0.0
    }

    private fun tags(v: Any?): JSONArray {
        val out = JSONArray()
        Js.list(v).map { Js.str(it.opt("tag")) }.filter { it.isNotEmpty() }.forEach { out.put(it) }
        return out
    }

    private fun people(v: Any?, limit: Int = Int.MAX_VALUE): JSONArray {
        val out = JSONArray()
        Js.list(v).take(limit).forEach { row ->
            out.put(
                JSONObject()
                    .put("id", Js.str(row.opt("id").takeIf { Js.truthy(it) } ?: row.opt("tag")))
                    .put("name", Js.str(row.opt("tag")))
                    .put("role", Js.str(row.opt("role")))
                    .put("thumb", personThumb(row.opt("thumb"))),
            )
        }
        return out
    }

    private fun labels(vararg sources: Pair<Any?, Boolean>): JSONArray {
        val seen = mutableListOf<String>()
        fun push(v: Any?) {
            val next = Js.str(v).trim()
            if (next.isEmpty() || seen.any { it.lowercase() == next.lowercase() }) return
            seen.add(next)
        }
        sources.forEach { (src, isTagList) -> if (isTagList) Js.list(src).forEach { push(it.opt("tag")) } else push(src) }
        return JSONArray(seen)
    }

    private fun image(path: String?, w: Int, h: Int, crop: Boolean = true, original: Boolean = false): Any =
        PlexImages.imageUrl(server, path, w, h, crop = crop, original = original) ?: nul

    private fun resolutionLabel(media: JSONObject, video: JSONObject): Pair<String?, String?> {
        val scanType = Js.str(video.opt("scanType"))
        val raw = Js.str(media.opt("videoResolution")).trim()
        val lower = raw.lowercase()
        val letter = Regex("^(\\d+)\\s*([pi])$").find(lower)?.groupValues?.get(2)
            ?: (if (Regex("^i|interlace", RegexOption.IGNORE_CASE).containsMatchIn(scanType)) "i" else "p")
        val h = Js.numOr0(media.opt("height")).let { if (it != 0.0) it else Js.numOr0(video.opt("height")) }
        val height = h
        val resolution: String? = when {
            lower.contains("4k") || lower.contains("2160") || height >= 2160 -> "4K"
            Regex("^\\d+\\s*[pi]$", RegexOption.IGNORE_CASE).matches(lower) -> lower.replace(Regex("\\s+"), "")
            Regex("^\\d+$").matches(lower) -> "$lower$letter"
            height >= 1080 -> "1080$letter"
            height >= 720 -> "720$letter"
            height != 0.0 -> "${Js.json(height)}$letter"
            else -> raw.ifEmpty { null }
        }
        return resolution to scanType.ifEmpty { null }
    }

    fun mapItem(meta: JSONObject): JSONObject {
        val type = normalizeItemType(meta)
        val music = Regex("^(artist|album|track|audio|music)$", RegexOption.IGNORE_CASE)
            .matches(Js.str(Js.first(meta.opt("type"), meta.opt("librarySectionType")))) ||
            Js.str(meta.opt("librarySectionType")).lowercase() == "artist"
        val medias = Js.list(meta.opt("Media"))
        val firstPart = Js.list(medias.firstOrNull()?.opt("Part")).firstOrNull()
        val streamsMain = mapStreams(firstPart)
        val viewedLeaf = uniqueViewedLeafCount(meta)
        val leafTotal = Math.max(0.0, Js.numOr0(meta.opt("leafCount")))
        val offset = if (music) 0.0 else viewOffsetMs(meta)
        val watched = if (music || type == "playlist") false
        else if (type == "show" || type == "season") leafTotal > 0 && viewedLeaf >= leafTotal
        else Js.number(meta.opt("viewCount")) > 0 && offset == 0.0
        val rated = PlexMapping.mapRatings(meta)
        val ids = rated.getJSONObject("ids")
        val ratings = rated.getJSONObject("ratings")
        val metaType = Js.str(meta.opt("type")).lowercase()

        fun s(k: String) = meta.opt(k)
        val o = JSONObject()
        o.put("ratingKey", extraRatingKey(meta).ifEmpty { Js.str(s("ratingKey")) })
        o.put("title", Js.str(Js.first(s("title"), s("grandparentTitle"), "Untitled")))
        o.put(
            "showTitle",
            if (type == "season" || type == "album") Js.orNull(Js.first(s("parentTitle"), s("grandparentTitle")))
            else Js.orNull(s("grandparentTitle")),
        )
        o.put("seasonTitle", Js.orNull(s("parentTitle")))
        o.put("type", type)
        o.put("year", Js.numIfTruthy(s("year")))
        Js.str(s("editionTitle")).trim().let { if (it.isNotEmpty() && it != "null") o.put("editionTitle", it) }
        o.put("summary", Js.str(s("summary")))
        o.put("thumb", image(Js.str(Js.first(s("thumb"), s("parentThumb"), s("grandparentThumb"), s("composite"))), 360, if (music) 360 else 540))
        if (music) o.put("cardAspect", "square")
        o.put("art", image(Js.str(Js.first(s("art"), s("grandparentArt"))), 1920, 1080))
        o.put("heroArt", PlexMapping.coverArtUrl(meta).ifEmpty { null } ?: nul)
        o.put("backdropArt", image(PlexMapping.heroBackdropPath(meta, type), 1920, 1080, crop = false))
        o.put(
            "squareArt",
            if (type == "movie" || type == "show") image(PlexMapping.squareArtPath(meta).ifEmpty { null }, 1080, 1080, crop = false) else nul,
        )
        o.put("logo", image(PlexMapping.clearLogo(meta)?.let { Js.str(it) }, 640, 240, original = true))
        mapTheme(meta).let { t -> o.put("themeKey", t.get("themeKey")); o.put("themeUrl", t.get("themeUrl")) }
        o.put("thumbPath", PlexImages.libraryImagePath(Js.str(s("thumb"))).ifEmpty { null } ?: nul)
        o.put("parentThumbPath", PlexImages.libraryImagePath(Js.str(s("parentThumb"))).ifEmpty { null } ?: nul)
        o.put("grandparentThumbPath", PlexImages.libraryImagePath(Js.str(s("grandparentThumb"))).ifEmpty { null } ?: nul)
        o.put("durationMs", Js.numIfTruthy(s("duration")))
        o.put("viewOffsetMs", Js.json(offset))
        o.put("index", Js.numIfPresent(s("index")))
        o.put("parentIndex", Js.numIfPresent(s("parentIndex")))
        o.put("leafCount", Js.numIfPresent(s("leafCount")))
        o.put("viewedLeafCount", Js.json(viewedLeaf))
        o.put("childCount", Js.numIfPresent(s("childCount")))
        o.put("parentRatingKey", if (Js.truthy(s("parentRatingKey"))) Js.str(s("parentRatingKey")) else nul)
        o.put("grandparentRatingKey", if (Js.truthy(s("grandparentRatingKey"))) Js.str(s("grandparentRatingKey")) else nul)
        o.put("contentRating", Js.orNull(s("contentRating")))
        o.put("audienceRating", Js.numIfPresent(s("audienceRating")))
        o.put("criticRating", Js.numIfPresent(s("rating")))
        o.put("commonSenseMedia", PlexMapping.mapCommonSenseMedia(meta) ?: nul)
        val userRating = Js.number(s("userRating"))
        o.put("userRating", if (userRating > 0) Js.json(userRating) else nul)
        o.put("ratings", ratings)
        o.put("externalIds", ids)
        o.put("tmdbId", ids.get("tmdb"))
        o.put("tvdbId", ids.opt("tvdb") ?: nul)
        o.put("imdbId", ids.opt("imdb") ?: nul)
        o.put("originallyAvailableAt", Js.orNull(s("originallyAvailableAt")))
        o.put("genres", tags(s("Genre")))
        o.put("countries", tags(s("Country")))
        o.put("addedAt", if (Js.truthy(s("addedAt"))) Js.json(Js.number(s("addedAt")) * 1000) else nul)
        o.put("lastViewedAt", if (Js.truthy(s("lastViewedAt"))) Js.json(Js.number(s("lastViewedAt")) * 1000) else nul)
        o.put("viewCount", Js.json(Js.numOr0(s("viewCount"))))
        o.put("watched", watched)
        o.put("extraType", if (!Js.isNullish(s("extraType"))) Js.str(s("extraType")) else nul)
        o.put("plexGuid", Js.str(s("guid")).trim().ifEmpty { null } ?: nul)
        val showGuid = Js.str(
            Js.first(
                s("grandparentGuid"),
                if (metaType == "show") s("guid") else "",
                if (metaType == "season") s("parentGuid") else "",
            ),
        ).trim()
        o.put("showPlexGuid", showGuid.ifEmpty { null } ?: nul)
        o.put(
            "extraSubtype",
            if (Js.truthy(s("subtype"))) Js.str(s("subtype"))
            else if (metaType == "trailer" || Js.str(s("type")) == "5") "trailer" else nul,
        )
        o.put("canPlay", type in setOf("movie", "episode", "show", "season", "clip", "trailer", "track", "album", "artist"))
        o.put("tagline", Js.first(s("tagline")) ?: "")
        val isTv = type == "show" || type == "season" || type == "episode"
        val network = Js.str(Js.list(s("Network")).firstOrNull()?.opt("tag")).trim()
        val studio = Js.str(Js.first(s("studio"), Js.list(s("Studio")).firstOrNull()?.opt("tag"))).trim()
        o.put("studio", if (isTv) network.ifEmpty { studio } else studio.ifEmpty { network })
        o.put("networkLabels", labels(s("Network") to true))
        o.put("studioLabels", labels(s("studio") to false, s("Studio") to true, s("Network") to true, s("Label") to true))
        o.put("showTmdbId", showTmdbId(meta, type, ids))
        o.put("librarySectionID", if (Js.truthy(s("librarySectionID"))) Js.str(s("librarySectionID")) else nul)
        o.put("serverId", server?.id ?: nul)
        o.put("directors", tags(s("Director")))
        o.put("writers", tags(s("Writer")))
        o.put("directorPeople", people(s("Director")).also { arr -> for (i in 0 until arr.length()) arr.getJSONObject(i).put("role", "") })
        o.put("writerPeople", people(s("Writer")).also { arr -> for (i in 0 until arr.length()) arr.getJSONObject(i).put("role", "") })
        o.put("producerPeople", people(s("Producer")).also { arr -> for (i in 0 until arr.length()) arr.getJSONObject(i).put("role", "") })
        o.put("cast", people(s("Role"), 24))
        o.put("mediaInfo", mediaInfo(medias))
        o.put("versions", versions(medias))
        o.put("markers", mapMarkers(meta))
        o.put("chapters", chapters(meta))
        val fr = Js.number(Js.first(streamsMain.video.opt("frameRate"), medias.firstOrNull()?.opt("videoFrameRate")))
        o.put("frameRate", if (fr.isFinite() && fr > 0) Js.json(fr) else nul)
        return o
    }

    private fun showTmdbId(meta: JSONObject, type: String, ids: JSONObject): Any {
        if (type != "episode" && type != "season") {
            val t = Js.number(ids.opt("tmdb"))
            return if (t.isFinite() && t > 0) ids.get("tmdb") else nul
        }
        val blobs = listOf(
            meta.opt("grandparentGuid"),
            if (type == "season") Js.first(meta.opt("parentGuid"), meta.opt("guid")) else meta.opt("parentGuid"),
        )
        for (raw in blobs) {
            val m = Regex("(?:tmdb|themoviedb)://(\\d+)", RegexOption.IGNORE_CASE).find(Js.str(raw))
            if (m != null) return m.groupValues[1].toLong()
        }
        return nul
    }

    private fun chapters(meta: JSONObject): JSONArray {
        val out = JSONArray()
        Js.list(meta.opt("Chapter")).forEachIndexed { index, row ->
            val start = Js.number(Js.first(row.opt("startTimeOffset")) ?: 0)
            if (!start.isFinite()) return@forEachIndexed
            val end = Js.number(Js.first(row.opt("endTimeOffset")) ?: 0)
            val c = JSONObject().put("startMs", Js.json(start))
            if (end.isFinite() && end != 0.0) c.put("endMs", Js.json(end))
            c.put("title", Js.str(Js.first(row.opt("tag"), row.opt("title"), "Chapter ${index + 1}")))
            c.put("index", if (!Js.isNullish(row.opt("index"))) Js.json(Js.number(row.opt("index"))) else index)
            out.put(c)
        }
        return out
    }

    private fun mediaInfo(medias: List<JSONObject>): JSONArray {
        val out = JSONArray()
        medias.forEachIndexed { index, media ->
            val part = Js.list(media.opt("Part")).firstOrNull() ?: JSONObject()
            val st = mapStreams(part)
            val v = st.video
            val dovi = v.opt("DOVIPresent")
            val doviTrue = dovi == true || (dovi is Number && dovi.toDouble() == 1.0) ||
                Js.str(dovi).lowercase() == "true" || Js.str(dovi) == "1"
            val doviProfile = v.opt("DOVIProfile")
            val video = JSONObject()
                .put("codec", Js.orNull(v.opt("codec")))
                .put("displayTitle", Js.orNull(v.opt("displayTitle")))
                .put("width", Js.numIfTruthy(v.opt("width")))
                .put("height", Js.numIfTruthy(v.opt("height")))
                .put("frameRate", Js.numIfTruthy(v.opt("frameRate")))
                .put("colorTrc", Js.orNull(v.opt("colorTrc")))
                .put("colorPrimaries", Js.orNull(v.opt("colorPrimaries")))
                .put("DOVIPresent", if (doviTrue) true else nul)
                .put("DOVIProfile", if (!Js.isNullish(doviProfile) && doviProfile != "") doviProfile else nul)
                .put("videoDynamicRange", Js.orNull(v.opt("videoDynamicRange")))
                .put("videoDynamicRangeType", Js.orNull(v.opt("videoDynamicRangeType")))
            val audio = JSONArray()
            st.audio.forEach { a ->
                audio.put(
                    JSONObject()
                        .put("id", Js.str(a.opt("id")))
                        .put("codec", Js.orNull(a.opt("codec")))
                        .put("displayTitle", Js.orNull(Js.first(a.opt("displayTitle"), a.opt("language"))))
                        .put("channels", Js.numIfTruthy(a.opt("channels")))
                        .put("language", Js.orNull(Js.first(a.opt("language"), a.opt("languageTag"))))
                        .put("languageTag", Js.orNull(Js.first(a.opt("languageTag"), a.opt("languageCode"))))
                        .put("selected", truthyBool(a.opt("selected"))),
                )
            }
            val subs = JSONArray()
            st.subtitles.forEachIndexed { i, sub ->
                subs.put(
                    JSONObject()
                        .put("id", Js.str(Js.first(sub.opt("id"), sub.opt("index"), "sub-$i")))
                        .put("codec", Js.orNull(sub.opt("codec")))
                        .put("displayTitle", SubtitleLabel.trackLabel(sub))
                        .put("language", Js.orNull(Js.first(sub.opt("language"), sub.opt("languageTag"))))
                        .put("languageTag", Js.orNull(Js.first(sub.opt("languageTag"), sub.opt("languageCode"))))
                        .put("forced", truthyBool(sub.opt("forced")))
                        .put("selected", truthyBool(sub.opt("selected"))),
                )
            }
            val partOut = JSONObject()
                .put("id", idOr(part.opt("id"), index))
                .put("fileName", Js.str(part.opt("file")).substringAfterLast('/'))
                .put("size", Js.numIfTruthy(part.opt("size")))
                .put("container", Js.orNull(part.opt("container")))
                .put("durationMs", Js.numIfTruthy(part.opt("duration")))
                .put("video", video).put("audio", audio).put("subtitles", subs)
            out.put(
                JSONObject()
                    .put("id", idOr(media.opt("id"), index))
                    .put("container", Js.orNull(Js.first(media.opt("container"), part.opt("container"))))
                    .put("bitrate", Js.numIfTruthy(media.opt("bitrate")))
                    .put("width", Js.numIfTruthy(media.opt("width")))
                    .put("height", Js.numIfTruthy(media.opt("height")))
                    .put("videoResolution", Js.orNull(media.opt("videoResolution")))
                    .put("videoCodec", Js.orNull(Js.first(media.opt("videoCodec"), v.opt("codec"))))
                    .put("audioCodec", Js.orNull(Js.first(media.opt("audioCodec"), st.audio.firstOrNull()?.opt("codec"))))
                    .put("audioChannels", Js.numIfTruthy(media.opt("audioChannels")))
                    .put("durationMs", Js.numIfTruthy(media.opt("duration")))
                    .put("parts", JSONArray().put(partOut)),
            )
        }
        return out
    }

    private fun versions(medias: List<JSONObject>): JSONArray {
        val out = JSONArray()
        medias.forEachIndexed { index, media ->
            val part = Js.list(media.opt("Part")).firstOrNull() ?: JSONObject()
            val video = mapStreams(part).video
            val (resolution, scanType) = resolutionLabel(media, video)
            out.put(
                JSONObject()
                    .put("id", idOr(media.opt("id"), index))
                    .put("mediaIndex", index)
                    .put("label", resolution ?: "Version ${index + 1}")
                    .put("resolution", resolution ?: nul)
                    .put("scanType", scanType ?: nul)
                    .put("videoCodec", Js.orNull(Js.first(media.opt("videoCodec"), video.opt("codec"))))
                    .put("audioCodec", Js.orNull(media.opt("audioCodec")))
                    .put("container", Js.orNull(media.opt("container")))
                    .put("bitrate", Js.numIfTruthy(media.opt("bitrate")))
                    .put("width", Js.numIfTruthy(media.opt("width")))
                    .put("height", Js.numIfTruthy(media.opt("height"))),
            )
        }
        return out
    }

    /** `mapList`: Metadata + Video + Directory rows as items, de-duplicated by ratingKey. */
    fun mapList(data: JSONObject?): JSONArray {
        val c = PlexClient.containerOf(data)
        val rows = Js.list(c.opt("Metadata")) + Js.list(c.opt("Video")) + Js.list(c.opt("Directory"))
        val seen = HashSet<String>()
        val out = JSONArray()
        rows.map { mapItem(it) }.forEach { item ->
            val key = item.optString("ratingKey")
            if (key.isNotEmpty() && seen.add(key)) out.put(item)
        }
        return out
    }
}
