package com.servermanagerportal.mediaplayer.data.iptv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SportsFeedTest {
    private val soccer = JSONObject("""{"leagues":[{"abbreviation":"Premier League","name":"English Premier League","logos":[{"href":"https://x/pl.png"}]}],"events":[
        {"date":"2026-12-19T12:30Z","name":"Newcastle United at Brentford","status":{"type":{"state":"pre"}},"competitions":[{"date":"2026-12-19T12:30Z","competitors":[
          {"homeAway":"home","team":{"displayName":"Brentford","shortDisplayName":"Brentford","name":"Brentford","location":"Brentford","logo":"https://x/bre.png"}},
          {"homeAway":"away","team":{"displayName":"Newcastle United","shortDisplayName":"Newcastle","name":"Newcastle United","location":"Newcastle United","logo":"https://x/new.png"}}]}]},
        {"date":"2026-12-19T15:00Z","name":"Old at Game","status":{"type":{"state":"post"}},"competitions":[{"competitors":[]}]}]}""")
    private val f1 = JSONObject("""{"leagues":[{"name":"Formula 1","logos":[{"href":"https://x/f1.png"}]}],"events":[{"date":"2026-12-04T09:30Z","name":"Etihad Airways Abu Dhabi Grand Prix","status":{"type":{"state":"pre"}},"competitions":[
        {"date":"2026-12-05T14:00Z","type":{"abbreviation":"Qual"},"status":{"type":{"state":"pre"}}},{"date":"2026-12-06T13:00Z","type":{"abbreviation":"Race"},"status":{"type":{"state":"pre"}}}]}]}""")

    private fun t(y: Int, mo: Int, d: Int, h: Int, mi: Int) = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { clear(); set(y, mo - 1, d, h, mi) }.timeInMillis / 1000
    private fun ch(id: Long, name: String) = LiveChannel(id, 0, name, "", "e$id", "1", false, 0)

    @Test fun parsesFixturesWithCrestsAndSkipsFinishedOnes() {
        val fx = SportsFeed.parse(soccer, "Football", 7200)
        assertEquals(1, fx.size)
        val f = fx[0]
        assertEquals("Premier League", f.league); assertEquals("https://x/pl.png", f.leagueLogo)
        assertEquals("Brentford v Newcastle".let { "Brentford v Newcastle" }, f.title.replace("Newcastle United", "Newcastle"))
        assertEquals("https://x/bre.png", f.home!!.logo); assertEquals(t(2026, 12, 19, 12, 30), f.start)
        assertTrue("newcastle" in f.away!!.keys && "newcastle united" in f.away!!.keys)
    }

    @Test fun formulaOneSessionsAreListedByName() {
        val fx = SportsFeed.parse(f1, "Formula 1", 0)
        assertEquals(listOf("Etihad Airways Abu Dhabi Grand Prix · Qualifying", "Etihad Airways Abu Dhabi Grand Prix · Race"), fx.map { it.title })
        assertNull(fx[0].home)
    }

    @Test fun wordsFoldAccentsTagsAndUtd() {
        assertEquals("man united", SportsFeed.words("Man Utd FC")); assertEquals("brighton and hove albion", SportsFeed.words("Brighton & Hove Albion")); assertEquals("besiktas", SportsFeed.words("Beşiktaş"))
    }

    @Test fun aFixtureIsOnTheChannelsWhoseProgrammeNamesBothSides() {
        val now = t(2026, 12, 19, 11, 0)
        val fixtures = SportsFeed.parse(soccer, "Football", 7200) + SportsFeed.parse(f1, "Formula 1", 0)
        val chans = listOf(ch(1, "Sky Sports 1 HD"), ch(2, "Sky Sports 2 4K"), ch(3, "Other"), ch(4, "ITV"))
        val k = t(2026, 12, 19, 12, 30)
        val guide = mapOf(
            1L to listOf(EpgEntry("Premier League: Brentford v Newcastle", "", k - 1800, k + 7500)),
            2L to listOf(EpgEntry("Brentford vs Newcastle United (Live)", "", k, k + 7200)),
            3L to listOf(EpgEntry("Brentford v Arsenal", "", k, k + 7200)), // one side only: not this game
            4L to listOf(EpgEntry("Brentford v Newcastle", "", k + 5 * 3600, k + 5 * 3600 + 7200)), // a repeat much later
        )
        val sections = IptvSports.matchFeed(fixtures, chans, { guide[it.streamId].orEmpty() }, now)
        assertEquals(listOf("Premier League"), sections.map { it.name })
        val g = sections[0].games.single()
        assertEquals(listOf(2L, 1L), g.channels.map { it.streamId }) // 4K first
        assertEquals("https://x/new.png", g.awayLogo); assertEquals("https://x/pl.png", g.leagueLogo)
    }

    @Test fun formulaOneMatchesByRaceNameAndTime() {
        val fixtures = SportsFeed.parse(f1, "Formula 1", 0)
        val q = t(2026, 12, 5, 14, 0)
        val guide = listOf(EpgEntry("Formula 1: Abu Dhabi Grand Prix - Qualifying", "", q - 900, q + 5400))
        val sections = IptvSports.matchFeed(fixtures, listOf(ch(1, "Sky Sports F1")), { guide }, t(2026, 12, 5, 13, 0))
        assertEquals(listOf("Formula 1"), sections.map { it.name })
        assertEquals(1, sections[0].games.size); assertTrue(sections[0].games[0].title.endsWith("Qualifying"))
    }

    private fun team(display: String, short: String, abbr: String) = SportsFeed.parse(JSONObject("""{"leagues":[{"abbreviation":"L"}],"events":[{"date":"2026-12-19T12:30Z","status":{"type":{"state":"pre"}},"competitions":[{"competitors":[
        {"homeAway":"home","team":{"displayName":"$display","shortDisplayName":"$short","name":"$short","location":"$display","abbreviation":"$abbr","logo":"x"}},
        {"homeAway":"away","team":{"displayName":"Other Side","shortDisplayName":"Other","name":"Other","location":"Other Side","abbreviation":"OTH","logo":"y"}}]}]}]}"""), "Football", 7200)[0].home!!

    @Test fun differentSpellingsOfATeamScoreHighAndDifferentTeamsDoNot() {
        val psg = team("Paris Saint-Germain", "PSG", "PSG"); val mu = team("Manchester United", "Man United", "MUN"); val sun = team("Sunderland", "Sunderland", "SUN"); val mc = team("Manchester City", "Man City", "MCI")
        for (n in listOf("PSG", "Paris SG", "Paris Saint Germain", "Paris St Germain")) assertTrue(n, IptvSports.sideScore(n, psg) >= 0.75)
        for (n in listOf("Man Utd", "Man United", "Manchester Utd", "Manchester United FC")) assertTrue(n, IptvSports.sideScore(n, mu) >= 0.75)
        for (n in listOf("Sund'land", "Sunderland AFC", "Sunderlnd")) assertTrue(n, IptvSports.sideScore(n, sun) >= 0.75)
        assertTrue(IptvSports.sideScore("Man City", mu) < 0.75); assertTrue(IptvSports.sideScore("Man United", mc) < 0.75); assertTrue(IptvSports.sideScore("TBC", psg) < 0.75)
        assertTrue(IptvSports.sideScore("Real Sociedad", team("Real Madrid", "Real Madrid", "RMA")) < 0.75)
    }

    @Test fun titleSidesAreSplitAndAProgrammeWithVariantNamesMatches() {
        assertEquals(Pair("Man Utd", "Sund'land"), IptvSports.sidesOf("Premier League: Man Utd v Sund'land (Live)"))
        assertEquals(Pair("PSG", "Marseille"), IptvSports.sidesOf("PSG - Marseille"))
        assertNull(IptvSports.sidesOf("Match of the Day"))
        val j = JSONObject("""{"leagues":[{"abbreviation":"Ligue 1"}],"events":[{"date":"2026-12-19T20:00Z","status":{"type":{"state":"pre"}},"competitions":[{"competitors":[
            {"homeAway":"home","team":{"displayName":"Paris Saint-Germain","shortDisplayName":"PSG","name":"Paris Saint-Germain","location":"Paris","abbreviation":"PSG","logo":"p"}},
            {"homeAway":"away","team":{"displayName":"Olympique de Marseille","shortDisplayName":"Marseille","name":"Marseille","location":"Marseille","abbreviation":"MAR","logo":"m"}}]}]}]}""")
        val k = t(2026, 12, 19, 20, 0)
        val s = IptvSports.matchFeed(SportsFeed.parse(j, "Football", 7200), listOf(ch(1, "Canal")), { listOf(EpgEntry("Paris SG v Marseille", "", k, k + 7200)) }, k - 3600)
        assertEquals(1, s.single().games.size)
    }

    @Test fun sportsChannelsWithNoGuideAreOfferedAsMoreChannelsNotAsConfirmed() {
        val fixtures = SportsFeed.parse(soccer, "Football", 7200)
        val k = t(2026, 12, 19, 12, 30)
        val chans = listOf(ch(1, "Sky Sports Main Event 4K"), ch(2, "Sky Sports Football HD"), ch(3, "Kids TV"), ch(4, "Arena Sport 1"))
        val guide = mapOf(4L to listOf(EpgEntry("Brentford v Newcastle", "", k, k + 7200)))
        val g = IptvSports.matchFeed(fixtures, chans, { guide[it.streamId].orEmpty() }, k - 3600).single().games.single()
        assertEquals(listOf(4L), g.channels.map { it.streamId })
        assertEquals(listOf(1L, 2L), g.unconfirmed.map { it.streamId }) // no guide for them; Kids TV is not a sports channel
    }
}
