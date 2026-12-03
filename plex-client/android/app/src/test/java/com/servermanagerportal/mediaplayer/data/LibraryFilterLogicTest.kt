package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryFilterLogicTest {
    private fun st(json: String = "{}") = JSONObject(json)

    @Test fun decadeAndYearExcludeEachOther() {
        val a = LibraryFilterLogic.pick(st("""{"year":"1999"}"""), "decade", "2000")
        assertEquals("2000", a.getString("decade")); assertEquals("", a.getString("year"))
        val b = LibraryFilterLogic.pick(a, "year", "2005")
        assertEquals("2005", b.getString("year")); assertEquals("", b.getString("decade"))
        // clearing one leaves the other alone
        assertEquals("2005", LibraryFilterLogic.pick(b, "decade", "").getString("year"))
    }

    @Test fun mediaGroupsLiveInMediaAndEmptyRemovesThem() {
        val a = LibraryFilterLogic.pick(st(), "bitrate", "10-20")
        assertEquals("10-20", a.getJSONObject("media").getString("bitrate"))
        assertFalse(LibraryFilterLogic.pick(a, "bitrate", "").getJSONObject("media").has("bitrate"))
        assertEquals(mapOf("genre" to "Drama"), LibraryQueryState.query(LibraryFilterLogic.pick(st(), "genre", "Drama")))
    }

    @Test fun unwatchedAndInProgressExcludeEachOther() {
        val a = LibraryFilterLogic.toggle(st("""{"inProgress":true}"""), "unwatched")
        assertTrue(a.getBoolean("unwatched")); assertFalse(a.getBoolean("inProgress"))
        val b = LibraryFilterLogic.toggle(a, "inProgress")
        assertTrue(b.getBoolean("inProgress")); assertFalse(b.getBoolean("unwatched"))
        assertFalse(LibraryFilterLogic.toggle(b, "inProgress").getBoolean("inProgress"))
    }

    @Test fun mediaSwitchesToggleAsOne() {
        val a = LibraryFilterLogic.toggle(st(), "dovi")
        assertEquals("1", a.getJSONObject("media").getString("dovi"))
        assertFalse(LibraryFilterLogic.toggle(a, "dovi").getJSONObject("media").has("dovi"))
        assertTrue(LibraryFilterLogic.toggle(st(), "duplicates").getBoolean("duplicate"))
    }

    @Test fun aSortPickedAgainFlipsAndANewOneIsTakenAsGiven() {
        assertEquals("addedAt:desc", LibraryFilterLogic.sort(st("""{"sort":"titleSort"}"""), "addedAt:desc").getString("sort"))
        assertEquals("addedAt:asc", LibraryFilterLogic.sort(st("""{"sort":"addedAt:desc"}"""), "addedAt:desc").getString("sort"))
        assertEquals("addedAt:desc", LibraryFilterLogic.sort(st("""{"sort":"addedAt:asc"}"""), "addedAt:desc").getString("sort"))
        // Title flips Z-A and back (its descending form is "titleSort:desc", ascending is plain "titleSort")
        assertEquals("titleSort:desc", LibraryFilterLogic.sort(st("""{"sort":"titleSort"}"""), "titleSort").getString("sort"))
        assertEquals("titleSort", LibraryFilterLogic.sort(st("""{"sort":"titleSort:desc"}"""), "titleSort").getString("sort"))
    }

    @Test fun clearKeepsTheSortAndCountsFollow() {
        val s = st("""{"sort":"year:desc","genre":"Drama","unwatched":true,"media":{"videoCodec":"hevc","dovi":"1"}}""")
        assertEquals(4, LibraryFilterLogic.activeCount(s))
        val c = LibraryFilterLogic.clear(s)
        assertEquals(0, LibraryFilterLogic.activeCount(c)); assertEquals("year:desc", c.getString("sort"))
        assertEquals(mapOf("sort" to "year:desc"), LibraryQueryState.query(c))
    }

    @Test fun actionsRouteByKind() {
        val s = LibraryFilterLogic.apply(st(), JSONObject("""{"kind":"pick","id":"genre","value":"Drama"}"""))
        assertEquals("Drama", s.getString("genre"))
        assertEquals("Drama", LibraryFilterLogic.apply(s, JSONObject("""{"kind":"nope"}""")).getString("genre"))
    }
}
