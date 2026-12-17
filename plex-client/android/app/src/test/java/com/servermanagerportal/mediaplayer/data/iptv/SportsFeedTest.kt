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
}
