package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryStatesTest {
    @After fun reset() = LibraryStates.clear()

    @Test fun aLibraryHasNoStateUntilItIsPut() {
        assertNull(LibraryStates.get("a"))
        LibraryStates.put("a", JSONObject("""{"sort":"titleSort"}"""))
        assertEquals("titleSort", LibraryStates.get("a")!!.getString("sort"))
        assertNull(LibraryStates.get("b"))
    }

    @Test fun whatIsReadBackIsACopy() {
        LibraryStates.put("a", JSONObject("""{"genre":"Drama"}"""))
        LibraryStates.get("a")!!.put("genre", "Comedy")
        assertEquals("Drama", LibraryStates.get("a")!!.getString("genre"))
    }

    @Test fun aPatchKeepsTheRestAndFeedsTheQuery() {
        LibraryStates.put("a", JSONObject("""{"sort":"titleSort","genre":"Drama"}"""))
        val next = LibraryStates.patch("a", JSONObject("""{"genre":"","unwatched":true}"""))
        assertEquals(mapOf("sort" to "titleSort", "unwatched" to "1"), LibraryQueryState.query(next))
        assertEquals(mapOf("unwatched" to "1", "sort" to "titleSort").toSortedMap(), LibraryQueryState.query(LibraryStates.get("a")!!).toSortedMap())
    }
}
