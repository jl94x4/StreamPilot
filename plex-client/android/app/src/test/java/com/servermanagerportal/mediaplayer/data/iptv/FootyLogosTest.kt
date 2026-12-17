package com.servermanagerportal.mediaplayer.data.iptv

import org.junit.Assert.*
import org.junit.Test

class FootyLogosTest {
    private val f = FootyLogos(listOf("arsenal", "arsenal-tula", "aston-villa", "villa-dalmine", "paris-saint-germain-psg", "stade-rennais", "real-betis-balompie",
        "coventry-city", "coventry-blaze", "panama-national-team", "egypt-national-team", "egyptian-premier-league", "tottenham-hotspur", "santos-fc", "santos-laguna", "gaziantep-fk"))
    private fun slug(u: String?) = u?.substringAfter("previews/")?.substringBefore("/")

    @Test fun exactAliasAndNationalTeamNamesFindTheirCrest() {
        assertEquals("arsenal", slug(f.find("Arsenal")))
        assertEquals("aston-villa", slug(f.find("Villa")))
        assertEquals("paris-saint-germain-psg", slug(f.find("Paris SG")))
        assertEquals("stade-rennais", slug(f.find("Rennes")))
        assertEquals("real-betis-balompie", slug(f.find("Real Betis")))
        assertEquals("tottenham-hotspur", slug(f.find("Spurs")))
        assertEquals("panama-national-team", slug(f.find("Panama")))
        assertEquals("egypt-national-team", slug(f.find("Egypt")))
        assertEquals("gaziantep-fk", slug(f.find("Gaziantep FK")))
        assertEquals("gaziantep-fk", slug(f.find("Gaziantep")))
        assertEquals("coventry-city", slug(f.find("Coventry City")))
    }

    @Test fun unknownOrAmbiguousNamesGetNothing() {
        assertNull(f.find("TBC")); assertNull(f.find("PS")); assertNull(f.find("1W"))
        assertNull(f.find("Coventry")) // two crests fit equally well
        assertTrue(f.find("Arsenal")!!.endsWith("arsenal-logo-footylogos-320.webp"))
    }
}
