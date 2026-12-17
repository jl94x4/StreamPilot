package com.servermanagerportal.mediaplayer.data.iptv

import org.junit.Assert.*
import org.junit.Test

class IptvSportsTest {
    private val now = 1_800_000_000L
    private val cats = listOf(LiveCategory("1", "UK| SPORT"), LiveCategory("2", "UK| ENTERTAINMENT"))
    private fun ch(id: Long, name: String, cat: String) = LiveChannel(id, 0, name, "", "e$id", cat, false, 0)
    private fun e(title: String, start: Long, mins: Long = 120) = EpgEntry(title, "", start, start + mins * 60)

    @Test fun versusTitlesAreSplitIntoLeagueAndTeams() {
        assertEquals(Triple("Premier League", "Arsenal", "Chelsea"), IptvSports.parseVersus("Premier League: Arsenal v Chelsea"))
        assertEquals(Triple("", "Lakers", "Celtics"), IptvSports.parseVersus("Lakers @ Celtics (Live)"))
        assertEquals(Triple("NBA", "Heat", "Knicks"), IptvSports.parseVersus("NBA - Heat vs. Knicks - Round 1"))
        assertNull(IptvSports.parseVersus("Match of the Day"))
        assertNull(IptvSports.parseVersus("A very long name that goes on v B"))
    }

    @Test fun gamesAreGroupedByLeagueAndEachListsEveryChannelCarryingIt() {
        val chans = listOf(ch(1, "Sky Sports Main Event HD", "1"), ch(2, "Sky Sports Main Event 4K", "1"), ch(3, "ITV4", "2"), ch(4, "Kids TV", "2"))
        val guide = mapOf(
            1L to listOf(e("Premier League: Arsenal v Chelsea", now - 1800), e("Premier League: Spurs v Villa", now + 7200)),
            2L to listOf(e("Premier League: Arsenal v Chelsea", now - 1700)), // starts a little later on another channel: still the same game
            3L to listOf(e("Premier League Highlights: Arsenal v Chelsea", now - 1800, 60), e("Champions League: Inter v Porto", now + 3600)),
            4L to listOf(e("Cartoon v Cartoon", now), e("Football Focus", now, 30)),
        )
        val leagues = IptvSports.build(cats, chans, { guide[it.streamId].orEmpty() }, now)
        assertEquals(listOf("Premier League", "Champions League"), leagues.map { it.name }) // the league with a live game comes first
        val pl = leagues[0].games
        assertEquals(listOf("Arsenal v Chelsea", "Spurs v Villa"), pl.map { it.title })
        assertTrue(pl[0].live(now)); assertFalse(pl[1].live(now))
        assertEquals(listOf(2L, 1L), pl[0].channels.map { it.streamId }) // 4K before HD
        assertEquals(1, leagues[1].games.size) // the highlights, the kids cartoon and the studio show are not games
    }

    @Test fun eventsOfAKnownKindNeedNoTeamsAndOldOrFarAwayGamesAreLeftOut() {
        val chans = listOf(ch(1, "Eurosport 1", "1"))
        val guide = listOf(e("Formula 1: Monaco Grand Prix", now - 600, 150), e("Premier League: Old v Game", now - 9000), e("Premier League: Far v Away", now + 3 * 86400))
        val leagues = IptvSports.build(cats, chans, { guide }, now)
        assertEquals(listOf("Formula 1"), leagues.map { it.name })
        assertEquals("Formula 1: Monaco Grand Prix", leagues[0].games[0].title)
    }

    @Test fun qualityScoreReadsTheNameTags() {
        assertTrue(IptvSports.quality("X 4K") > IptvSports.quality("X FHD")); assertTrue(IptvSports.quality("X FHD") > IptvSports.quality("X HD"))
        assertTrue(IptvSports.quality("X HD") > IptvSports.quality("X")); assertTrue(IptvSports.quality("X") > IptvSports.quality("X SD"))
    }
}
