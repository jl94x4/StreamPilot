package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ItemWritesTest {
    private val movie = WritesState("movie", "1", viewOffsetMs = 5000)
    private fun W(op: WriteOp) = Effect.Write(op)
    private val item = WriteOp.Watched.Scope.ITEM

    @Test fun movieWatchedIsOptimisticAndClearsProgress() {
        val r = ItemWrites.reduce(movie, WriteEvent.WatchedPressed)
        assertEquals(true, r.state.watched); assertEquals(0L, r.state.viewOffsetMs)
        assertEquals(listOf(W(WriteOp.Watched("1", true, item))), r.effects)
    }

    @Test fun failedWatchedRevertsAndToasts() {
        val r = ItemWrites.reduce(movie, WriteEvent.WatchedPressed)
        val f = ItemWrites.reduce(r.state, WriteEvent.Failed(WriteOp.Watched("1", true, item)))
        assertEquals(false, f.state.watched)
        assertEquals(listOf(Effect.Toast("actionError", true)), f.effects)
    }

    @Test fun showWatchedMovesLeafCount() {
        val show = WritesState("show", "2", viewedLeafCount = 3, leafCount = 10)
        assertEquals(10, ItemWrites.reduce(show, WriteEvent.WatchedPressed).state.viewedLeafCount)
        val all = show.copy(watched = true, viewedLeafCount = 10)
        assertEquals(0, ItemWrites.reduce(all, WriteEvent.WatchedPressed).state.viewedLeafCount)
    }

    @Test fun unwatchedSeasonAsksFirstAndWritesOnlyAfterConfirm() {
        val season = WritesState("season", "3", viewedLeafCount = 1, leafCount = 4, episodes = listOf(EpisodeState("a", false), EpisodeState("b", true)))
        val p = ItemWrites.reduce(season, WriteEvent.WatchedPressed)
        assertEquals(season, p.state); assertEquals(listOf<Effect>(Effect.ConfirmSeason), p.effects)
        val c = ItemWrites.reduce(season, WriteEvent.SeasonConfirmed)
        assertEquals(season, c.state)
        val ok = ItemWrites.reduce(season, WriteEvent.Succeeded(WriteOp.Watched("3", true, WriteOp.Watched.Scope.SEASON)))
        assertEquals(4, ok.state.viewedLeafCount); assertEquals(true, ok.state.watched); assertEquals(true, ok.state.episodes.all { it.watched })
    }

    @Test fun watchedSeasonUnmarksAfterSuccessOnly() {
        val season = WritesState("season", "3", watched = true, viewedLeafCount = 4, leafCount = 4, episodes = listOf(EpisodeState("a", true)))
        val r = ItemWrites.reduce(season, WriteEvent.WatchedPressed)
        assertEquals(season, r.state)
        val ok = ItemWrites.reduce(season, WriteEvent.Succeeded(WriteOp.Watched("3", false, WriteOp.Watched.Scope.SEASON)))
        assertEquals(0, ok.state.viewedLeafCount); assertEquals(false, ok.state.episodes[0].watched)
    }

    @Test fun focusedEpisodeOnSeasonPageMarksOnlyThatEpisode() {
        val ep = EpisodeState("e2", false, 1000)
        val season = WritesState("season", "3", viewedLeafCount = 1, leafCount = 2, focusedEpisode = ep, episodes = listOf(EpisodeState("e1", true), ep))
        val r = ItemWrites.reduce(season, WriteEvent.WatchedPressed)
        assertEquals(2, r.state.viewedLeafCount); assertEquals(true, r.state.watched)
        assertEquals(true, r.state.episodes[1].watched); assertEquals(0L, r.state.episodes[1].viewOffsetMs)
        assertEquals(listOf(W(WriteOp.Watched("e2", true, WriteOp.Watched.Scope.EPISODE))), r.effects)
        val f = ItemWrites.reduce(r.state, WriteEvent.Failed(WriteOp.Watched("e2", true, WriteOp.Watched.Scope.EPISODE)))
        assertEquals(1, f.state.viewedLeafCount); assertEquals(false, f.state.watched); assertEquals(false, f.state.episodes[1].watched)
    }

    @Test fun watchedCountNeverGoesBelowZero() {
        val ep = EpisodeState("e1", true)
        val season = WritesState("season", "3", viewedLeafCount = 0, leafCount = 2, focusedEpisode = ep, episodes = listOf(ep))
        assertEquals(0, ItemWrites.reduce(season, WriteEvent.WatchedPressed).state.viewedLeafCount)
    }

    @Test fun watchlistFlipsRevertsAndToasts() {
        val r = ItemWrites.reduce(movie, WriteEvent.WatchlistPressed)
        assertEquals(true, r.state.watchlisted); assertEquals(listOf(W(WriteOp.Watchlist(true))), r.effects)
        assertEquals(listOf(Effect.Toast("addedToWatchlist")), ItemWrites.reduce(r.state, WriteEvent.Succeeded(WriteOp.Watchlist(true))).effects)
        assertEquals(false, ItemWrites.reduce(r.state, WriteEvent.Failed(WriteOp.Watchlist(true))).state.watchlisted)
    }

    @Test fun ratingIsNotOptimisticAndStoresPlexScale() {
        val r = ItemWrites.reduce(movie, WriteEvent.RatePressed(4))
        assertEquals(0, r.state.userRating); assertEquals(listOf(W(WriteOp.Rating(8))), r.effects)
        val ok = ItemWrites.reduce(movie, WriteEvent.Succeeded(WriteOp.Rating(8)))
        assertEquals(8, ok.state.userRating); assertEquals(listOf(Effect.Toast("ratingSaved")), ok.effects)
        assertEquals(listOf(Effect.Toast("ratingCleared")), ItemWrites.reduce(ok.state, WriteEvent.Succeeded(WriteOp.Rating(0))).effects)
    }

    @Test fun menuSetWatchedOnAMovieIsOptimisticAnnouncedAndANoOpWhenAlreadySet() {
        val r = ItemWrites.reduce(movie, WriteEvent.WatchedSet(true))
        assertEquals(true, r.state.watched)
        assertEquals(listOf(W(WriteOp.Watched("1", true, item, announce = true))), r.effects)
        assertEquals(listOf(Effect.Toast("markedWatched")), ItemWrites.reduce(r.state, WriteEvent.Succeeded(WriteOp.Watched("1", true, item, announce = true))).effects)
        assertEquals(Reduced(r.state), ItemWrites.reduce(r.state, WriteEvent.WatchedSet(true)))
        assertEquals(false, ItemWrites.reduce(r.state, WriteEvent.Failed(WriteOp.Watched("1", true, item, announce = true))).state.watched)
    }

    @Test fun menuSetWatchedOnASeasonAsksToMarkAndWritesDirectlyToUnmark() {
        val season = WritesState("season", "3", viewedLeafCount = 2, leafCount = 4, episodes = listOf(EpisodeState("a", true)))
        assertEquals(listOf<Effect>(Effect.ConfirmSeason), ItemWrites.reduce(season, WriteEvent.WatchedSet(true)).effects)
        val u = ItemWrites.reduce(season.copy(watched = true, viewedLeafCount = 4), WriteEvent.WatchedSet(false))
        assertEquals(listOf(W(WriteOp.Watched("3", false, WriteOp.Watched.Scope.SEASON, announce = true))), u.effects)
        val ok = ItemWrites.reduce(season, WriteEvent.Succeeded(WriteOp.Watched("3", false, WriteOp.Watched.Scope.SEASON, announce = true)))
        assertEquals(0, ok.state.viewedLeafCount); assertEquals(listOf(Effect.Toast("markedUnwatched")), ok.effects)
    }

    @Test fun menuMarkUnwatchedClearsAPartWatchedEpisodeAndNeverTheWholeSeason() {
        val part = EpisodeState("b", false, 1)
        val season = WritesState("season", "3", viewedLeafCount = 1, leafCount = 3, focusedEpisode = part, episodes = listOf(EpisodeState("a", true), part))
        val r = ItemWrites.reduce(season, WriteEvent.WatchedSet(false))
        assertEquals(listOf(W(WriteOp.Watched("b", false, WriteOp.Watched.Scope.EPISODE, announce = true))), r.effects)
        assertEquals(0L, r.state.focusedEpisode!!.viewOffsetMs)
        assertEquals(true, r.state.episodes.first().watched)
        val movie = WritesState("movie", "1", viewOffsetMs = 5000)
        val m = ItemWrites.reduce(movie, WriteEvent.WatchedSet(false))
        assertEquals(0L, m.state.viewOffsetMs)
        assertEquals(1, m.effects.size)
    }

    private fun playInput(action: String, versions: Int, saved: String) = org.json.JSONObject(
        """{"state":{"type":"movie","key":"10","watched":false,"viewOffsetMs":0},"event":{"type":"play","action":"$action","facts":{"itemKey":"10","itemType":"movie","targetKey":"10","targetType":"movie","versionCount":$versions,"savedVersion":$saved,"mediaIndex":0,"audioStreamId":"","subtitleStreamId":""}}}""",
    )

    @Test fun playPressedPlaysTheTargetAndChangesNoState() {
        val out = ItemWritesJson.run(playInput("play", 1, "null"))
        val e = out.getJSONArray("effects").getJSONObject(0)
        assertEquals("start", e.getString("type")); assertEquals("10", e.getString("target"))
        assertEquals("0", e.getJSONObject("opts").getString("mediaIndex")); assertEquals("0", e.getJSONObject("opts").getString("subtitleStreamId"))
        assertEquals(false, out.getJSONObject("state").getBoolean("watched"))
    }

    @Test fun playPressedWithSeveralVersionsAndNoneSavedAsksFirst() {
        assertEquals("pickVersion", ItemWritesJson.run(playInput("play", 2, "null")).getJSONArray("effects").getJSONObject(0).getString("type"))
    }

    @Test fun startOverAndShuffleStartWithTheirOptions() {
        val so = ItemWritesJson.run(playInput("startOver", 1, "null")).getJSONArray("effects").getJSONObject(0).getJSONObject("opts")
        assertEquals("true", so.getString("skipResume")); assertEquals("0", so.getString("offsetMs"))
        val sh = ItemWritesJson.run(playInput("shuffle", 1, "null")).getJSONArray("effects").getJSONObject(0)
        assertEquals("true", sh.getJSONObject("opts").getString("shuffle"))
    }
}
