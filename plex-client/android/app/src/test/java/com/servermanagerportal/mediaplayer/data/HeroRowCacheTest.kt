package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeroRowCacheTest {
    @Test fun whatWasLearnedComesBackInANewRun() {
        val a = HeroRowCache()
        a.hero["s:1"] = true; a.random["s:1"] = false; a.labels["s:1"] = listOf("Heroes", "x"); a.section["s:1"] = "2"
        a.hero["s:2"] = false; a.random["s:2"] = true; a.labels["s:2"] = emptyList(); a.section["s:2"] = ""
        val b = HeroRowCache(); b.restore(a.toJson())
        assertTrue(b.hero["s:1"]!!); assertFalse(b.random["s:1"]!!); assertEquals(listOf("Heroes", "x"), b.labels["s:1"]); assertEquals("2", b.section["s:1"])
        assertFalse(b.hero["s:2"]!!); assertTrue(b.random["s:2"]!!); assertEquals(emptyList<String>(), b.labels["s:2"])
    }

    @Test fun thisRunsEntriesWinAndBadTextChangesNothing() {
        val a = HeroRowCache(); a.hero["s:1"] = true; a.random["s:1"] = false; a.labels["s:1"] = emptyList(); a.section["s:1"] = "2"
        val b = HeroRowCache(); b.hero["s:1"] = false; b.restore(a.toJson()); assertFalse(b.hero["s:1"]!!)
        val c = HeroRowCache(); c.restore("nope"); c.restore(null); assertTrue(c.hero.isEmpty())
    }
}
