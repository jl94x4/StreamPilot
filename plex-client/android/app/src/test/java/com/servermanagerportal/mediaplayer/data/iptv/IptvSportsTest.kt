package com.servermanagerportal.mediaplayer.data.iptv

import org.junit.Assert.*
import org.junit.Test

class IptvSportsTest {
    private val now = 1_800_000_000L
    private val cats = listOf(LiveCategory("1", "UK| SPORT"), LiveCategory("2", "UK| ENTERTAINMENT"), LiveCategory("3", "US| NBA"))
    private fun ch(id: Long, name: String, cat: String) = LiveChannel(id, 0, name, "", "e$id", cat, false, 0)
    private fun e(title: String, start: Long, mins: Long = 120) = EpgEntry(title, "", start, start + mins * 60)

    @Test fun versusTitlesAreSplitIntoLeagueAndTeams() {
        assertEquals(Triple("Premier League", "Arsenal", "Chelsea"), IptvSports.parseVersus("Premier League: Arsenal v Chelsea"))
        assertEquals(Triple("", "Lakers", "Celtics"), IptvSports.parseVersus("Lakers @ Celtics (Live)"))
        assertEquals(Triple("NBA", "Heat", "Knicks"), IptvSports.parseVersus("NBA - Heat vs. Knicks - Round 1"))
        assertNull(IptvSports.parseVersus("Match of the Day"))
        assertNull(IptvSports.parseVersus("A very long name that goes on v B"))
    }

    @Test fun onlyFiveSportsAreKeptAndFootballTakesEveryLeague() {
        val chans = listOf(ch(1, "Sky Sports Main Event HD", "1"), ch(2, "Sky Sports Main Event 4K", "1"), ch(3, "ITV4", "2"), ch(4, "Kids TV", "2"), ch(5, "NBA TV", "3"))
        val guide = mapOf(
            1L to listOf(e("Premier League: Arsenal v Chelsea", now - 1800), e("Champions League: Inter v Porto", now + 3600), e("Benfica v Sporting", now + 7200),
                e("Rugby Union: Saracens v Leicester", now), e("Wimbledon: Djokovic v Alcaraz", now), e("UFC 300: Pereira v Hill", now), e("Formula 1: Monaco Grand Prix", now - 600, 150)),
            2L to listOf(e("Premier League: Arsenal v Chelsea", now - 1700)), // starts a little later on another channel: still the same game
            3L to listOf(e("Premier League Highlights: Arsenal v Chelsea", now - 1800, 60), e("Champions League: Lyon v Roma", now + 3600)),
            4L to listOf(e("Cartoon v Cartoon", now), e("Football Focus", now, 30)),
            5L to listOf(e("NBA: Lakers @ Celtics", now - 900), e("NHL: Bruins v Rangers", now + 600), e("NFL: Chiefs v Bills", now + 1200), e("Warriors v Suns", now + 3600)),
        )
        val sections = IptvSports.build(cats, chans, { guide[it.streamId].orEmpty() }, now)
        assertEquals(listOf("Premier League", "Champions League", "Football", "Formula 1", "NBA", "NFL", "Hockey"), sections.map { it.name }) // each football league has its own section
        val football = sections.take(3).flatMap { it.games }.sortedBy { it.start }
        assertEquals(listOf("Arsenal v Chelsea", "Inter v Porto", "Lyon v Roma", "Benfica v Sporting"), football.map { it.title }) // rugby, tennis and UFC are not here
        assertEquals(listOf("Premier League", "Champions League", "Champions League", "Football"), football.map { it.league }) // no league named: just Football
        assertTrue(football[0].live(now)); assertFalse(football[1].live(now))
        assertEquals(listOf(2L, 1L), football[0].channels.map { it.streamId }) // 4K before HD
        assertEquals("Monaco Grand Prix".let { "Formula 1: $it" }, sections[3].games[0].title)
        assertEquals(listOf("Lakers v Celtics", "Warriors v Suns"), sections[4].games.map { it.title })
    }

    @Test fun anUnlabelledGameOnAnOtherwiseNonSportChannelIsNotFootball() {
        val chans = listOf(ch(3, "ITV4", "2"))
        val sections = IptvSports.build(cats, chans, { listOf(e("Dr Who v The Daleks", now)) }, now)
        assertTrue(sections.isEmpty())
    }

    @Test fun oldOrFarAwayGamesAreLeftOut() {
        val chans = listOf(ch(1, "Sky Sports 1", "1"))
        val guide = listOf(e("Premier League: Old v Game", now - 9000), e("Premier League: Far v Away", now + 3 * 86400))
        assertTrue(IptvSports.build(cats, chans, { guide }, now).isEmpty())
    }

    @Test fun qualityScoreReadsTheNameTags() {
        assertTrue(IptvSports.quality("X 4K") > IptvSports.quality("X FHD")); assertTrue(IptvSports.quality("X FHD") > IptvSports.quality("X HD"))
        assertTrue(IptvSports.quality("X HD") > IptvSports.quality("X")); assertTrue(IptvSports.quality("X") > IptvSports.quality("X SD"))
    }
}
