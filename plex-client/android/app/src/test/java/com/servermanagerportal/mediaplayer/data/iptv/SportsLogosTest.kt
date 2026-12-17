package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.junit.Assert.*
import org.junit.Test

class SportsLogosTest {
    private class Mem : KeyValueWriter {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    private val seen = ArrayList<String>()
    private val tr = PlexTransport { url, _, _ ->
        seen.add(url)
        when {
            "searchteams.php?t=Arsenal" in url -> """{"teams":[{"strTeam":"Arsenal Women","strSport":"Soccer","strLeague":"English Premier League","strBadge":"https://x/w.png"},{"strTeam":"Arsenal","strSport":"Soccer","strLeague":"English Premier League","strBadge":"https://x/arsenal.png"}]}"""
            "searchteams.php?t=Nobody" in url -> """{"teams":null}"""
            "searchteams.php?t=Villa" in url -> """{"teams":[{"strTeam":"Aston Villa","strTeamAlternate":"Villa","strSport":"Soccer","strLeague":"English Premier League","strBadge":"https://x/villa.png"}]}"""
            "lookupleague.php?id=4328" in url -> """{"leagues":[{"strLeague":"English Premier League","strBadge":"https://x/pl.png"}]}"""
            "lookupleague.php?id=4387" in url -> """{"leagues":[{"strLeague":"Something else","strBadge":"https://x/no.png"}]}"""
            else -> null
        }
    }

    @Test fun teamsAndLeaguesGetBadgesOnlyWhenTheNameFits() {
        SportsLogos.forgetMemory()
        val st = Mem(); val logos = SportsLogos(st, tr, {})
        var changes = 0
        logos.resolve(listOf(Triple("team", "Arsenal", "Premier League"), Triple("team", "Nobody", "Premier League"), Triple("team", "Villa", "Premier League"), Triple("league", "Premier League", ""), Triple("league", "NBA", ""), Triple("league", "Mystery Cup", "")), { false }) { changes++ }
        assertEquals("https://x/arsenal.png/small", logos.peek("team", "Arsenal", "Premier League")) // "Arsenal Women" is skipped
        assertEquals("", logos.peek("team", "Nobody", "Premier League"))
        assertEquals("https://x/villa.png/small", logos.peek("team", "Villa", "Premier League"))
        assertEquals("https://x/pl.png/small", logos.peek("league", "Premier League"))
        assertEquals("", logos.peek("league", "NBA")) // the service named a different league
        assertEquals("", logos.peek("league", "Mystery Cup"))
        assertEquals(6, changes)
        assertTrue(seen.none { "Mystery" in it }) // no request for a league with no known id
    }

    @Test fun theClubInTheGamesLeagueWinsOverASameNamedClubElsewhere() {
        SportsLogos.forgetMemory()
        val tr2 = PlexTransport { _, _, _ -> """{"teams":[{"strTeam":"Austin Spurs","strSport":"Basketball","strLeague":"NBA G League","strBadge":"https://x/austin.png"},{"strTeam":"Tottenham Hotspur","strTeamAlternate":"Spurs, THFC","strSport":"Soccer","strLeague":"English Premier League","strBadge":"https://x/spurs.png"},{"strTeam":"San Antonio Spurs","strSport":"Basketball","strLeague":"NBA","strBadge":"https://x/sa.png"}]}""" }
        val l = SportsLogos(Mem(), tr2, {})
        l.resolve(listOf(Triple("team", "Spurs", "Premier League"), Triple("team", "Spurs", "NBA"), Triple("team", "Spurs", "Serie A")), { false }) {}
        assertEquals("https://x/spurs.png/small", l.peek("team", "Spurs", "Premier League"))
        assertEquals("https://x/sa.png/small", l.peek("team", "Spurs", "NBA"))
        assertEquals("", l.peek("team", "Spurs", "Serie A")) // no Serie A club called Spurs: no badge rather than a wrong one
    }

    @Test fun answersAreRememberedAndAFailedRequestStopsTheRunWithoutBeingRemembered() {
        SportsLogos.forgetMemory()
        val st = Mem()
        SportsLogos(st, tr, {}).resolve(listOf(Triple("team", "Arsenal", "Premier League")), { false }) {}
        seen.clear(); SportsLogos.forgetMemory() // a new start of the app: the answer comes back from the store
        val again = SportsLogos(st, tr, {})
        again.resolve(listOf(Triple("team", "Arsenal", "Premier League"), Triple("team", "Unknown FC", "Premier League"), Triple("team", "Villa", "Premier League")), { false }) {}
        assertEquals("https://x/arsenal.png/small", again.peek("team", "Arsenal", "Premier League"))
        assertEquals(1, seen.size) // Arsenal was not asked again; Unknown FC failed (null) and ended the run
        assertNull(again.peek("team", "Unknown FC", "Premier League")); assertNull(again.peek("team", "Villa", "Premier League"))
    }
}
