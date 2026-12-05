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
    data class Watched(val key: String, val next: Boolean, val scope: Scope) : WriteOp() { enum class Scope { ITEM, EPISODE, SEASON } }
    data class Watchlist(val next: Boolean) : WriteOp()
    data class Rating(val value: Int) : WriteOp()
}

sealed class WriteEvent {
    object WatchedPressed : WriteEvent()
    object SeasonConfirmed : WriteEvent()
    object WatchlistPressed : WriteEvent()
    data class RatePressed(val stars: Int) : WriteEvent()
    data class Succeeded(val op: WriteOp) : WriteEvent()
    data class Failed(val op: WriteOp) : WriteEvent()
}

sealed class Effect {
    data class Write(val op: WriteOp) : Effect()
    /** Ask before marking a whole season watched. */
    object ConfirmSeason : Effect()
    /** [key] is a string key (actionError, addedToWatchlist, removedFromWatchlist, ratingSaved, ratingCleared). */
    data class Toast(val key: String, val error: Boolean = false) : Effect()
}

data class Reduced(val state: WritesState, val effects: List<Effect> = emptyList())

object ItemWrites {
    /** Mark one item (movie / episode / show): watched, progress cleared, a show's watched count follows. */
    private fun paintItem(s: WritesState, watched: Boolean): WritesState = s.copy(
        watched = watched, viewOffsetMs = if (watched) 0 else s.viewOffsetMs,
        viewedLeafCount = if (s.type == "show") (if (watched) (if (s.leafCount > 0) s.leafCount else s.viewedLeafCount) else 0) else s.viewedLeafCount,
    )

    /** Mark the focused episode; on a season page its watched count moves by one. */
    private fun paintEpisode(s: WritesState, key: String, watched: Boolean): WritesState {
        fun patch(e: EpisodeState) = if (e.key == key) e.copy(watched = watched, viewOffsetMs = if (watched) 0 else e.viewOffsetMs) else e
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
        WriteEvent.SeasonConfirmed -> Reduced(s, listOf(Effect.Write(WriteOp.Watched(s.key, true, WriteOp.Watched.Scope.SEASON))))
        WriteEvent.WatchlistPressed -> {
            val next = !s.watchlisted
            Reduced(s.copy(watchlisted = next), listOf(Effect.Write(WriteOp.Watchlist(next))))
        }
        is WriteEvent.RatePressed -> Reduced(s, listOf(Effect.Write(WriteOp.Rating(e.stars * 2))))
        is WriteEvent.Succeeded -> when (val op = e.op) {
            is WriteOp.Watched -> if (op.scope == WriteOp.Watched.Scope.SEASON) Reduced(paintSeason(s, op.next)) else Reduced(s)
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
