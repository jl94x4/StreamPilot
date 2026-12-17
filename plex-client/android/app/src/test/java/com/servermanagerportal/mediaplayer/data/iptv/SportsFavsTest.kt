package com.servermanagerportal.mediaplayer.data.iptv

import org.junit.Assert.*
import org.junit.Test

class SportsFavsTest {
    private fun game(sport: String, league: String, home: String, away: String) = SportsGame(sport, league, "$home v $away", home, away, 0, 1, emptyList())

    @Test fun leaguesAndTeamsMatchGames() {
        val f = SportsFavs().toggleLeague("Premier League").toggleTeam("Crewe Alexandra")
        assertTrue(f.matches(game("Football", "Premier League", "Arsenal", "Chelsea")))
        assertTrue(f.matches(game("Football", "EFL League Two", "Walsall", "crewe alexandra")))
        assertFalse(f.matches(game("Football", "EFL League Two", "Walsall", "Barnet")))
        assertTrue(SportsFavs().toggleLeague("NBA").matches(game("NBA", "NBA", "Lakers", "Celtics"))) // other sports use the sport as the section
    }

    @Test fun togglingAndStoring() {
        val f = SportsFavs().toggleLeague("NBA").toggleTeam("Arsenal")
        assertEquals(f.toJson(), SportsFavs.parse(f.toJson()).toJson())
        assertTrue(SportsFavs.parse(f.toJson()).isTeam("ARSENAL"))
        assertTrue(f.toggleLeague("NBA").toggleTeam("arsenal").isEmpty)
        assertTrue(SportsFavs.parse("not json").isEmpty); assertTrue(SportsFavs.parse(null).isEmpty)
    }
}
