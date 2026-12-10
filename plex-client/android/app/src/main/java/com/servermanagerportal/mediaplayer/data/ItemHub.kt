package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Page-model stage 7 (shadow): what a TV episode / season page shows for the episode in focus (`hubItem`), derived here
 * instead of in `MediaPlayerDetails`: heading, meta chips, rating pills, summary (with spoiler hiding), cast and crew, season tabs
 * and episode cards. Inputs are facts (item, focused episode, show seasons, episode rows); which episode is in focus is page state for now.
 */
object ItemHub {
    private fun num(v: Any?): Double = Js.number(v).let { if (it.isNaN()) 0.0 else it }

    /** `hideEpisodeSpoilers(settings, episode)`: only unwatched episodes of a show with spoiler hiding on. */
    fun hideSpoilers(spoilerShows: JSONArray?, episode: JSONObject?): Boolean {
        if (episode == null || episode.optString("type") != "episode") return false
        if (Js.truthy(episode.opt("watched"))) return false
        val show = Js.str(episode.opt("grandparentRatingKey"))
        if (show.isEmpty()) return false
        return (0 until (spoilerShows?.length() ?: 0)).any { Js.str(spoilerShows!!.opt(it)) == show }
    }

    fun episodeCode(item: JSONObject): String {
        val season = num(item.opt("parentIndex")); val ep = num(item.opt("index"))
        return if (season > 0 && ep > 0) "S${season.toLong()} · E${ep.toLong()}" else ""
    }

    /** `hubMetaChips`: [{l, i, a}] for the focused episode (or the season). */
    fun chips(item: JSONObject, hub: JSONObject, env: ItemChips.Env): JSONArray {
        val out = JSONArray()
        fun add(label: String, icon: String = "", accent: Boolean = false) { if (label.isNotEmpty()) out.put(JSONObject().put("l", label).put("i", icon).put("a", accent)) }
        val isEp = hub.optString("type") == "episode"
        if (isEp) add(episodeCode(hub).ifEmpty { if (!Js.isNullish(hub.opt("index"))) "E${Js.strNullish(hub.opt("index"))}" else "" })
        add(Js.str(if (Js.truthy(hub.opt("contentRating"))) hub.opt("contentRating") else item.opt("contentRating")))
        if (isEp) {
            val d = ItemChips.date(hub.opt("originallyAvailableAt"), env)
            if (d.isNotEmpty()) {
                val future = ItemChips.isFuture(hub.opt("originallyAvailableAt"), env)
                add(if (future) env.t("mediaPlayerPage.releasingOn", mapOf("date" to d)) else d, "cal", future)
            }
        } else if (Js.truthy(hub.opt("year"))) add(Js.str(hub.opt("year")), "cal")
        if (Js.truthy(hub.opt("durationMs"))) add(ItemChips.duration(hub.opt("durationMs")), "clock")
        val total = num(item.opt("leafCount")); val watched = num(item.opt("viewedLeafCount"))
        if (hub.optString("type") == "season" && total > 0) add(env.t("mediaPlayerPage.episodeProgressValue", mapOf("watched" to watched.toLong(), "total" to total.toLong())))
        if (Js.truthy(hub.opt("audienceRating"))) add(Js.str(hub.opt("audienceRating")), "star")
        val csm = hub.optJSONObject("commonSenseMedia")?.takeIf { Js.truthy(it.opt("ageLabel")) } ?: item.optJSONObject("commonSenseMedia")
        if (csm != null && Js.truthy(csm.opt("ageLabel"))) add(Js.str(csm.opt("ageLabel")), "csm")
        return out
    }

    /** `hubSummary` on an episode / season page. */
    fun summary(hub: JSONObject, hidden: Boolean, hiddenText: String): String =
        if (hidden) hiddenText else if (hub.optString("type") == "episode") Js.str(hub.opt("summary")) else ""

    /** `hubCastPeople` as the cast shelf cards: guest stars first, then the cast, each person once, up to 15. */
    fun cast(hub: JSONObject): JSONArray {
        val guests = Js.list(hub.opt("guestStars"))
        val names = guests.map { Js.str(it.opt("name")).lowercase() }.toSet()
        val people = guests + Js.list(hub.opt("cast")).filter { Js.str(it.opt("name")).lowercase() !in names }
        val out = JSONArray()
        people.filter { Js.truthy(it.opt("name")) }.take(15).forEach { a ->
            val c = JSONObject().put("key", Js.str(if (Js.truthy(a.opt("id"))) a.opt("id") else a.opt("name")))
                .put("title", Js.str(a.opt("name"))).put("sub", Js.str(a.opt("role")))
            ItemImages.person(Js.str(a.opt("thumb")))?.let { c.put("img", it) }
            out.put(c)
        }
        return out
    }

    private fun seasonLabel(row: JSONObject, t: (String, Map<String, Any?>) -> String): String {
        if (!Js.isNullish(row.opt("index")) && num(row.opt("index")) == 0.0) return Js.str(if (Js.truthy(row.opt("title"))) row.opt("title") else t("common.specials", emptyMap()))
        if (Js.truthy(row.opt("title"))) return Js.str(row.opt("title"))
        if (!Js.isNullish(row.opt("index"))) return t("common.seasonN", mapOf("number" to Js.strNullish(row.opt("index"))))
        return t("mediaPlayerPage.seasons", emptyMap())
    }

    /** The season pill row: "Show" first (when the show is known), then one pill per season; [activeKey] is the season in view. */
    fun tabs(showKey: String, seasons: List<JSONObject>, activeKey: String, t: (String, Map<String, Any?>) -> String): JSONArray {
        val out = JSONArray()
        if (seasons.isEmpty()) return out
        if (showKey.isNotEmpty()) out.put(JSONObject().put("key", "show:$showKey").put("label", "Show").put("active", false))
        seasons.forEach { s -> out.put(JSONObject().put("key", "season:${Js.str(s.opt("ratingKey"))}").put("label", seasonLabel(s, t)).put("active", Js.str(s.opt("ratingKey")) == activeKey)) }
        return out
    }

    /** Episode cards of the page's rail (rows already carry remembered progress). */
    fun episodes(rows: List<JSONObject>, spoilerShows: JSONArray?, chips: Boolean = false): JSONArray {
        val out = JSONArray()
        rows.forEach { row ->
            val duration = num(row.opt("durationMs")); val offset = num(row.opt("viewOffsetMs"))
            val pct = if (duration <= 0 || offset <= 0) 0.0 else Math.min(100.0, Math.max(2.0, offset / duration * 100))
            out.put(JSONObject().put("key", Js.str(row.opt("ratingKey"))).put("img", ItemImages.person(Js.str(row.opt("thumb"))) ?: "")
                .put("label", if (!Js.isNullish(row.opt("index"))) "E${Js.strNullish(row.opt("index"))}" else "")
                .put("chips", if (chips) (0 until ItemExtras.techPills(row).length()).joinToString(" ") { ItemExtras.techPills(row).getJSONObject(it).optString("l") }.uppercase() else "").put("watched", row.opt("watched") == true).put("progress", Js.json(Math.round(pct) / 100.0)).put("spoiler", hideSpoilers(spoilerShows, row)))
        }
        return out
    }

    private fun subtitleDefault(rows: List<JSONObject>, mode: String, burn: String): JSONObject? {
        val value = mode.ifEmpty { "forced" }
        if (value == "off" || rows.isEmpty()) return null
        val text = rows.filter { !PlayService.subtitleCodecNeedsBurn(it.opt("codec"), burn.ifEmpty { "auto" }, native = true) }
        if (value == "forced") return text.firstOrNull { it.optBoolean("forced") } ?: rows.firstOrNull { it.optBoolean("forced") }
        return text.firstOrNull { !it.optBoolean("forced") } ?: rows.firstOrNull { !it.optBoolean("forced") } ?: text.firstOrNull() ?: rows.firstOrNull()
    }

    /** `episodeTrackChips(ep, prefs)`: the audio / subtitle this episode plays, as {audio, subs}; null before its streams are known. */
    fun trackChips(ep: JSONObject, settings: JSONObject, memory: PlayerMemory): JSONObject? {
        val part = ep.optJSONArray("mediaInfo")?.optJSONObject(0)?.optJSONArray("parts")?.optJSONObject(0) ?: return null
        fun rows(name: String) = part.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        val audioRows = rows("audio")
        if (audioRows.isEmpty()) return null
        val subRows = rows("subtitles")
        val saved = memory.readAvChoice(Js.str(if (Js.truthy(ep.opt("grandparentRatingKey"))) ep.opt("grandparentRatingKey") else ep.opt("parentRatingKey")), Js.str(ep.opt("ratingKey")))
        val withId = { r: List<JSONObject> -> JSONArray(r.filter { Js.truthy(it.opt("id")) }) }
        val resolved = memory.resolve(saved, PlayerMemory.tracks(withId(audioRows)), PlayerMemory.tracks(withId(subRows)))
        fun byId(r: List<JSONObject>, id: String?) = if (id.isNullOrEmpty()) null else r.firstOrNull { Js.str(it.opt("id")) == id }
        val lang = settings.optString("audioLanguage").lowercase().trim()
        val base = lang.split(Regex("[-_]"))[0]
        val byLang = if (lang.isEmpty()) null else audioRows.firstOrNull { row ->
            val blob = Js.str(if (Js.truthy(row.opt("languageTag"))) row.opt("languageTag") else row.opt("language")).lowercase()
            blob == lang || (base.isNotEmpty() && (blob.startsWith(base) || blob.contains(base)))
        }
        val audio = byId(audioRows, resolved["audioStreamId"]) ?: byLang ?: audioRows.firstOrNull { it.optBoolean("selected") } ?: audioRows.firstOrNull()
        val sub: JSONObject? = when {
            resolved["subtitleStreamId"] == "0" -> null
            !resolved["subtitleStreamId"].isNullOrEmpty() -> byId(subRows, resolved["subtitleStreamId"])
            else -> {
                val mode = settings.optString("subtitleMode", "forced").ifEmpty { "forced" }
                val plex = subRows.firstOrNull { it.optBoolean("selected") }
                if (mode == "off" || subRows.isEmpty()) null else plex ?: subtitleDefault(subRows, mode, settings.optString("burnSubtitles", "auto"))
            }
        }
        return ItemExtras.trackChips(audio, sub)
    }

    /** The page's `techSpec` for the focused episode. */
    fun techSpec(ep: JSONObject, settings: JSONObject, memory: PlayerMemory): JSONObject {
        val pills = ItemExtras.techPills(ep)
        val chips = trackChips(ep, settings, memory)
        return JSONObject().put("pills", pills).put("audio", chips?.optString("audio") ?: "").put("subs", chips?.optString("subs") ?: "").put("tracks", chips != null)
    }

    /** Differences from the page's extras, one short line each. */
    fun diff(own: JSONObject, page: JSONObject): List<String> {
        val out = ArrayList<String>()
        if (own.optString("heading") != page.optString("heading")) out.add("heading own='${own.optString("heading").take(40)}' page='${page.optString("heading").take(40)}'")
        if (own.optString("summary") != page.optString("summary")) out.add("summary own='${own.optString("summary").take(40)}' page='${page.optString("summary").take(40)}'")
        out.addAll(ItemChips.diff(own.optJSONArray("chips") ?: JSONArray(), page.optJSONArray("chips")))
        out.addAll(ItemChips.pillsDiff(own.optJSONArray("pills") ?: JSONArray(), page.optJSONArray("pills")))
        fun text(a: JSONArray?, vararg f: String) = (0 until (a?.length() ?: 0)).map { i -> a!!.optJSONObject(i)?.let { o -> f.joinToString("|") { o.opt(it).toString() } } ?: "" }
        val tabsA = text(own.optJSONArray("tabs"), "key", "label", "active"); val tabsB = text(page.optJSONArray("tabs"), "key", "label", "active")
        if (tabsA != tabsB) out.add("tabs own=${tabsA.take(3)} page=${tabsB.take(3)}")
        val epA = text(own.optJSONArray("episodes"), "key", "img", "label", "watched", "progress", "spoiler"); val epB = text(page.optJSONArray("episodes"), "key", "img", "label", "watched", "progress", "spoiler")
        if (epA != epB) out.add("episodes own=${epA.size} page=${epB.size} first-diff own=${epA.zip(epB).firstOrNull { it.first != it.second }?.first?.takeLast(400)} page=${epA.zip(epB).firstOrNull { it.first != it.second }?.second?.takeLast(400)}")
        out.addAll(ItemExtras.techDiff(own.optJSONObject("techSpec") ?: JSONObject(), page.optJSONObject("techSpec")))
        val rails = page.optJSONArray("rails") ?: JSONArray()
        val cast = (0 until rails.length()).mapNotNull { rails.optJSONObject(it) }.firstOrNull { it.optString("kind") == "cast" }
        val castA = text(own.optJSONArray("cast"), "key", "title", "sub", "img"); val castB = text(cast?.optJSONArray("cards"), "key", "title", "sub", "img")
        if (castA != castB) out.add("cast own=${castA.size} page=${castB.size}")
        return out
    }
}
