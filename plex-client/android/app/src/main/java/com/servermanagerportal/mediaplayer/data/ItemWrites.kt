package com.servermanagerportal.mediaplayer.data

/**
 * Stage 2 of native-page-model-design.md: the title page's user-state writes (watched, watchlist, rating) as a pure reducer.
 * A port of `onWatchedPress`, `confirmSeasonWatched`, `onWatchlistPress` and `rateItem` in MediaPlayerDetails.tsx, optimistic update and
 * revert included. No I/O: [reduce] returns the new state and the [Effect]s for a runner to carry out, whose outcome comes back as an event.
 */
data class EpisodeState(val key: String, val watched: Boolean, val viewOffsetMs: Long = 0)

data class WritesState(
    val type: String,
    val key: String,
    val watched: Boolean = false,
    val viewOffsetMs: Long = 0,
    val viewedLeafCount: Int = 0,
    val leafCount: Int = 0,
    val watchlisted: Boolean = false,
    /** 0-10 as Plex stores it; 0 = none. */
    val userRating: Int = 0,
    /** TV episode / season pages: the episode the remote is on (the watched button marks only this one). */
    val focusedEpisode: EpisodeState? = null,
    /** A season's episodes, kept so a season write can mark them all. */
    val episodes: List<EpisodeState> = emptyList(),
)

sealed class WriteOp {
    data class Watched(val key: String, val next: Boolean, val scope: Scope, val announce: Boolean = false) : WriteOp() { enum class Scope { ITEM, EPISODE, SEASON } }
    data class Watchlist(val next: Boolean) : WriteOp()
    data class Rating(val value: Int) : WriteOp()
}

sealed class WriteEvent {
    object WatchedPressed : WriteEvent()
    /** The item menu's Mark watched / Mark unwatched: an explicit value for the page's own item, with a success toast. */
    data class WatchedSet(val next: Boolean) : WriteEvent()
    object SeasonConfirmed : WriteEvent()
    object WatchlistPressed : WriteEvent()
    data class RatePressed(val stars: Int) : WriteEvent()
    data class Succeeded(val op: WriteOp) : WriteEvent()
    data class Failed(val op: WriteOp) : WriteEvent()
    /** Watch / Start over / Shuffle pressed; [facts] are what the page resolved (target, versions, picks). Changes no state. */
    data class PlayPressed(val action: PlayAction, val facts: PlayFacts) : WriteEvent()
}

sealed class Effect {
    data class Write(val op: WriteOp) : Effect()
    /** Ask before marking a whole season watched. */
    object ConfirmSeason : Effect()
    /** [key] is a string key (actionError, addedToWatchlist, removedFromWatchlist, ratingSaved, ratingCleared). */
    data class Toast(val key: String, val error: Boolean = false) : Effect()
    /** Play [target] with [opts] (the page's `PlayerPlayOptions`, as text). */
    data class Start(val target: String, val opts: Map<String, String>) : Effect()
    /** Ask which version first. */
    object PickVersion : Effect()
}

data class Reduced(val state: WritesState, val effects: List<Effect> = emptyList())

object ItemWrites {
    /** Mark one item (movie / episode / show): watched, progress cleared, a show's watched count follows. */
    private fun paintItem(s: WritesState, watched: Boolean): WritesState = s.copy(
        watched = watched, viewOffsetMs = 0, // Plex clears the progress either way
        viewedLeafCount = if (s.type == "show") (if (watched) (if (s.leafCount > 0) s.leafCount else s.viewedLeafCount) else 0) else s.viewedLeafCount,
    )

    /** Mark the focused episode; on a season page its watched count moves by one. */
    private fun paintEpisode(s: WritesState, key: String, watched: Boolean): WritesState {
        fun patch(e: EpisodeState) = if (e.key == key) e.copy(watched = watched, viewOffsetMs = 0) else e
        var n = s.copy(episodes = s.episodes.map(::patch), focusedEpisode = s.focusedEpisode?.let(::patch))
        if (s.key == key) return paintItem(n, watched)
        if (s.type == "season") {
            val viewed = Math.max(0, s.viewedLeafCount + (if (watched) 1 else -1))
            n = n.copy(viewedLeafCount = viewed, watched = viewed >= s.leafCount)
        }
        return n
    }

    /** A whole season: the item, its count and every episode. */
    private fun paintSeason(s: WritesState, watched: Boolean) = s.copy(
        watched = watched, viewOffsetMs = if (watched) 0 else s.viewOffsetMs,
        viewedLeafCount = if (watched) (if (s.leafCount > 0) s.leafCount else s.viewedLeafCount) else 0,
        episodes = s.episodes.map { it.copy(watched = watched, viewOffsetMs = 0) },
    )

    fun reduce(s: WritesState, e: WriteEvent): Reduced = when (e) {
        is WriteEvent.PlayPressed -> Reduced(s, listOf(when (val d = PlayRequests.resolve(e.facts, e.action)) {
            PlayDecision.Pick -> Effect.PickVersion
            is PlayDecision.Play -> Effect.Start(d.target, d.opts)
        }))
        WriteEvent.WatchedPressed -> {
            val ep = s.focusedEpisode
            if (ep != null && ep.key != s.key) {
                val op = WriteOp.Watched(ep.key, !ep.watched, WriteOp.Watched.Scope.EPISODE)
                Reduced(paintEpisode(s, ep.key, op.next), listOf(Effect.Write(op)))
            } else if (s.type == "season" && !s.watched) {
                Reduced(s, listOf(Effect.ConfirmSeason))
            } else {
                val next = !s.watched
                if (s.type == "season") Reduced(s, listOf(Effect.Write(WriteOp.Watched(s.key, next, WriteOp.Watched.Scope.SEASON))))
                else Reduced(paintItem(s, next), listOf(Effect.Write(WriteOp.Watched(s.key, next, WriteOp.Watched.Scope.ITEM))))
            }
        }
        is WriteEvent.WatchedSet -> when {
            // an episode / season page: the menu means the episode the remote is on, as the button does, never the whole season
            s.focusedEpisode != null && s.focusedEpisode.key != s.key -> {
                val ep = s.focusedEpisode
                if (ep.watched == e.next && (e.next || ep.viewOffsetMs == 0L)) Reduced(s)
                else Reduced(paintEpisode(s, ep.key, e.next), listOf(Effect.Write(WriteOp.Watched(ep.key, e.next, WriteOp.Watched.Scope.EPISODE, announce = true))))
            }
            s.type == "season" && e.next -> Reduced(s, listOf(Effect.ConfirmSeason))
            s.type == "season" -> Reduced(s, listOf(Effect.Write(WriteOp.Watched(s.key, false, WriteOp.Watched.Scope.SEASON, announce = true))))
            // part way through is neither: Mark unwatched must still clear the progress
            e.next == s.watched && (e.next || s.viewOffsetMs == 0L) -> Reduced(s)
            else -> Reduced(paintItem(s, e.next), listOf(Effect.Write(WriteOp.Watched(s.key, e.next, WriteOp.Watched.Scope.ITEM, announce = true))))
        }
        WriteEvent.SeasonConfirmed -> Reduced(s, listOf(Effect.Write(WriteOp.Watched(s.key, true, WriteOp.Watched.Scope.SEASON))))
        WriteEvent.WatchlistPressed -> {
            val next = !s.watchlisted
            Reduced(s.copy(watchlisted = next), listOf(Effect.Write(WriteOp.Watchlist(next))))
        }
        is WriteEvent.RatePressed -> Reduced(s, listOf(Effect.Write(WriteOp.Rating(e.stars * 2))))
        is WriteEvent.Succeeded -> when (val op = e.op) {
            is WriteOp.Watched -> {
                val toast = if (op.announce) listOf(Effect.Toast(if (op.next) "markedWatched" else "markedUnwatched")) else emptyList()
                if (op.scope == WriteOp.Watched.Scope.SEASON) Reduced(paintSeason(s, op.next), toast) else Reduced(s, toast)
            }
            is WriteOp.Watchlist -> Reduced(s, listOf(Effect.Toast(if (op.next) "addedToWatchlist" else "removedFromWatchlist")))
            is WriteOp.Rating -> Reduced(s.copy(userRating = op.value), listOf(Effect.Toast(if (op.value > 0) "ratingSaved" else "ratingCleared")))
        }
        is WriteEvent.Failed -> {
            val toast = listOf(Effect.Toast("actionError", error = true))
            when (val op = e.op) {
                is WriteOp.Watched -> when (op.scope) {
                    WriteOp.Watched.Scope.EPISODE -> Reduced(paintEpisode(s, op.key, !op.next), toast)
                    WriteOp.Watched.Scope.ITEM -> Reduced(paintItem(s, !op.next), toast)
                    WriteOp.Watched.Scope.SEASON -> Reduced(s, toast)
                }
                is WriteOp.Watchlist -> Reduced(s.copy(watchlisted = !op.next), toast)
                is WriteOp.Rating -> Reduced(s, toast)
            }
        }
    }
}

/** JSON in and out for the plugin: the web sends the page's state and one event, and gets the new state and the effects back. */
object ItemWritesJson {
    private fun ep(o: org.json.JSONObject?) = o?.let { EpisodeState(it.optString("key"), it.optBoolean("watched"), it.optLong("viewOffsetMs")) }
    private fun epJson(e: EpisodeState) = org.json.JSONObject().put("key", e.key).put("watched", e.watched).put("viewOffsetMs", e.viewOffsetMs)

    fun state(o: org.json.JSONObject): WritesState {
        val arr = o.optJSONArray("episodes")
        return WritesState(
            type = o.optString("type"), key = o.optString("key"), watched = o.optBoolean("watched"), viewOffsetMs = o.optLong("viewOffsetMs"),
            viewedLeafCount = o.optInt("viewedLeafCount"), leafCount = o.optInt("leafCount"), watchlisted = o.optBoolean("watchlisted"),
            userRating = o.optInt("userRating"), focusedEpisode = ep(o.optJSONObject("focusedEpisode")),
            episodes = (0 until (arr?.length() ?: 0)).mapNotNull { ep(arr!!.optJSONObject(it)) },
        )
    }

    fun stateJson(s: WritesState) = org.json.JSONObject().put("watched", s.watched).put("viewOffsetMs", s.viewOffsetMs)
        .put("viewedLeafCount", s.viewedLeafCount).put("watchlisted", s.watchlisted).put("userRating", s.userRating)
        .put("episodes", org.json.JSONArray(s.episodes.map(::epJson)))

    fun op(o: org.json.JSONObject): WriteOp = when (o.optString("kind")) {
        "watched" -> WriteOp.Watched(o.optString("key"), o.optBoolean("next"), WriteOp.Watched.Scope.valueOf(o.optString("scope", "ITEM")), o.optBoolean("announce"))
        "watchlist" -> WriteOp.Watchlist(o.optBoolean("next"))
        else -> WriteOp.Rating(o.optInt("value"))
    }

    fun opJson(p: WriteOp): org.json.JSONObject = when (p) {
        is WriteOp.Watched -> org.json.JSONObject().put("kind", "watched").put("key", p.key).put("next", p.next).put("scope", p.scope.name).put("announce", p.announce)
        is WriteOp.Watchlist -> org.json.JSONObject().put("kind", "watchlist").put("next", p.next)
        is WriteOp.Rating -> org.json.JSONObject().put("kind", "rating").put("value", p.value)
    }

    fun event(o: org.json.JSONObject): WriteEvent = when (o.optString("type")) {
        "watched" -> WriteEvent.WatchedPressed
        "watchedSet" -> WriteEvent.WatchedSet(o.optBoolean("next"))
        "seasonConfirmed" -> WriteEvent.SeasonConfirmed
        "watchlist" -> WriteEvent.WatchlistPressed
        "rate" -> WriteEvent.RatePressed(o.optInt("stars"))
        "play" -> WriteEvent.PlayPressed(
            when (o.optString("action")) { "startOver" -> PlayAction.START_OVER; "shuffle" -> PlayAction.SHUFFLE; else -> PlayAction.PLAY },
            PlayRequests.factsFromJson(o.getJSONObject("facts")),
        )
        "succeeded" -> WriteEvent.Succeeded(op(o.getJSONObject("op")))
        else -> WriteEvent.Failed(op(o.getJSONObject("op")))
    }

    fun effectJson(e: Effect): org.json.JSONObject = when (e) {
        is Effect.Write -> org.json.JSONObject().put("type", "write").put("op", opJson(e.op))
        Effect.ConfirmSeason -> org.json.JSONObject().put("type", "confirmSeason")
        is Effect.Toast -> org.json.JSONObject().put("type", "toast").put("key", e.key).put("error", e.error)
        is Effect.Start -> org.json.JSONObject().put("type", "start").put("target", e.target).put("opts", org.json.JSONObject(e.opts))
        Effect.PickVersion -> org.json.JSONObject().put("type", "pickVersion")
    }

    /** {state, event} -> {state, effects}. */
    fun run(input: org.json.JSONObject): org.json.JSONObject {
        val r = ItemWrites.reduce(state(input.getJSONObject("state")), event(input.getJSONObject("event")))
        return org.json.JSONObject().put("state", stateJson(r.state)).put("effects", org.json.JSONArray(r.effects.map(::effectJson)))
    }
}
