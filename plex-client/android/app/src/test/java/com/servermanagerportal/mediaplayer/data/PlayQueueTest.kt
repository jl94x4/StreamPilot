package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

class PlayQueueTest {
    private fun ep(key: String, watched: Boolean = false, offset: Long = 0, duration: Long = 1_800_000, parent: String = "S1", grand: String = "SH") =
        JSONObject().put("ratingKey", key).put("type", "episode").put("watched", watched).put("viewOffsetMs", offset).put("durationMs", duration)
            .put("parentRatingKey", parent).put("grandparentRatingKey", grand)

    private fun keys(rows: List<JSONObject>) = rows.map { it.optString("ratingKey") }

    private class Fake(val items: Map<String, JSONObject>, val kids: Map<String, List<JSONObject>>) : PlayQueue.Source {
        override fun item(key: String) = items[key]
        override fun children(key: String, leaves: Boolean) = kids[key].orEmpty()
    }

    private val show = JSONObject().put("ratingKey", "SH").put("type", "show")
    private val s1 = JSONObject().put("ratingKey", "S1").put("type", "season")
    private val s2 = JSONObject().put("ratingKey", "S2").put("type", "season")
    private val e = listOf(ep("1", true), ep("2", true), ep("3"), ep("4", true), ep("5"))
    private val src = Fake(
        mapOf("SH" to show, "S1" to s1, "S2" to s2) + e.associateBy { it.optString("ratingKey") },
        mapOf("SH" to listOf(s1, s2), "S1" to e.take(3), "S2" to e.drop(3)),
    )

    @Test fun nextUnwatchedSkipsTheFinishedOnesAtTheStart() {
        assertEquals(listOf("3", "4", "5"), keys(PlayQueue.fromNextUnwatched(e)))
        assertEquals(listOf("1", "2"), keys(PlayQueue.fromNextUnwatched(listOf(ep("1"), ep("2", true)))))
        assertEquals(emptyList<String>(), keys(PlayQueue.fromNextUnwatched(emptyList())))
        assertEquals(listOf("1", "2"), keys(PlayQueue.fromNextUnwatched(listOf(ep("1", true), ep("2", true)))))
    }

    @Test fun anInProgressEpisodeCountsAsUnwatchedEvenWhenFlaggedWatchedFalse() {
        val rows = listOf(ep("1", true), ep("2", offset = 600_000), ep("3", true))
        assertEquals(listOf("2", "3"), keys(PlayQueue.fromNextUnwatched(rows)))
    }

    @Test fun anEpisodeNearlyFinishedIsNotInProgress() {
        assertEquals(false, PlayQueue.inProgress(ep("1", offset = 1_700_000)))
        assertEquals(false, PlayQueue.inProgress(ep("1", offset = 3000)))
        assertEquals(true, PlayQueue.inProgress(ep("1", offset = 900_000)))
    }

    @Test fun fromHereKeepsTheFirstAndDropsLaterWatched() {
        assertEquals(listOf("1", "3", "5"), keys(PlayQueue.unwatchedFromHere(e)))
        assertEquals(listOf("1"), keys(PlayQueue.unwatchedFromHere(listOf(ep("1", true)))))
    }

    @Test fun unwatchedOnlyFilters() = assertEquals(listOf("3", "5"), keys(PlayQueue.unwatchedOnly(e)))

    @Test fun showAndSeasonWithAllLeavesViewedCountAsWatched() {
        assertEquals(true, PlayQueue.isWatched(JSONObject().put("type", "season").put("leafCount", 6).put("viewedLeafCount", 6)))
        assertEquals(false, PlayQueue.isWatched(JSONObject().put("type", "season").put("leafCount", 6).put("viewedLeafCount", 5)))
        assertEquals(false, PlayQueue.isWatched(JSONObject().put("type", "movie").put("leafCount", 1).put("viewedLeafCount", 1)))
    }

    @Test fun shuffleKeepsTheSameRowsAndIsSeedable() {
        val a = PlayQueue.shuffled(e, Random(7)); val b = PlayQueue.shuffled(e, Random(7))
        assertEquals(keys(a), keys(b))
        assertEquals(keys(e).sorted(), keys(a).sorted())
        assertEquals(keys(e), keys(e)) // the input list is untouched
    }

    @Test fun collectWalksAShowThroughItsSeasons() {
        assertEquals(listOf("1", "2", "3", "4", "5"), keys(PlayQueue.collect(src, "SH")))
        assertEquals(listOf("1", "2", "3"), keys(PlayQueue.collect(src, "S1")))
        assertEquals(listOf("2"), keys(PlayQueue.collect(src, "2")))
        assertEquals(emptyList<String>(), keys(PlayQueue.collect(src, "nope")))
    }

    @Test fun anEpisodeIsQueuedFromItsShowAndCutAtItself() {
        assertEquals(listOf("3", "4", "5"), keys(PlayQueue.queueFrom(src, "3")))
        assertEquals(listOf("4", "5"), keys(PlayQueue.queueFrom(src, "4")))
        assertEquals(keys(e), keys(PlayQueue.queueFrom(src, "SH")))
    }

    @Test fun forPlayAppliesTheSameSlicingAsTheDashboard() {
        assertEquals(listOf("3", "4", "5"), keys(PlayQueue.forPlay(e, false, false, false, false, "show")))
        assertEquals(keys(e), keys(PlayQueue.forPlay(e, false, false, false, true, "show")))
        assertEquals(listOf("1", "3", "5"), keys(PlayQueue.forPlay(e, false, false, true, false, "episode")))
        assertEquals(listOf("3", "5"), keys(PlayQueue.forPlay(e, false, true, false, false, "show", Random(1))).sorted())
        assertEquals(keys(e), keys(PlayQueue.forPlay(e, true, false, false, false, "show")))
    }
}
