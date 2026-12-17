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
        logos.resolve(listOf(Triple("team", "Arsenal", "Football"), Triple("team", "Nobody", "Football"), Triple("team", "Villa", "Football"), Triple("league", "Premier League", ""), Triple("league", "NBA", ""), Triple("league", "Mystery Cup", "")), { false }) { changes++ }
        assertEquals("https://x/arsenal.png/small", logos.peek("team", "Arsenal", "Football")) // "Arsenal Women" is skipped
        assertEquals("", logos.peek("team", "Nobody", "Football"))
        assertEquals("https://x/villa.png/small", logos.peek("team", "Villa", "Football"))
        assertEquals("https://x/pl.png/small", logos.peek("league", "Premier League"))
        assertEquals("", logos.peek("league", "NBA")) // the service named a different league
        assertEquals("", logos.peek("league", "Mystery Cup"))
        assertEquals(6, changes)
        assertTrue(seen.none { "Mystery" in it }) // no request for a league with no known id
    }

    @Test fun theClubOfTheGamesSportWinsOverASameNamedClubElsewhere() {
        SportsLogos.forgetMemory()
        val tr2 = PlexTransport { _, _, _ -> """{"teams":[{"strTeam":"Austin Spurs","strSport":"Basketball","strLeague":"NBA G League","strBadge":"https://x/austin.png"},{"strTeam":"Tottenham Hotspur","strTeamAlternate":"Spurs, THFC","strSport":"Soccer","strLeague":"English Premier League","strBadge":"https://x/spurs.png"},{"strTeam":"San Antonio Spurs","strSport":"Basketball","strLeague":"NBA","strBadge":"https://x/sa.png"}]}""" }
        val l = SportsLogos(Mem(), tr2, {})
        l.resolve(listOf(Triple("team", "Spurs", "Football"), Triple("team", "Spurs", "NBA")), { false }) {}
        assertEquals("https://x/spurs.png/small", l.peek("team", "Spurs", "Football"))
        assertEquals("https://x/sa.png/small", l.peek("team", "Spurs", "NBA"))
    }

    @Test fun answersAreRememberedAndAFailedRequestStopsTheRunWithoutBeingRemembered() {
        SportsLogos.forgetMemory()
        val st = Mem()
        SportsLogos(st, tr, {}).resolve(listOf(Triple("team", "Arsenal", "Football")), { false }) {}
        seen.clear(); SportsLogos.forgetMemory() // a new start of the app: the answer comes back from the store
        val again = SportsLogos(st, tr, {})
        again.resolve(listOf(Triple("team", "Arsenal", "Football"), Triple("team", "Unknown FC", "Football"), Triple("team", "Villa", "Football")), { false }) {}
        assertEquals("https://x/arsenal.png/small", again.peek("team", "Arsenal", "Football"))
        assertEquals(2, seen.size) // Arsenal was not asked again; Unknown FC failed (null, skipped); Villa was asked
        assertNull(again.peek("team", "Unknown FC", "Football")); assertEquals("https://x/villa.png/small", again.peek("team", "Villa", "Football"))
    }

    @Test fun aHomeGroundPhotoComesFromTheClubsStadiumNameThenWikipedia() {
        SportsLogos.forgetMemory()
        val tr3 = PlexTransport { url, _, _ ->
            when {
                "searchteams.php?t=Brentford" in url -> """{"teams":[{"strTeam":"Brentford","strSport":"Soccer","strLeague":"English Premier League","strBadge":"https://x/b.png","strStadium":"Brentford Community Stadium"}]}"""
                "page/summary/Brentford_Community_Stadium" in url -> """{"type":"standard","description":"Football stadium in London","extract":"The Gtech Community Stadium","thumbnail":{"source":"https://w/330px-b.jpg"},"originalimage":{"width":4000}}"""
                "searchteams.php?t=Nowhere" in url -> """{"teams":[{"strTeam":"Nowhere","strSport":"Soccer","strLeague":"English Premier League","strBadge":"https://x/n.png","strStadium":"Some Road"}]}"""
                "page/summary/Some_Road" in url -> """{"type":"standard","description":"Road in Leeds","extract":"A road","thumbnail":{"source":"https://w/road.jpg"}}"""
                else -> throw com.servermanagerportal.mediaplayer.data.PlexHttpException(404, "not found")
            }
        }
        val l = SportsLogos(Mem(), tr3, {})
        l.resolve(listOf(Triple("stadium", "Brentford", "Football"), Triple("stadium", "Nowhere", "Football")), { false }) {}
        assertEquals("https://w/640px-b.jpg", l.peek("stadium", "Brentford", "Football"))
        assertEquals("", l.peek("stadium", "Nowhere", "Football")) // the page is about a road, not a ground
        assertEquals("", l.randomStadium("anything")) // with fewer than 8 grounds known no ground is borrowed (every card would show the same one)
    }
}
