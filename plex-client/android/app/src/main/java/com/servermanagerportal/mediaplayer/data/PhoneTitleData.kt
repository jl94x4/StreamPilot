package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The text data of the phone title page (`NativeTitleText`, set by MediaPlayerDetails at `setNativeTitleData`), derived from the
 * item route's answer instead of the page's state. Movie and show pages; season and episode pages come later.
 * [PhoneTitlePayload] turns this into what the native page draws. Shadow-checked against the page's own data on a phone.
 */
object PhoneTitleData {
    class Inputs(
        val item: JSONObject,
        /** The item route's `onDeck` (shows). */
        val onDeck: JSONObject?,
        /** Related shelves in page order (`more.related`), each {title, items}. */
        val related: JSONArray,
        /** The extras rows (trailers and the like), as the item route lists them. */
        val extras: JSONArray,
        /** A show's season rows (already without "All episodes"). */
        val seasons: List<JSONObject>,
        val settings: JSONObject,
        val strings: Strings,
        val env: ItemChips.Env,
        val device: ItemImages.Device,
        val servers: List<PlexServer>,
        /** Track the Media info block describes: the audio / subtitle chosen for this title (see NativeItemExtras.selectedTracks). */
        val audio: JSONObject?,
        val sub: JSONObject?,
        val mediaIndex: Int,
        val offerResume: Boolean,
        /** The episode rows the page lists: a season's episodes, or the only season's when "skip single season" is on. */
        val episodes: List<JSONObject> = emptyList(),
    )

    private fun JSONObject.str(k: String) = Js.str(opt(k))
    private fun JSONObject.truthy(k: String) = Js.truthy(opt(k))
    private fun list(a: JSONArray?): List<JSONObject> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }

    private fun arr(vararg v: JSONObject): JSONArray = JSONArray().also { a -> v.forEach { a.put(it) } }
    private fun o(vararg p: Pair<String, Any?>): JSONObject = JSONObject().also { j -> p.forEach { (k, v) -> j.put(k, v ?: JSONObject.NULL) } }

    /** `formatPlayerDuration` for a remaining / total in ms. */
    private fun dur(ms: Double): String = ItemChips.duration(ms)

    /** The page's resolution label on the phone meta line. */
    private fun phoneResolution(item: JSONObject): String {
        val media = item.optJSONArray("mediaInfo")?.optJSONObject(0)
        val w = Js.number(media?.opt("width")).let { if (it.isNaN()) 0.0 else it }
        val h = Js.number(media?.opt("height")).let { if (it.isNaN()) 0.0 else it }
        return when {
            w >= 3400 || h >= 2000 -> "4K"
            w >= 1800 || h >= 1000 -> "1080p"
            w >= 1200 || h >= 700 -> "720p"
            else -> ""
        }
    }

    private fun serverName(items: List<JSONObject>, servers: List<PlexServer>): String {
        if (servers.isEmpty()) return ""
        val ids = items.map { it.str("serverId") }.filter { it.isNotEmpty() }.distinct()
        if (ids.size > 1) return ""
        val id = ids.firstOrNull() ?: if (servers.size == 1) servers[0].id else ""
        return servers.firstOrNull { it.id == id }?.name?.trim().orEmpty()
    }

    /** `phoneCaptionLines(row)` for the types a related shelf holds. */
    private fun caption(row: JSONObject): List<String> {
        val type = row.str("type")
        val out: List<String> = when (type) {
            "episode" -> {
                val show = row.str("showTitle").trim()
                val season = Js.number(row.opt("parentIndex")).let { if (it.isNaN()) 0.0 else it }
                val ep = Js.number(row.opt("index")).let { if (it.isNaN()) 0.0 else it }
                val code = if (ep > 0) (if (season > 0) "S${season.toLong()} • E${ep.toLong()}" else "E${ep.toLong()}") else ""
                listOf(show.ifEmpty { row.str("title") }, code.ifEmpty { if (show.isNotEmpty()) row.str("episodeTitle") else "" })
            }
            "movie" -> {
                val res = (row.optJSONArray("versions")?.optJSONObject(0)?.opt("resolution")).let { Js.str(it) }.uppercase()
                val meta = listOf(row.str("contentRating"), res).filter { it.isNotEmpty() }.joinToString(" • ")
                listOf(row.str("title"), meta.ifEmpty { if (row.truthy("year")) row.str("year") else "" })
            }
            else -> listOf(row.str("title"), if (row.truthy("year")) row.str("year") else "")
        }
        return out.filter { it.isNotEmpty() }
    }

    private fun progress(row: JSONObject): Double {
        val d = Js.number(row.opt("durationMs")).let { if (it.isNaN()) 0.0 else it }
        val v = Js.number(row.opt("viewOffsetMs")).let { if (it.isNaN()) 0.0 else it }
        return if (d <= 0 || v <= 0) 0.0 else Math.min(100.0, Math.max(2.0, v / d * 100))
    }

    /** @param keys when given, receives per rail (in page order) the id each card opens: a rating key, or a person id for cast. */
    fun derive(i: Inputs, keys: MutableList<List<String>>? = null): JSONObject {
        val item = i.item
        val t = i.strings
        val type = item.str("type")
        val tt: (String, Map<String, Any?>) -> String = { k, v -> t.t(k, v) }
        val releaseRaw = if (item.truthy("originallyAvailableAt")) item.opt("originallyAvailableAt") else null
        val pageDate = type != "episode" && type != "season"
        val releaseDate = if (releaseRaw != null) ItemChips.date(releaseRaw, i.env) else ""
        val future = releaseRaw != null && ItemChips.isFuture(releaseRaw, i.env)
        val genres = item.optJSONArray("genres")?.let { g -> (0 until g.length()).map { Js.str(g.opt(it)) } }.orEmpty().take(2)
        val totalLeaves = Js.number(item.opt("leafCount")).let { if (it.isNaN()) 0.0 else it }
        val watchedLeaves = Js.number(item.opt("viewedLeafCount")).let { if (it.isNaN()) 0.0 else it }
        val resolution = phoneResolution(item)

        val meta = JSONArray()
        fun m(text: String, box: Boolean) = meta.put(o("t" to text, "box" to box))
        if (type != "season") {
            if (type == "episode" && item.opt("parentIndex") != null && !item.isNull("parentIndex") && item.opt("index") != null && !item.isNull("index"))
                m("S${Js.str(item.opt("parentIndex"))} \u2022 E${Js.str(item.opt("index"))}", false)
            if (type == "episode") { if (item.truthy("originallyAvailableAt")) ItemChips.date(item.opt("originallyAvailableAt"), i.env).takeIf { it.isNotEmpty() }?.let { m(it, false) } }
            else if (releaseDate.isEmpty() && item.truthy("year")) m(item.str("year"), false)
            if (item.truthy("durationMs")) dur(Js.number(item.opt("durationMs"))).takeIf { it.isNotEmpty() }?.let { m(it, false) }
            if (type != "episode" && genres.isNotEmpty()) m(genres.joinToString(", "), false)
            if (type == "show" && totalLeaves > 0) m(tt("common.episodeCount", mapOf("count" to totalLeaves.toLong())), false)
            if (item.truthy("contentRating")) m(item.str("contentRating"), true)
            if (resolution.isNotEmpty() && (type == "movie" || type == "episode")) m(resolution, true)
        }

        val spoilerHidden = type == "episode" && spoiler(i, item)
        val hub = if (spoilerHidden) tt("mediaPlayerPage.spoilerSummaryHidden", emptyMap()) else Js.str(item.opt("summary"))
        val summary = if (hub.isNotEmpty()) hub else if (type == "season") "" else tt("media.noDescription", emptyMap())
        val directors = (list(item.optJSONArray("directorPeople")).map { it.str("name") } + (item.optJSONArray("directors")?.let { d -> (0 until d.length()).map { Js.str(d.opt(it)) } } ?: emptyList())).filter { it.isNotEmpty() }
        val canPlay = item.truthy("canPlay") || type == "show" || type == "season" || i.onDeck != null

        // Watch label: Resume while something is half watched; the show / season label carries the next episode
        val resume = if (type == "show" || type == "season") !(item.truthy("watched") || (totalLeaves > 0 && watchedLeaves >= totalLeaves)) && watchedLeaves > 0 else i.offerResume
        val target = i.onDeck ?: item
        val targetDur = Js.number(target.opt("durationMs")).let { if (it.isNaN()) 0.0 else it }
        val targetOffset = Js.number(target.opt("viewOffsetMs")).let { if (it.isNaN()) 0.0 else it }
        val label = if (resume) tt("mediaPlayerPage.resume", emptyMap()) else tt("mediaPlayerPage.watch", emptyMap())
        // remainingWatchMs: nothing left to say without a duration and a resume point
        val left = if (resume && targetDur > 0 && targetOffset > 0) dur(Math.max(0.0, targetDur - targetOffset)) else ""
        val code = if (type == "show" || type == "season") episodeCode(target) else ""
        val remaining = tt("mediaPlayerPage.remaining", emptyMap())
        val playLabel = if (left.isNotEmpty()) (if (code.isNotEmpty()) "$label $code • $left $remaining" else "$label • $left $remaining") else (if (code.isNotEmpty()) "$label $code" else label)
        val ring = if (left.isNotEmpty() && targetDur > 0) Math.min(1.0, Math.max(0.0, targetOffset / targetDur)) else 0.0

        val sources = i.settings.optJSONObject("ratingSources")
        val pills = JSONArray()
        if (type != "season") list(ItemChips.ratingPills(item.optJSONObject("ratings"), sources)).forEach { p ->
            val k = p.str("k")
            val fresh = p.optBoolean("f", true)
            pills.put(when (k) {
                "rt" -> o("mark" to "", "text" to p.str("s"), "kind" to if (fresh) "rt-fresh" else "rt-rotten")
                "rta" -> o("mark" to "", "text" to p.str("s"), "kind" to if (fresh) "rt-fresh" else "rt-rotten", "audience" to true)
                "imdb" -> o("mark" to "IMDb", "text" to p.str("s"), "kind" to "imdb")
                "tmdb" -> o("mark" to "TMDB", "text" to p.str("s"), "kind" to "tmdb")
                else -> o("mark" to "TVDB", "text" to p.str("s"), "kind" to "tvdb")
            })
        }

        val key = item.str("ratingKey")
        val chips = JSONArray()
        fun chip(kind: String, text: String) = chips.put(o("key" to "$kind:$key", "label" to text))
        if (type == "movie" || type == "show") chip("watchlist", tt("mediaPlayerPage.navWatchlist", emptyMap()))
        if (i.extras.length() > 0) chip("trailer", tt("mediaPlayerPage.trailer", emptyMap()))
        if (type == "movie" || type == "show" || type == "episode" || type == "season") {
            chip("rate", tt("mediaPlayerPage.rate", emptyMap()))
            chip("watched", tt(if (item.truthy("watched")) "mediaPlayerPage.markUnwatched" else "mediaPlayerPage.markWatched", emptyMap()))
        }
        chip("more", tt("mediaPlayerPage.actionMore", emptyMap()))

        return o(
            "title" to (if (type == "season" || type == "episode") item.str("showTitle").ifEmpty { item.str("title") } else item.str("title")),
            "tagline" to item.str("tagline").takeIf { type == "movie" || type == "show" }.orEmpty(),
            "date" to if (pageDate && releaseDate.isNotEmpty()) (if (future) tt("mediaPlayerPage.releasingOn", mapOf("date" to releaseDate)) else releaseDate) else "",
            "meta" to meta, "summary" to summary,
            "directed" to if ((type == "movie" || type == "episode") && directors.isNotEmpty()) tt("mediaPlayerPage.directedBy", emptyMap()) + " " + directors[0] else "",
            "playLabel" to playLabel,
            "urls" to o(
                "backdrop" to (squareArtUrl(item, i.device) ?: ""), "logo" to (ItemImages.logo(item.str("logo")) ?: ""),
                "posterMode" to (i.settings.optBoolean("phoneOverviewPoster") && (if (type == "episode" && item.truthy("grandparentRatingKey")) true else (item.truthy("thumb") || item.truthy("parentRatingKey")))),
            ),
            "dateFuture" to future,
            "play" to if (canPlay) o("label" to playLabel, "disabled" to false, "ring" to ring) else null,
            "startOver" to (resume && type != "episode"),
            "picker" to (if (type == "season" && item.str("title").isNotEmpty()) item.str("title") else if (type == "episode" && item.truthy("parentRatingKey")) item.str("title") else null),
            "pills" to pills, "chips" to chips,
            "info" to streamRows(i),
            "episodes" to episodes(i, tt),
            "rails" to rails(i, tt, keys),
        )
    }

    fun spoiler(i: Inputs, ep: JSONObject): Boolean {
        if (ep.str("type") != "episode" || ep.truthy("watched")) return false
        val show = ep.str("grandparentRatingKey")
        val shows = i.settings.optJSONArray("spoilerShows") ?: return false
        return show.isNotEmpty() && (0 until shows.length()).any { Js.str(shows.opt(it)) == show }
    }

    private fun episodes(i: Inputs, tt: (String, Map<String, Any?>) -> String): Any? {
        if (i.episodes.isEmpty()) return null
        val rows = JSONArray()
        i.episodes.forEach { row ->
            val sp = spoiler(i, row)
            val pr = progress(row)
            rows.put(o(
                "img" to (if (row.truthy("thumb")) (ItemImages.person(row.str("thumb")) ?: "") else ""),
                "badge" to (if (row.opt("index") != null && !row.isNull("index")) "E" + Js.str(row.opt("index")) else ""),
                "title" to row.str("title"),
                "date" to (if (row.truthy("originallyAvailableAt")) ItemChips.date(row.opt("originallyAvailableAt"), i.env) else ""),
                "summary" to (if (row.truthy("summary") && !sp) row.str("summary") else ""),
                "watched" to row.truthy("watched"), "progress" to (if (pr > 0) pr / 100 else 0.0), "spoiler" to sp))
        }
        return o("head" to tt("mediaPlayerPage.episodeCountHeading", mapOf("count" to i.episodes.size)), "rows" to rows)
    }

    private fun episodeCode(row: JSONObject): String {
        val season = Js.number(row.opt("parentIndex")).let { if (it.isNaN()) 0.0 else it }
        val ep = Js.number(row.opt("index")).let { if (it.isNaN()) 0.0 else it }
        // formatEpisodeCode: both numbers or nothing, joined with a middle dot
        return if (season > 0 && ep > 0) "S${season.toLong()} · E${ep.toLong()}" else ""
    }

    /** `plexSquareArtUrl(squareArt)`: the square art at 1080 x 1080, quality 82; the plain backdrop when the title has none. */
    private fun squareArtUrl(item: JSONObject, device: ItemImages.Device): String? {
        val sq = item.str("squareArt")
        if (sq.isNotEmpty()) return ItemImages.resize(sq, 1080, 1080, 82)
        // no square art: the page's normal backdrop (art, else the poster)
        return ItemImages.backdrop(Js.str(if (item.truthy("art")) item.opt("art") else item.opt("thumb")), device)
    }

    private fun streamRows(i: Inputs): JSONArray {
        val item = i.item
        val infos = item.optJSONArray("mediaInfo") ?: JSONArray()
        val media = infos.optJSONObject(Math.min(Math.max(0, i.mediaIndex), Math.max(0, infos.length() - 1))) ?: infos.optJSONObject(0)
        val part = media?.optJSONArray("parts")?.optJSONObject(0)
        val rows = JSONArray()
        if (media == null && part == null) return rows
        val video = MediaLines.video(part?.optJSONObject("video") ?: JSONObject().put("width", media?.opt("width")).put("height", media?.opt("height")).put("bitrate", media?.opt("bitrate")).put("codec", media?.opt("videoCodec")))
        if (video.isNotEmpty()) rows.put(o("l" to i.strings.t("mediaPlayerPage.video", emptyMap()), "v" to video))
        val audio = i.audio?.let { MediaLines.audio(it).ifEmpty { it.str("displayTitle") } }.orEmpty()
        if (audio.isNotEmpty()) rows.put(o("l" to i.strings.t("mediaPlayerPage.audio", emptyMap()), "v" to audio))
        rows.put(o("l" to i.strings.t("mediaPlayerPage.subtitles", emptyMap()), "v" to (i.sub?.str("displayTitle")?.takeIf { it.isNotEmpty() } ?: i.strings.t("mediaPlayerPage.subtitlesOff", emptyMap()))))
        return rows
    }

    private fun rails(i: Inputs, tt: (String, Map<String, Any?>) -> String, keys: MutableList<List<String>>?): JSONArray {
        val item = i.item
        val out = JSONArray()
        if (i.seasons.isNotEmpty() && i.episodes.isEmpty()) {
            keys?.add(i.seasons.map { it.str("ratingKey") })
            out.put(o("kind" to "seasons", "head" to tt("mediaPlayerPage.seasonCountHeading", mapOf("count" to i.seasons.size)), "aside" to "",
                "items" to JSONArray().also { a -> i.seasons.forEach { r -> a.put(JSONArray().put(r.str("title")).also { x -> if (r.truthy("leafCount")) x.put(tt("common.episodeCount", mapOf("count" to Js.number(r.opt("leafCount")).toLong()))) }) } },
                "imgs" to JSONArray().also { a -> i.seasons.forEach { r -> a.put(if (r.truthy("thumb")) (ItemImages.person(r.str("thumb")) ?: "") else "") } },
                "state" to JSONArray().also { a -> i.seasons.forEach { r ->
                    val leaves = Js.number(r.opt("leafCount")).let { if (it.isNaN()) 0.0 else it }
                    val viewed = Js.number(r.opt("viewedLeafCount")).let { if (it.isNaN()) 0.0 else it }
                    a.put(o("img" to (r.truthy("thumb")), "watched" to (r.truthy("watched") || (leaves > 0 && viewed >= leaves)), "progress" to 0))
                } }))
        }
        val guestRows = list(item.optJSONArray("guestStars")).take(15)
        if (guestRows.isNotEmpty()) keys?.add(guestRows.map { Js.str(if (it.truthy("id")) it.opt("id") else it.opt("name")) })
        if (guestRows.isNotEmpty()) out.put(o("kind" to "cast", "head" to tt("mediaPlayerPage.guestStars", emptyMap()), "aside" to "",
            "items" to JSONArray().also { a -> guestRows.forEach { c -> a.put(JSONArray().put(c.str("name")).also { x -> if (c.truthy("role")) x.put(c.str("role")) }) } },
            "imgs" to JSONArray().also { a -> guestRows.forEach { c -> a.put(if (c.truthy("thumb")) (ItemImages.person(c.str("thumb")) ?: "") else "") } },
            "state" to JSONArray().also { a -> guestRows.forEach { c -> a.put(o("img" to c.truthy("thumb"), "watched" to false, "progress" to 0)) } }))
        val guests = list(item.optJSONArray("guestStars")).map { it.str("name").lowercase() }.toSet()
        val cast = list(item.optJSONArray("cast")).filter { it.str("name").lowercase() !in guests }.take(15)
        if (cast.isNotEmpty()) {
            keys?.add(cast.map { Js.str(if (it.truthy("id")) it.opt("id") else it.opt("name")) })
            val dirs = item.optJSONArray("directors")?.let { d -> (0 until d.length()).map { Js.str(d.opt(it)) } }.orEmpty().filter { it.isNotEmpty() }
            out.put(o("kind" to "cast", "head" to tt("mediaPlayerPage.castAndCrew", emptyMap()),
                "aside" to if (dirs.isNotEmpty()) tt("mediaPlayerPage.directedByNames", mapOf("names" to dirs.take(2).joinToString(", "))) else "",
                "items" to JSONArray().also { a -> cast.forEach { c -> a.put(JSONArray().put(c.str("name")).also { x -> if (c.truthy("role")) x.put(c.str("role")) }) } },
                "imgs" to JSONArray().also { a -> cast.forEach { c -> a.put(if (c.truthy("thumb")) (ItemImages.person(c.str("thumb")) ?: "") else "") } },
                "state" to JSONArray().also { a -> cast.forEach { c -> a.put(o("img" to c.truthy("thumb"), "watched" to false, "progress" to 0)) } }))
        }
        val extras = list(i.extras)
        if (extras.isNotEmpty()) {
            keys?.add(extras.map { it.str("ratingKey") })
            fun isTrailer(x: JSONObject) = Js.str(x.opt("extraType")).lowercase().let { e -> e == "1" || e == "trailer" } || Js.str(x.opt("extraSubtype")).lowercase().contains("trailer")
            out.put(o("kind" to "extras", "head" to tt("mediaPlayerPage.extras", emptyMap()), "aside" to "",
                "items" to JSONArray().also { a -> extras.forEach { x ->
                    val label = if (isTrailer(x)) tt("mediaPlayerPage.trailer", emptyMap()) else Js.str(if (x.truthy("extraSubtype")) x.opt("extraSubtype") else x.opt("type"))
                    val d = if (x.truthy("durationMs")) dur(Js.number(x.opt("durationMs"))).let { s -> if (s.isEmpty()) "" else " · $s" } else ""
                    a.put(JSONArray().put(x.str("title")).put(label + d))
                } },
                "imgs" to JSONArray().also { a -> extras.forEach { x -> a.put(if (x.truthy("thumb")) (ItemImages.person(x.str("thumb")) ?: "") else "") } },
                "state" to JSONArray().also { a -> extras.forEach { x -> a.put(o("img" to x.truthy("thumb"), "watched" to false, "progress" to 0)) } }))
        }
        list(i.related).filter { (it.optJSONArray("items")?.length() ?: 0) > 0 && it.optString("identifier") != "seasons" }.forEach { hub ->
            val rows = list(hub.optJSONArray("items"))
            keys?.add(rows.map { it.str("ratingKey") })
            out.put(o("kind" to "related", "head" to hub.str("title"), "aside" to serverName(rows, i.servers),
                "items" to JSONArray().also { a -> rows.forEach { r -> a.put(JSONArray(caption(r))) } },
                "imgs" to JSONArray().also { a -> rows.forEach { r -> a.put(ItemImages.card(r) ?: "") } },
                "state" to JSONArray().also { a -> rows.forEach { r ->
                    val watched = r.truthy("watched")
                    a.put(o("img" to (r.truthy("thumb") || r.truthy("episodeThumb")), "watched" to watched, "progress" to if (watched) 0 else progress(r) / 100))
                } }))
        }
        return out
    }
}

/** `formatMediaVideoLine` / `formatMediaAudioLine` (playerUtils): the Media info lines. */
object MediaLines {
    private fun num(v: Any?) = Js.number(v).let { if (it.isNaN()) 0.0 else it }
    private fun s(o: JSONObject, k: String) = o.opt(k).let { if (it == null || Js.isNullish(it)) "" else Js.str(it) }
    private fun mbps(b: Double) = if (b <= 0) "" else String.format(java.util.Locale.US, "%.1f Mbps", if (b >= 100000) b / 1e6 else b / 1000)
    private fun title(v: String) = Regex("""\b\w""").replace(v.trim()) { it.value.uppercase() }

    fun video(v: JSONObject?): String {
        if (v == null) return ""
        val dims = if (num(v.opt("width")) > 0 && num(v.opt("height")) > 0) "${num(v.opt("width")).toInt()}x${num(v.opt("height")).toInt()}" else ""
        val fps = s(v, "frameRate").trim()
        val fpsL = if (fps.isEmpty()) "" else if (Regex("fps|p$", RegexOption.IGNORE_CASE).containsMatchIn(fps)) fps else "$fps fps"
        val codec = listOf(s(v, "codec").uppercase(), s(v, "level"), title(s(v, "profile"))).filter { it.isNotEmpty() }.joinToString(" ")
        return listOf(dims, fpsL, mbps(num(v.opt("bitrate"))), codec).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    fun audio(a: JSONObject): String {
        val lang = s(a, "language").trim()
        val language = if (lang.isNotEmpty() && !Regex("^[a-z]{2,3}$", RegexOption.IGNORE_CASE).matches(lang)) lang else s(a, "displayTitle").substringBefore("(").trim().ifEmpty { lang }
        val layout = s(a, "channelLayout").trim().replace("(", " (").ifEmpty { if (num(a.opt("channels")) > 0) num(a.opt("channels")).toInt().toString() else "" }
        val n = num(a.opt("bitrate"))
        val kbps = if (n > 0) "${if (n >= 100000) Math.round(n / 1000) else Math.round(n)} kbps" else ""
        val sr = num(a.opt("samplingRate"))
        return listOf(language, s(a, "codec").uppercase(), layout, kbps, if (sr > 0) "${sr.toLong()} kHz" else "").filter { it.isNotEmpty() }.joinToString(" · ")
    }
}
