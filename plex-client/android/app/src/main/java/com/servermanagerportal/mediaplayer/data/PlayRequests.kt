package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/** The facts the title page's Watch / Start over / Shuffle buttons decide from (page model stage 3a). */
data class PlayFacts(
    val itemKey: String,
    val itemType: String,
    /** The episode or title the page resolved as the play target (focused episode, spotlight, on-deck); the page still owns that choice. */
    val targetKey: String,
    val targetType: String,
    val versionCount: Int,
    val savedVersion: Int?,
    val mediaIndex: Int,
    val audioStreamId: String,
    val subtitleStreamId: String,
)

enum class PlayAction { PLAY, START_OVER, SHUFFLE }

/** Ask which version first, or play [target] with [opts] (values as the page's `PlayerPlayOptions` carry them, kept as text for comparison). */
sealed class PlayDecision {
    object Pick : PlayDecision() { override fun toString() = "pick" }
    data class Play(val target: String, val opts: Map<String, String>) : PlayDecision()
}

/**
 * Port of `resolvePlay` / `playOpts` in `MediaPlayerDetails.tsx`: what a press on Watch, Start over or Shuffle hands to `onPlay`.
 * Pure. Shadow mode compares it with the page's own answer; nothing plays from here yet.
 */
object PlayRequests {
    fun playOpts(f: PlayFacts): Map<String, String> {
        val opts = linkedMapOf<String, String>()
        if (f.versionCount > 1) {
            if (f.savedVersion != null && f.savedVersion < f.versionCount) opts["mediaIndex"] = f.savedVersion.toString()
        } else {
            opts["mediaIndex"] = f.mediaIndex.toString()
        }
        if (f.itemType == "movie" || f.itemType == "episode") {
            if (f.audioStreamId.isNotEmpty()) opts["audioStreamId"] = f.audioStreamId
            // An explicit choice once the picker is shown: '' means Off, sent as "0".
            opts["subtitleStreamId"] = f.subtitleStreamId.ifEmpty { "0" }
        }
        return opts
    }

    fun resolve(f: PlayFacts, action: PlayAction): PlayDecision = when (action) {
        PlayAction.SHUFFLE -> PlayDecision.Play(f.itemKey, mapOf("shuffle" to "true", "skipResume" to "true", "offsetMs" to "0"))
        PlayAction.START_OVER -> PlayDecision.Play(
            f.targetKey,
            playOpts(f) + mapOf("skipResume" to "true", "offsetMs" to "0", "playFromHere" to (f.targetType == "episode").toString()),
        )
        PlayAction.PLAY -> {
            fun withIndex(i: Int) = PlayDecision.Play(f.targetKey, playOpts(f) + ("mediaIndex" to i.toString()))
            if (f.versionCount > 1) {
                if (f.savedVersion != null && f.savedVersion < f.versionCount) withIndex(f.savedVersion) else PlayDecision.Pick
            } else if (f.itemType == "show" || f.itemType == "season") {
                PlayDecision.Play(f.itemKey, emptyMap())
            } else {
                withIndex(f.mediaIndex)
            }
        }
    }

    fun factsFromJson(o: JSONObject) = PlayFacts(
        itemKey = o.optString("itemKey"), itemType = o.optString("itemType"),
        targetKey = o.optString("targetKey"), targetType = o.optString("targetType"),
        versionCount = o.optInt("versionCount"), savedVersion = if (o.isNull("savedVersion") || !o.has("savedVersion")) null else o.optInt("savedVersion"),
        mediaIndex = o.optInt("mediaIndex"), audioStreamId = o.optString("audioStreamId"), subtitleStreamId = o.optString("subtitleStreamId"),
    )

    fun decisionFromJson(o: JSONObject): PlayDecision {
        if (o.optString("kind") == "pick") return PlayDecision.Pick
        val opts = linkedMapOf<String, String>()
        val raw = o.optJSONObject("opts")
        if (raw != null) for (k in raw.keys()) if (!raw.isNull(k)) opts[k] = raw.get(k).toString()
        return PlayDecision.Play(o.optString("target"), opts)
    }

    /** Null when the two agree, else a short description of the first difference. */
    fun diff(kotlin: PlayDecision, web: PlayDecision): String? {
        if (kotlin is PlayDecision.Pick || web is PlayDecision.Pick) return if (kotlin == web) null else "kotlin=$kotlin web=$web"
        val k = kotlin as PlayDecision.Play
        val w = web as PlayDecision.Play
        if (k.target != w.target) return "target kotlin=${k.target} web=${w.target}"
        val keys = (k.opts.keys + w.opts.keys).toSortedSet()
        for (key in keys) if (k.opts[key] != w.opts[key]) return "opts.$key kotlin=${k.opts[key]} web=${w.opts[key]}"
        return null
    }
}
