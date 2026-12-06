package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ItemActionLabelTest {
    private val en = mapOf(
        "mediaPlayerPage.watch" to "Watch", "mediaPlayerPage.resume" to "Resume", "mediaPlayerPage.remaining" to "left",
        "mediaPlayerPage.markWatched" to "Mark watched", "mediaPlayerPage.shuffle" to "Shuffle",
    )
    private val strings = Strings(en, en)
    private fun play(i: ActionInput) = ItemActions.actionsFor(i).first { it.id == "play" }

    @Test fun durationFormatsLikeThePage() {
        assertEquals("", ItemActions.formatDuration(0))
        assertEquals("", ItemActions.formatDuration(20_000))
        assertEquals("1m", ItemActions.formatDuration(40_000))
        assertEquals("59m", ItemActions.formatDuration(59 * 60_000L))
        assertEquals("1h", ItemActions.formatDuration(60 * 60_000L))
        assertEquals("1h 28m", ItemActions.formatDuration(88 * 60_000L))
    }

    @Test fun watchWhenThereIsNothingToResume() {
        val i = ActionInput(type = "movie", canPlay = true, resumeOffered = false)
        assertEquals("Watch", ItemActions.labelText(play(i), i, strings))
    }

    @Test fun resumeShowsTimeLeft() {
        val i = ActionInput(type = "movie", canPlay = true, resumeOffered = true, playTargetDurationMs = 91 * 60_000L, playTargetViewOffsetMs = 3 * 60_000L)
        assertEquals("Resume • 1h 28m left", ItemActions.labelText(play(i), i, strings))
    }

    @Test fun resumeWithNoMeasurableTimeIsJustResume() {
        val i = ActionInput(type = "movie", canPlay = true, resumeOffered = true, playTargetDurationMs = 0, playTargetViewOffsetMs = 0)
        assertEquals("Resume", ItemActions.labelText(play(i), i, strings))
    }

    @Test fun otherButtonsTakeTheirLabelAsIs() {
        val i = ActionInput(type = "show", canPlay = true)
        val shuffle = ItemActions.actionsFor(i).first { it.id == "shuffle" }
        assertEquals("Shuffle", ItemActions.labelText(shuffle, i, strings))
    }
}

class ItemActionRowsTest {
    private val en = mapOf("mediaPlayerPage.watch" to "Watch", "mediaPlayerPage.resume" to "Resume", "mediaPlayerPage.remaining" to "left")
    private val strings = Strings(en, en)

    @Test fun rowsHaveKeysIconsAndOnlyThePlayLabelAndEndWithMore() {
        val i = ActionInput(type = "movie", canPlay = true, resumeOffered = true, playTargetDurationMs = 90 * 60_000L, playTargetViewOffsetMs = 30 * 60_000L, hasTrailer = true)
        val rows = ItemActions.rows(i, "42", strings)
        val keys = (0 until rows.length()).map { rows.getJSONObject(it).getString("key") }
        assertEquals(listOf("play:42", "start-over:42", "trailer-label:42", "watched:42", "watchlist:42", "info:42", "more:42"), keys)
        val play = rows.getJSONObject(0)
        assertEquals("Resume • 1h left", play.getJSONObject("label").getString("t"))
        assertEquals("ring", play.getJSONObject("icon").getString("v"))
        assertEquals(true, play.getBoolean("primary"))
        assertEquals(false, rows.getJSONObject(1).has("label"))
        assertEquals("ellipsis-vertical", rows.getJSONObject(6).getJSONObject("icon").getString("v"))
        assertEquals(28.34, rows.getJSONObject(3).getDouble("w"), 0.001)
    }

    @Test fun diffIsEmptyForTheSameRowsAndNamesAMismatch() {
        val i = ActionInput(type = "movie", canPlay = true)
        val rows = ItemActions.rows(i, "7", strings)
        assertEquals(emptyList<String>(), ItemActions.rowsDiff(rows, org.json.JSONArray(rows.toString())))
        val other = org.json.JSONArray(rows.toString())
        other.getJSONObject(1).getJSONObject("icon").put("v", "eye-off")
        assertEquals(1, ItemActions.rowsDiff(rows, other).size)
    }
}
