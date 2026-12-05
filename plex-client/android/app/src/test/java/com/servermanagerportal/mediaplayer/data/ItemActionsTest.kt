package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ItemActionsTest {
    private fun ids(i: ActionInput) = ItemActions.actionsFor(i).map { it.id }

    @Test fun freshMovie() {
        val i = ActionInput("movie", canPlay = true, showPlaylists = true, watchTogetherAvailable = true, hasTrailer = true)
        assertEquals(listOf("play", "trailer-label", "watched", "watchlist", "watch-together", "playlist", "info"), ids(i))
        assertEquals("watch", ItemActions.actionsFor(i)[0].labelKey)
    }

    @Test fun resumedMovieGetsRingAndStartOver() {
        val i = ActionInput("movie", canPlay = true, resumeOffered = true, playTargetDurationMs = 100_000, playTargetViewOffsetMs = 25_000)
        val a = ItemActions.actionsFor(i)
        assertEquals(listOf("play", "start-over", "watched", "watchlist", "info"), a.map { it.id })
        assertEquals("ring", a[0].icon); assertEquals(0.25, a[0].fraction, 1e-9); assertEquals("resume", a[0].labelKey)
    }

    @Test fun watchedMovieOffersUnwatchedAndWatchlisted() {
        val a = ItemActions.actionsFor(ActionInput("movie", canPlay = true, watched = true, watchlisted = true))
        assertEquals("eye-off", a.first { it.id == "watched" }.icon)
        assertEquals("removeFromWatchlist", a.first { it.id == "watchlist" }.labelKey)
    }

    @Test fun showHasShuffleAndResumesByLeaves() {
        val fresh = ActionInput("show", leafCount = 10)
        assertEquals(listOf("play", "shuffle", "watched", "watchlist"), ids(fresh))
        val started = fresh.copy(viewedLeafCount = 3)
        assertEquals(listOf("play", "start-over", "shuffle", "watched", "watchlist"), ids(started))
        assertEquals(0.0, ItemActions.resumeFraction(started), 0.0)
        assertEquals(listOf("play", "shuffle", "watched", "watchlist"), ids(fresh.copy(viewedLeafCount = 10)))
    }

    @Test fun tvEpisodeAndSeasonFollowTheFocusedEpisode() {
        val s = ActionInput("season", resumeOffered = true, viewedLeafCount = 0)
        assertEquals(listOf("play", "start-over", "shuffle", "watched", "playlist").filter { it != "playlist" }, ids(s))
        val e = ActionInput("episode", canPlay = true, resumeOffered = false, watchTogetherAvailable = true)
        assertEquals(listOf("play", "watched", "watch-together", "info"), ids(e))
    }

    @Test fun musicHasRadioNoWatched() {
        assertEquals(listOf("play", "shuffle", "radio"), ids(ActionInput("artist")))
        assertEquals(listOf("play", "radio"), ids(ActionInput("track")))
        assertEquals("play", ItemActions.actionsFor(ActionInput("track"))[0].labelKey)
    }

    @Test fun busyDisablesPlayLikeButtonsOnly() {
        val a = ItemActions.actionsFor(ActionInput("movie", canPlay = true, busy = true, hasTrailer = true))
        assertEquals(false, a.first { it.id == "play" }.enabled)
        assertEquals(false, a.first { it.id == "trailer-label" }.enabled)
        assertEquals(true, a.first { it.id == "watched" }.enabled)
    }

    @Test fun nothingPlayableMeansNoPlay() {
        assertEquals(listOf("watched", "watchlist", "info"), ids(ActionInput("movie")))
    }
}
