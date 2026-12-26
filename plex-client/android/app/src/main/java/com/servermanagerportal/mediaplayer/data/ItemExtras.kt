package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Page-model stage 4a: the plain-data part of what the title page hands the native page as `extras` (see `ItemPage`),
 * derived here from the item and its related hubs instead of in `DetailsNativePage`. Movie / show pages only (the episode
 * hub, season tabs and episode cards come in a later slice). Image URLs, chips, rating pills and tech pills are not here yet.
 *
 * Fields: title, tagline, summary, castSub, rails [{title, kind, seasons?, cards [{key, title, sub, watched?}]}].
 * Shadow mode: the page sends its own extras and `diff` names every field that differs.
 */
object ItemExtras {
    /** `directedBy` is the page's localised "Directed by {names}" template (`{names}` is replaced). */
    fun derive(item: JSONObject, related: JSONArray, castTitle: String, directedBy: String, hubSummary: String? = null, device: ItemImages.Device? = null): JSONObject {
        val out = JSONObject()
        if (device != null) {
            ItemImages.backdrop(Js.str(if (Js.truthy(item.opt("art"))) item.opt("art") else item.opt("thumb")), device)?.let { out.put("backdrop", it) }
            ItemImages.logo(Js.str(item.opt("logo")))?.let { out.put("logo", it) }
        }
        out.put("title", Js.str(item.opt("title")))
        out.put("tagline", Js.str(item.opt("tagline")))
        out.put("summary", hubSummary ?: Js.str(item.opt("summary")))
        val dirs = item.optJSONArray("directors")
        val directors = (0 until (dirs?.length() ?: 0)).map { Js.str(dirs!!.opt(it)) }.filter { it.isNotEmpty() }
        out.put("castSub", if (directors.isEmpty()) "" else directedBy.replace("{names}", directors.take(2).joinToString(", ")))
        val rails = JSONArray()
        val hubs = (0 until related.length()).mapNotNull { related.optJSONObject(it) }
        fun addHub(hub: JSONObject) {
            val items = hub.optJSONArray("items") ?: return
            if (items.length() == 0) return
            val cards = JSONArray()
            for (i in 0 until items.length()) {
                val row = items.optJSONObject(i) ?: continue
                val card = JSONObject().put("key", Js.str(row.opt("ratingKey"))).put("title", Js.str(row.opt("title")))
                        .put("sub", if (Js.str(row.opt("type")) == "movie") BrowseCards.posterSub(row) else if (Js.truthy(row.opt("year"))) Js.str(row.opt("year")) else "")
                        .put("watched", row.opt("watched") == true)
                if (device != null) ItemImages.card(row)?.let { card.put("img", it) }
                cards.put(card)
            }
            rails.put(JSONObject().put("title", Js.str(hub.opt("title"))).put("seasons", hub.optString("identifier") == "seasons").put("kind", "poster").put("cards", cards))
        }
        // a show's seasons come first, then its cast, then the other shelves
        hubs.filter { it.optString("identifier") == "seasons" }.forEach { addHub(it) }
        val guests = Js.list(item.opt("guestStars")).map { Js.str(it.opt("name")).lowercase() }.toSet()
        val cast = JSONArray()
        Js.list(item.opt("cast")).filter { Js.str(it.opt("name")).lowercase() !in guests }.take(15).forEach { actor ->
            val c = JSONObject().put("key", Js.str(if (Js.truthy(actor.opt("id"))) actor.opt("id") else actor.opt("name")))
                .put("title", Js.str(actor.opt("name"))).put("sub", Js.str(actor.opt("role")))
            if (device != null) ItemImages.person(Js.str(actor.opt("thumb")))?.let { c.put("img", it) }
            cast.put(c)
        }
        // Cast & Crew, as Plex shows it: the actors, then the director(s), writer(s) and producer(s) with their job under the name
        val seen = HashSet<String>()
        for (i in 0 until cast.length()) seen.add(cast.getJSONObject(i).optString("title").lowercase())
        var crew = 0
        for ((field, job) in listOf("directorPeople" to "Director", "writerPeople" to "Writer", "producerPeople" to "Producer")) {
            for (p in Js.list(item.opt(field))) {
                val name = Js.str(p.opt("name"))
                if (name.isEmpty() || crew >= 12 || !seen.add(name.lowercase())) continue
                val c = JSONObject().put("key", Js.str(if (Js.truthy(p.opt("id"))) p.opt("id") else name)).put("title", name).put("sub", job)
                if (device != null) ItemImages.person(Js.str(p.opt("thumb")))?.let { c.put("img", it) }
                cast.put(c); crew++
            }
        }
        if (cast.length() > 0) rails.put(JSONObject().put("title", castTitle).put("kind", "cast").put("cards", cast))
        hubs.filter { it.optString("identifier") != "seasons" }.forEach { addHub(it) }
        out.put("rails", rails)
        return out
    }

    /** Every difference between this derivation and the page's extras, one short line each; empty when they agree. */
    fun diff(kotlin: JSONObject, page: JSONObject): List<String> {
        val out = ArrayList<String>()
        for (f in listOf("title", "tagline", "summary", "castSub", "backdrop", "logo")) {
            if (!kotlin.has(f)) continue
            val a = kotlin.optString(f)
            val b = page.optString(f)
            if (a != b) out.add("$f kotlin='${a.take(60)}' page='${b.take(60)}'")
        }
        val ra = kotlin.optJSONArray("rails") ?: JSONArray()
        val rb = page.optJSONArray("rails") ?: JSONArray()
        // rails of kind 'extra' (trailers) are built by the page from the extras route and are not derived here yet
        val pageRails = (0 until rb.length()).mapNotNull { rb.optJSONObject(it) }.filter { it.optString("kind") != "extra" }
        if (ra.length() != pageRails.size) out.add("rails count kotlin=${ra.length()} page=${pageRails.size}")
        for (i in 0 until minOf(ra.length(), pageRails.size)) {
            val a = ra.getJSONObject(i)
            val b = pageRails[i]
            if (a.optString("title") != b.optString("title")) out.add("rail $i title kotlin='${a.optString("title")}' page='${b.optString("title")}'")
            if (a.optString("kind") != b.optString("kind")) out.add("rail $i kind")
            if (a.optBoolean("seasons") != b.optBoolean("seasons")) out.add("rail $i seasons")
            val ca = a.optJSONArray("cards") ?: JSONArray()
            val cb = b.optJSONArray("cards") ?: JSONArray()
            if (ca.length() != cb.length()) { out.add("rail $i cards kotlin=${ca.length()} page=${cb.length()}"); continue }
            for (j in 0 until ca.length()) {
                val x = ca.getJSONObject(j)
                val y = cb.getJSONObject(j)
                for (f in listOf("key", "title", "sub", "img")) if (x.has(f) && x.optString(f) != y.optString(f)) out.add("rail $i card $j $f kotlin='${x.optString(f)}' page='${y.optString(f)}'")
                if (a.optString("kind") == "poster" && x.optBoolean("watched") != y.optBoolean("watched")) out.add("rail $i card $j watched")
            }
        }
        return out
    }

    // ---- technical pills (playerUtils fileInfoPills / MediaPlayerDetails trackChipLabels) ----

    private fun scanLetter(scanType: String, existing: String): String {
        Regex("""^(\d+)\s*([pi])$""").find(existing.lowercase())?.let { return it.groupValues[2] }
        val scan = scanType.lowercase()
        return if (scan.startsWith("i") || scan.contains("interlace")) "i" else "p"
    }

    /** `formatPlayerResolution(height, videoResolution, scanType)`. */
    fun formatResolution(height: Any?, videoResolution: Any?, scanType: Any?): String {
        val res = Js.str(videoResolution).lowercase()
        val h = Js.number(height).let { if (it.isNaN()) 0.0 else it }
        val letter = scanLetter(Js.str(scanType), res)
        if (res.contains("4k") || res.contains("2160") || h >= 2160) return "4K"
        if (res.contains("1080") || h >= 1080) return "1080$letter"
        if (res.contains("720") || h >= 720) return "720$letter"
        if (res.contains("576") || h >= 576) return "576$letter"
        if (res.contains("480") || h >= 480) return "480$letter"
        Regex("""^(\d+)\s*([pi])$""").find(res)?.let { return it.groupValues[1] + it.groupValues[2] }
        if (Regex("""^\d+$""").matches(res)) return "$res$letter"
        if (Js.truthy(videoResolution)) return Js.str(videoResolution)
        if (h != 0.0) return "${h.toLong()}$letter"
        return ""
    }

    private fun resolutionTone(label: String): String {
        val v = label.lowercase()
        return when {
            v.contains("4k") || v.contains("2160") -> "4k"
            v.contains("1080") -> "1080"
            v.contains("720") -> "720"
            else -> "sd"
        }
    }

    private fun videoTone(codec: String): String {
        val v = codec.lowercase()
        return when {
            Regex("""hevc|h\.?265|x265|hev1""").containsMatchIn(v) -> "hevc"
            Regex("""av1|av01""").containsMatchIn(v) -> "av1"
            Regex("""vp9""").containsMatchIn(v) -> "vp9"
            Regex("""h\.?264|x264|avc""").containsMatchIn(v) -> "h264"
            else -> "other"
        }
    }

    private fun audioTone(codec: String): String {
        val v = codec.lowercase()
        return when {
            Regex("""truehd|atmos|mlp""").containsMatchIn(v) -> "truehd"
            Regex("""eac3|e-ac-3|ec-3""").containsMatchIn(v) -> "eac3"
            Regex("""ac3|ac-3""").containsMatchIn(v) -> "ac3"
            Regex("""dts|dca""").containsMatchIn(v) -> "dts"
            Regex("""\baac\b|mp4a""").containsMatchIn(v) -> "aac"
            Regex("""flac""").containsMatchIn(v) -> "flac"
            else -> "other"
        }
    }

    private fun codecLabel(codec: String) = codec.replace('_', '-').uppercase()

    /** `fileInfoPills(item)`: [{l, tone}] for resolution, video codec, audio codec (first version / media). */
    fun techPills(item: JSONObject): JSONArray {
        val version = item.optJSONArray("versions")?.optJSONObject(0)
        val media = item.optJSONArray("mediaInfo")?.optJSONObject(0)
        fun pick(a: Any?, b: Any?): Any? = if (Js.truthy(a)) a else b
        val scan = pick(version?.opt("scanType"), media?.opt("scanType"))
        val resolution = formatResolution(pick(version?.opt("height"), media?.opt("height")), pick(version?.opt("resolution"), media?.opt("videoResolution")), scan)
        val video = Js.str(pick(version?.opt("videoCodec"), media?.opt("videoCodec"))).trim()
        val audio = Js.str(pick(version?.opt("audioCodec"), media?.opt("audioCodec"))).trim()
        val out = JSONArray()
        if (resolution.isNotEmpty()) out.put(JSONObject().put("l", resolution).put("tone", resolutionTone(resolution)))
        if (video.isNotEmpty()) out.put(JSONObject().put("l", codecLabel(video)).put("tone", videoTone(video)))
        if (audio.isNotEmpty()) out.put(JSONObject().put("l", codecLabel(audio)).put("tone", audioTone(audio)))
        return out
    }

    private fun channelLayout(channels: Any?): String {
        val n = Js.number(channels).let { if (it.isNaN()) 0.0 else it }
        return when (n) { 1.0 -> "Mono"; 2.0 -> "2.0"; 6.0 -> "5.1"; 8.0 -> "7.1"; else -> if (n > 0) "${n.toLong()}ch" else "" }
    }

    private fun trackLang(t: JSONObject): String = Js.str(if (Js.truthy(t.opt("language"))) t.opt("language") else t.opt("languageTag")).trim()
    private fun trackCodec(t: JSONObject): String = codecLabel(Js.str(t.opt("codec")))

    /** `trackChipLabels(audio, sub)` -> {audio, subs}. */
    fun trackChips(audio: JSONObject?, sub: JSONObject?): JSONObject {
        val audioLabel = if (audio == null) "" else {
            val detail = listOf(trackCodec(audio), channelLayout(audio.opt("channels"))).filter { it.isNotEmpty() }.joinToString(" ")
            listOf(trackLang(audio).ifEmpty { "Unknown" }, if (detail.isNotEmpty()) "($detail)" else "").filter { it.isNotEmpty() }.joinToString(" ")
        }
        val subLabel = if (sub == null) "Off" else {
            val name = listOf(trackLang(sub).ifEmpty { "Unknown" }, if (sub.optBoolean("forced")) "Forced" else "").filter { it.isNotEmpty() }.joinToString(" ")
            listOf(name, if (trackCodec(sub).isNotEmpty()) "(${trackCodec(sub)})" else "").filter { it.isNotEmpty() }.joinToString(" ")
        }
        return JSONObject().put("audio", audioLabel).put("subs", subLabel)
    }

    /** The page's `techSpec` ({pills, audio, subs, tracks}) for a movie page. */
    fun techSpec(item: JSONObject, audio: JSONObject?, sub: JSONObject?): JSONObject {
        val pills = techPills(item)
        val chips = if (pills.length() > 0) trackChips(audio, sub) else null
        return JSONObject().put("pills", pills).put("audio", chips?.optString("audio") ?: "").put("subs", chips?.optString("subs") ?: "").put("tracks", chips != null)
    }

    fun techDiff(kotlin: JSONObject, page: JSONObject?): List<String> {
        if (page == null) return emptyList()
        val out = ArrayList<String>()
        val a = kotlin.optJSONArray("pills") ?: JSONArray()
        val b = page.optJSONArray("pills") ?: JSONArray()
        if (a.length() != b.length()) out.add("tech pills kotlin=$a page=$b")
        else for (i in 0 until a.length()) {
            val x = a.getJSONObject(i); val y = b.getJSONObject(i)
            if (x.optString("l") != y.optString("l") || x.optString("tone") != y.optString("tone")) out.add("tech pill $i kotlin=$x page=$y")
        }
        for (f in listOf("audio", "subs")) if (kotlin.optString(f) != page.optString(f)) out.add("tech $f kotlin='${kotlin.optString(f)}' page='${page.optString(f)}'")
        if (kotlin.optBoolean("tracks") != page.optBoolean("tracks")) out.add("tech tracks")
        return out
    }
}
