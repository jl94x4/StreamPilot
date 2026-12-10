package com.servermanagerportal.mediaplayer.data

/**
 * The title page's action row as data (stage 1 of native-page-model-design.md): which buttons exist, in what order, with which
 * icon, label key and state. A port of `MediaPlayerDetails.tsx` (TV branch, not phone), so the native page no longer needs the
 * web page to measure its buttons. Pure: no I/O, no clock; the caller passes every fact in [ActionInput].
 */
enum class ActionKind { PRIMARY_PILL, GLASS_PILL, GLASS_ICON }

data class ActionSpec(
    /** Same as the web's `data-tv-key` prefix: play, start-over, trailer-label, shuffle, radio, watched, watchlist, watch-together, playlist, info. */
    val id: String,
    val kind: ActionKind,
    /** Icon name; the play button uses "ring" when [fraction] > 0. */
    val icon: String,
    /** String key (resolved by the string source), or null for an icon-only button. */
    val labelKey: String?,
    val enabled: Boolean = true,
    /** Resume progress 0..1 for the play ring. */
    val fraction: Double = 0.0,
)

data class ActionInput(
    val type: String,
    val canPlay: Boolean = false,
    /** The show/season has an on-deck episode. */
    val onDeck: Boolean = false,
    /** What the watched button marks (the focused episode on episode/season pages, else the item). */
    val watched: Boolean = false,
    val watchlisted: Boolean = false,
    val viewedLeafCount: Int = 0,
    val leafCount: Int = 0,
    val itemWatched: Boolean = false,
    /** `shouldOfferResume` for the item the Play button would play (episode/season: the focused episode). */
    val resumeOffered: Boolean = false,
    val playTargetDurationMs: Long = 0,
    val playTargetViewOffsetMs: Long = 0,
    val hasTrailer: Boolean = false,
    val showPlaylists: Boolean = false,
    val watchTogetherAvailable: Boolean = false,
    /** Playing or about to play: disables play-like buttons. */
    val busy: Boolean = false,
    val tv: Boolean = true,
)

object ItemActions {
    private fun isMusic(type: String) = type == "artist" || type == "album" || type == "track"
    private fun isMedia(type: String) = type == "movie" || type == "episode" || type == "show" || type == "season"

    fun canPlay(i: ActionInput) = i.canPlay || i.type == "show" || i.type == "season" || isMusic(i.type) || i.onDeck

    fun canShuffle(type: String) = type == "show" || type == "season" || type == "playlist" || type == "collection" || type == "album" || type == "artist"

    /** Resume or start: shows/seasons by watched leaves, everything else by the play target's resume rule. */
    fun resumeLabelled(i: ActionInput): Boolean {
        if (i.tv && (i.type == "episode" || i.type == "season")) return i.resumeOffered
        if (i.type == "show" || i.type == "season") {
            val fully = i.itemWatched || (i.leafCount > 0 && i.viewedLeafCount >= i.leafCount)
            return !fully && i.viewedLeafCount > 0
        }
        return i.resumeOffered
    }

    fun resumeFraction(i: ActionInput): Double =
        if (resumeLabelled(i) && i.playTargetDurationMs > 0)
            Math.min(1.0, Math.max(0.0, i.playTargetViewOffsetMs.toDouble() / i.playTargetDurationMs)) else 0.0

    fun actionsFor(i: ActionInput): List<ActionSpec> {
        val out = ArrayList<ActionSpec>()
        val resume = resumeLabelled(i)
        val fraction = resumeFraction(i)
        if (canPlay(i)) {
            val label = if (resume) "resume" else if (i.tv && !isMusic(i.type)) "watch" else "play"
            out += ActionSpec("play", ActionKind.PRIMARY_PILL, if (fraction > 0) "ring" else "play", label, !i.busy, fraction)
        }
        if (resume) out += ActionSpec("start-over", ActionKind.GLASS_PILL, "rotate-ccw", null, !i.busy)
        if (i.tv && i.hasTrailer) out += ActionSpec("trailer-label", ActionKind.GLASS_PILL, "film", null, !i.busy)
        if (canShuffle(i.type)) out += ActionSpec("shuffle", ActionKind.GLASS_ICON, "shuffle", "shuffle", !i.busy)
        if (isMusic(i.type)) out += ActionSpec("radio", ActionKind.GLASS_ICON, "radio", "radio", !i.busy)
        if (isMedia(i.type)) out += ActionSpec("watched", ActionKind.GLASS_ICON, if (i.watched) "eye-off" else "eye", if (i.watched) "markUnwatched" else "markWatched")
        if (i.type == "movie" || i.type == "show")
            out += ActionSpec("watchlist", ActionKind.GLASS_ICON, if (i.watchlisted) "bookmark-check" else "bookmark", if (i.watchlisted) "removeFromWatchlist" else "addToWatchlist")
        if (i.watchTogetherAvailable && (i.type == "movie" || i.type == "episode"))
            out += ActionSpec("watch-together", ActionKind.GLASS_ICON, "users", "watchTogether", !i.busy)
        if (i.showPlaylists && isMedia(i.type)) out += ActionSpec("playlist", ActionKind.GLASS_ICON, "list-plus", "addToPlaylist")
        if (i.type == "movie" || i.type == "episode") out += ActionSpec("info", ActionKind.GLASS_ICON, "info", "fileInfo")
        return out
    }

    /** `formatPlayerDuration`: "45m", "1h", "1h 28m"; empty for nothing left. */
    fun formatDuration(ms: Long): String {
        val total = Math.round(ms / 60000.0)
        if (total <= 0) return ""
        if (total < 60) return "${total}m"
        val h = total / 60
        val m = total % 60
        return if (m > 0) "${h}h ${m}m" else "${h}h"
    }

    /**
     * The visible text on an action's pill, as the page builds it: the Play button's label, with "• 1h 28m left" appended
     * when there is something to resume (TV: no episode code). Other buttons are icon-only or take their label as is.
     */
    fun labelText(spec: ActionSpec, i: ActionInput, strings: Strings): String {
        val key = spec.labelKey ?: return ""
        val base = strings.t("mediaPlayerPage.$key")
        if (spec.id != "play") return base
        val left = if (resumeLabelled(i) && i.playTargetDurationMs > 0 && i.playTargetViewOffsetMs > 0)
            formatDuration(Math.max(0L, i.playTargetDurationMs - i.playTargetViewOffsetMs)) else ""
        return if (left.isEmpty()) base else "$base • $left ${strings.t("mediaPlayerPage.remaining")}"
    }

    /** The rows the native page needs for the buttons (what the page used to measure off its hidden row, minus the rects): key, primary, icon, label. */
    fun rows(i: ActionInput, ratingKey: String, strings: Strings, names: Boolean = false): org.json.JSONArray {
        val out = org.json.JSONArray()
        for (spec in actionsFor(i)) {
            val o = org.json.JSONObject().put("key", "${spec.id}:$ratingKey").put("primary", spec.kind == ActionKind.PRIMARY_PILL)
                .put("h", 28.34).put("icon", org.json.JSONObject().put("v", spec.icon).put("frac", spec.fraction))
            if (spec.kind != ActionKind.PRIMARY_PILL) o.put("w", 28.34)
            val text = labelText(spec, i, strings)
            if ((spec.kind == ActionKind.PRIMARY_PILL || (names && spec.kind == ActionKind.GLASS_ICON)) && text.isNotEmpty()) o.put("label", org.json.JSONObject().put("t", text))
            out.put(o)
        }
        out.put(org.json.JSONObject().put("key", "more:$ratingKey").put("primary", false).put("h", 28.34).put("w", 28.34).put("icon", org.json.JSONObject().put("v", "ellipsis-vertical").put("frac", 0.0)))
        return out
    }

    /** One line per field that differs between [rows] and the page's measured buttons (key, primary, icon name, ring fraction, label); empty when equal. */
    fun rowsDiff(synth: org.json.JSONArray, measured: org.json.JSONArray): List<String> {
        val out = ArrayList<String>()
        val m = (0 until measured.length()).mapNotNull { measured.optJSONObject(it) }
        if (synth.length() != m.size) { out.add("count kotlin=${synth.length()} page=${m.size}"); return out }
        for (idx in 0 until synth.length()) {
            val a = synth.getJSONObject(idx)
            val b = m[idx]
            val key = a.optString("key")
            if (key != b.optString("key")) out.add("$idx key kotlin=$key page=${b.optString("key")}")
            if (a.optBoolean("primary") != b.optBoolean("primary")) out.add("$key primary")
            val ia = a.optJSONObject("icon")
            val ib = b.optJSONObject("icon")
            if (ia?.optString("v") != ib?.optString("v")) out.add("$key icon kotlin=${ia?.optString("v")} page=${ib?.optString("v")}")
            if (Math.abs((ia?.optDouble("frac", 0.0) ?: 0.0) - (ib?.optDouble("frac", 0.0) ?: 0.0)) > 0.02) out.add("$key frac kotlin=${ia?.optDouble("frac")} page=${ib?.optDouble("frac")}")
            val la = a.optJSONObject("label")?.optString("t")
            val lb = b.optJSONObject("label")?.optString("t")?.replace(Regex("""\s+"""), " ")
            if (la != lb && !(la == null && lb.isNullOrEmpty())) out.add("$key label kotlin=$la page=$lb")
        }
        return out
    }

    fun fromJson(o: org.json.JSONObject) = ActionInput(
        type = o.optString("type"), canPlay = o.optBoolean("canPlay"), onDeck = o.optBoolean("onDeck"),
        watched = o.optBoolean("watched"), watchlisted = o.optBoolean("watchlisted"),
        viewedLeafCount = o.optInt("viewedLeafCount"), leafCount = o.optInt("leafCount"), itemWatched = o.optBoolean("itemWatched"),
        resumeOffered = o.optBoolean("resumeOffered"), playTargetDurationMs = o.optLong("playTargetDurationMs"),
        playTargetViewOffsetMs = o.optLong("playTargetViewOffsetMs"), hasTrailer = o.optBoolean("hasTrailer"),
        showPlaylists = o.optBoolean("showPlaylists"), watchTogetherAvailable = o.optBoolean("watchTogetherAvailable"),
        busy = o.optBoolean("busy"), tv = o.optBoolean("tv", true),
    )

    /** Shadow mode: null when Kotlin's list equals the web's measured ids (the part of each `data-tv-key` before ':'), else a one-line difference. */
    fun diff(input: ActionInput, measuredKeys: List<String>): String? {
        val kotlin = actionsFor(input).map { it.id }
        val web = measuredKeys.map { it.substringBefore(':') }.filter { it in KNOWN }
        return if (kotlin == web) null else "kotlin=$kotlin web=$web type=${input.type}"
    }

    private val KNOWN = setOf("play", "start-over", "trailer-label", "shuffle", "radio", "watched", "watchlist", "watch-together", "playlist", "info")
}
