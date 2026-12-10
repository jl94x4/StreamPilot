package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryQueryStateTest {
    @Test fun anEmptyStateAsksForNothing() {
        assertEquals(emptyMap<String, String>(), LibraryQueryState.query(JSONObject()))
    }

    @Test fun sortFacetsSwitchesAndMediaFiltersAreAllCarried() {
        val state = JSONObject("""{"sort":"addedAt:desc","genre":"Drama","year":"1999","actor":"Tim","unwatched":true,"hdr":true,
            "media":{"videoCodec":"hevc","bitrate":"10-","dovi":"1","junk":"x","atmos":""}}""")
        val q = LibraryQueryState.query(state, "B")
        assertEquals(mapOf("videoCodec" to "hevc", "bitrate" to "10-", "dovi" to "1", "sort" to "addedAt:desc", "genre" to "Drama",
            "year" to "1999", "actor" to "Tim", "unwatched" to "1", "hdr" to "1", "letter" to "B"), q)
        // the page's order: media filters, sort, facets, switches, letter
        assertEquals(listOf("videoCodec", "bitrate", "dovi", "sort", "genre", "year", "actor", "unwatched", "hdr", "letter"), q.keys.toList())
    }

    @Test fun inProgressWinsOverUnwatchedAsOnThePage() {
        val q = LibraryQueryState.query(JSONObject("""{"inProgress":true,"unwatched":true,"duplicate":true}"""))
        assertEquals(mapOf("inProgress" to "1", "duplicate" to "1"), q)
    }

    @Test fun textIsNotTrimmedButMediaValuesAre() {
        val q = LibraryQueryState.query(JSONObject("""{"label":"a b","media":{"audioCodec":"  aac "}}"""))
        assertEquals("aac", q["audioCodec"]); assertEquals("a b", q["label"])
    }
}
