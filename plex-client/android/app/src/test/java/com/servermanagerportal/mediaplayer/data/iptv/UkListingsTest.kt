package com.servermanagerportal.mediaplayer.data.iptv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UkListingsTest {
    private val now = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { clear(); set(2026, 11, 17, 12, 0) }.timeInMillis / 1000
    private val football = """<a class="sport-event is-football-event " href="/programme/1/live-efl/">
        <span class="sport-event-copy"><span class="sport-event-title">Crewe Alexandra v Salford City</span>
        <span class="sport-event-meta">
                        <span>EFL League Two</span>                            </span></span>
        <span class="sport-time">TV 19:30<small>Thu 17 Dec</small></span>
        <span class="sport-event-channel-v705">Sky Sports Football +1 other</span>    </a>
        <a class="sport-event is-football-event " href="/programme/2/x/"><span class="sport-event-title">Panathinaikos v Brighton &amp; Hove Albion</span>
        <span class="sport-event-meta"><span>UEFA Conference League</span></span>
        <span class="sport-time">TV 19:30<small>Thu 17 Dec</small></span><span class="sport-event-channel-v705">TNT Sports 2</span></a>"""
    private val sports = """<a class="seo-programme-card seo-sports-card" href="/programme/3/x/"><span class="seo-sports-card-info">
        <strong>Live: NBA</strong><small class="seo-sports-card-subtitle muted">Lakers v Celtics</small><small class="seo-sports-card-channel">Sky Sports Main Event</small></span>
        <span class="seo-sports-card-time">Thu 17 Dec 21:45</span></a>"""

    @Test fun parsesBothPageLayouts() {
        val f = UkListings.parseFootball(football, now)
        assertEquals(listOf("Crewe Alexandra v Salford City", "Panathinaikos v Brighton & Hove Albion"), f.map { it.title })
        assertEquals("Sky Sports Football", f[0].channel); assertEquals("EFL League Two", f[0].league)
        assertEquals(java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply { clear(); set(2026, 11, 17, 19, 30) }.timeInMillis / 1000, f[0].start) // December: UK time is UTC
        val s = UkListings.parseSports(sports, now).single()
        assertEquals("Live: NBA", s.title); assertEquals("Lakers v Celtics", s.sub); assertEquals("Sky Sports Main Event", s.channel)
    }

    @Test fun channelKeysIgnorePrefixesAndQualityTags() {
        assertEquals("sky sports football", UkListings.channelKey("UK| Sky Sports Football FHD RAW")); assertEquals("sky sports football", UkListings.channelKey("Sky Sports Football"))
        assertEquals("tnt sports 2", UkListings.channelKey("|UK| TNT Sports 2 4K")); assertNotEquals(UkListings.channelKey("TNT Sports 1"), UkListings.channelKey("TNT Sports 10"))
    }

    @Test fun aUkListingConfirmsTheChannelsOfThePlaylistWithThatName() {
        val j = JSONObject("""{"leagues":[{"abbreviation":"EFL League Two"}],"events":[{"date":"2026-12-17T20:00Z","status":{"type":{"state":"pre"}},"competitions":[{"competitors":[
            {"homeAway":"home","team":{"displayName":"Crewe Alexandra","shortDisplayName":"Crewe","name":"Crewe Alexandra","location":"Crewe","abbreviation":"CRE","logo":"c"}},
            {"homeAway":"away","team":{"displayName":"Salford City","shortDisplayName":"Salford City","name":"Salford City","location":"Salford","abbreviation":"SAL","logo":"s"}}]}]}]}""")
        val chans = listOf(LiveChannel(1, 0, "UK: Sky Sports Football HD", "", "", "1", false, 0), LiveChannel(2, 0, "UK: Sky Sports Football 4K", "", "", "1", false, 0), LiveChannel(3, 0, "UK: Sky Sports Main Event", "", "", "1", false, 0))
        val s = IptvSports.matchFeed(SportsFeed.parse(j, "Football", 7200), chans, { emptyList() }, now, emptyList(), UkListings.parseFootball(football, now))
        val g = s.single().games.single()
        assertEquals(listOf(2L, 1L), g.channels.map { it.streamId }) // both Sky Sports Football channels, 4K first; Main Event does not show it
    }

    @Test fun trackerListsEveryFixtureWithItsUkChannelNames() {
        val j = JSONObject("""{"leagues":[{"abbreviation":"EFL League Two"}],"events":[
            {"date":"2026-12-17T20:00Z","status":{"type":{"state":"pre"}},"competitions":[{"venue":{"fullName":"Mornflake Stadium","address":{"city":"Crewe"}},"competitors":[
            {"homeAway":"home","team":{"displayName":"Crewe Alexandra","shortDisplayName":"Crewe","name":"Crewe Alexandra","location":"Crewe","abbreviation":"CRE","logo":"c"}},
            {"homeAway":"away","team":{"displayName":"Salford City","shortDisplayName":"Salford City","name":"Salford City","location":"Salford","abbreviation":"SAL","logo":"s"}}]}]},
            {"date":"2026-12-17T20:00Z","status":{"type":{"state":"pre"}},"competitions":[{"competitors":[
            {"homeAway":"home","team":{"displayName":"Walsall","shortDisplayName":"Walsall","name":"Walsall","location":"Walsall","abbreviation":"WAL","logo":"w"}},
            {"homeAway":"away","team":{"displayName":"Barnet","shortDisplayName":"Barnet","name":"Barnet","location":"Barnet","abbreviation":"BAR","logo":"b"}}]}]}]}""")
        val games = IptvSports.fromFixtures(SportsFeed.parse(j, "Football", 7200), UkListings.parseFootball(football, now), now).single().games
        assertEquals(2, games.size)
        val crewe = games.first { it.home.startsWith("Crewe") }
        assertEquals(listOf("Sky Sports Football"), crewe.ukChannels); assertTrue(crewe.channels.isEmpty()); assertEquals("Mornflake Stadium|Crewe", crewe.venue)
        assertTrue(games.first { it.home == "Walsall" }.ukChannels.isEmpty())
    }

    @Test fun skyFootballListingAlsoCoversTheSky4kChannels() {
        val j = JSONObject("""{"leagues":[{"abbreviation":"EFL League Two"}],"events":[{"date":"2026-12-17T20:00Z","status":{"type":{"state":"pre"}},"competitions":[{"competitors":[
            {"homeAway":"home","team":{"displayName":"Crewe Alexandra","shortDisplayName":"Crewe","name":"Crewe Alexandra","location":"Crewe","abbreviation":"CRE","logo":"c"}},
            {"homeAway":"away","team":{"displayName":"Salford City","shortDisplayName":"Salford City","name":"Salford City","location":"Salford","abbreviation":"SAL","logo":"s"}}]}]}]}""")
        fun ch(id: Long, n: String) = LiveChannel(id, 0, n, "", "", "1", false, 0)
        val chans = listOf(ch(1, "UK: Sky Sports Football HD"), ch(2, "UK: Sky Sports 1 4K"), ch(3, "UK: Sky Sports Main Event 4K"), ch(4, "UK: Sky Sports Cricket 4K"), ch(5, "UK: Sky Sports 2 HD"), ch(6, "UK: TNT Sports 1 4K"))
        val g = IptvSports.matchFeed(SportsFeed.parse(j, "Football", 7200), chans, { emptyList() }, now, emptyList(), UkListings.parseFootball(football, now)).single().games.single()
        assertEquals(setOf(1L, 2L, 3L), g.channels.map { it.streamId }.toSet()) // not the cricket one, the HD 2, or TNT
    }

    @Test fun tntListingAlsoCoversUltimateAndTheTnt4kChannels() {
        val j = JSONObject("""{"leagues":[{"abbreviation":"UEFA Conference League"}],"events":[{"date":"2026-12-17T20:00Z","status":{"type":{"state":"pre"}},"competitions":[{"competitors":[
            {"homeAway":"home","team":{"displayName":"Panathinaikos","shortDisplayName":"Panathinaikos","name":"Panathinaikos","location":"Athens","abbreviation":"PAN","logo":"p"}},
            {"homeAway":"away","team":{"displayName":"Brighton & Hove Albion","shortDisplayName":"Brighton","name":"Brighton","location":"Brighton","abbreviation":"BHA","logo":"b"}}]}]}]}""")
        fun ch(id: Long, n: String) = LiveChannel(id, 0, n, "", "", "1", false, 0)
        val chans = listOf(ch(1, "UK: TNT Sports 1 HD"), ch(2, "UK: TNT Ultimate"), ch(3, "UK: TNT Sports 4K"), ch(4, "UK: TNT Sports 5 HD"), ch(5, "UK: Sky Sports 1 4K"))
        val g = IptvSports.matchFeed(SportsFeed.parse(j, "Football", 7200), chans, { emptyList() }, now, emptyList(), UkListings.parseFootball(football, now)).single().games.single()
        assertEquals(setOf(2L, 3L), g.channels.map { it.streamId }.toSet()) // the listing names TNT Sports 2, which this playlist lacks; Ultimate and the 4K one join, plain TNT HD channels and Sky do not
    }
}
