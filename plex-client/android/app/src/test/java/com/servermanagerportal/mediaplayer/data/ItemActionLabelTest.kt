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
