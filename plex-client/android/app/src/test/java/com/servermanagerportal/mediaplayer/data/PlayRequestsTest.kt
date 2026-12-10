package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayRequestsTest {
    private fun facts(
        itemType: String = "movie", targetType: String = itemType, versions: Int = 1, saved: Int? = null, mediaIndex: Int = 0,
        audio: String = "", sub: String = "",
    ) = PlayFacts("10", itemType, "20", targetType, versions, saved, mediaIndex, audio, sub)

    private fun play(d: PlayDecision) = d as PlayDecision.Play

    @Test fun oneVersionPlaysTheTargetWithItsFileAndAnExplicitSubtitleOff() {
        val d = play(PlayRequests.resolve(facts(), PlayAction.PLAY))
        assertEquals("20", d.target)
        assertEquals(mapOf("mediaIndex" to "0", "subtitleStreamId" to "0"), d.opts)
    }

    @Test fun severalVersionsWithNoneSavedAsk() {
        assertEquals(PlayDecision.Pick, PlayRequests.resolve(facts(versions = 2), PlayAction.PLAY))
        assertEquals(PlayDecision.Pick, PlayRequests.resolve(facts(versions = 2, saved = 5), PlayAction.PLAY))
    }

    @Test fun aSavedVersionPlaysStraightAway() {
        val d = play(PlayRequests.resolve(facts(versions = 2, saved = 1, audio = "7", sub = "9"), PlayAction.PLAY))
        assertEquals(mapOf("mediaIndex" to "1", "audioStreamId" to "7", "subtitleStreamId" to "9"), d.opts)
    }

    @Test fun showAndSeasonPlayTheItemWithNoOptions() {
        for (t in listOf("show", "season")) {
            val d = play(PlayRequests.resolve(facts(itemType = t, targetType = "episode"), PlayAction.PLAY))
            assertEquals("10", d.target)
            assertTrue(d.opts.isEmpty())
        }
    }

    @Test fun anEpisodeOnAPageCarriesNoSeasonOptionsButHasTrackChoices() {
        val d = play(PlayRequests.resolve(facts(itemType = "episode"), PlayAction.PLAY))
        assertEquals("subtitleStreamId", d.opts.keys.last())
    }

    @Test fun startOverSkipsTheResumeQuestionAndPlaysFromHereOnAnEpisode() {
        val ep = play(PlayRequests.resolve(facts(itemType = "season", targetType = "episode"), PlayAction.START_OVER))
        assertEquals("20", ep.target)
        assertEquals("true", ep.opts["skipResume"]); assertEquals("0", ep.opts["offsetMs"]); assertEquals("true", ep.opts["playFromHere"])
        val film = play(PlayRequests.resolve(facts(), PlayAction.START_OVER))
        assertEquals("false", film.opts["playFromHere"])
    }

    @Test fun shuffleIsAboutTheItemNotTheTarget() {
        val d = play(PlayRequests.resolve(facts(itemType = "show", targetType = "episode"), PlayAction.SHUFFLE))
        assertEquals("10", d.target)
        assertEquals(mapOf("shuffle" to "true", "skipResume" to "true", "offsetMs" to "0"), d.opts)
    }

    @Test fun diffFindsTheFirstDifferenceAndIgnoresNumberFormatting() {
        val web = PlayRequests.decisionFromJson(JSONObject("""{"kind":"play","target":"20","opts":{"mediaIndex":0,"subtitleStreamId":"0"}}"""))
        assertNull(PlayRequests.diff(PlayRequests.resolve(facts(), PlayAction.PLAY), web))
        val off = PlayRequests.decisionFromJson(JSONObject("""{"kind":"play","target":"20","opts":{"mediaIndex":1,"subtitleStreamId":"0"}}"""))
        assertEquals("opts.mediaIndex kotlin=0 web=1", PlayRequests.diff(PlayRequests.resolve(facts(), PlayAction.PLAY), off))
        assertEquals("kotlin=pick web=Play(target=20, opts={})", PlayRequests.diff(PlayDecision.Pick, PlayDecision.Play("20", emptyMap())))
    }

    @Test fun factsParseANullSavedVersion() {
        val f = PlayRequests.factsFromJson(JSONObject("""{"itemKey":"1","itemType":"movie","targetKey":"1","targetType":"movie","versionCount":2,"savedVersion":null,"mediaIndex":0}"""))
        assertNull(f.savedVersion)
        assertEquals(2, f.versionCount)
    }
}
