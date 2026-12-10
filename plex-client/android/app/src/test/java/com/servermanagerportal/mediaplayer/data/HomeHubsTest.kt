package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeHubsTest {
    private fun j(s: String) = JSONObject(s)
    private fun hub(id: String, title: String, vararg items: String, extra: String = "") =
        j("""{"identifier":"$id","title":"$title","items":[${items.joinToString(",") { """{"ratingKey":"$it"}""" }}]$extra}""")

    private fun keys(h: JSONObject) = (0 until h.getJSONArray("items").length()).map { h.getJSONArray("items").getJSONObject(it).getString("ratingKey") }
    private val noShuffle: (List<JSONObject>) -> List<JSONObject> = { it.reversed() }

    @Test fun hubKinds() {
        assertTrue(HomeHubs.continueHub(hub("home.continue", "Continue Watching")))
        assertTrue(HomeHubs.continueHub(hub("home.ondeck", "x")))
        assertTrue(HomeHubs.continueHub(hub("a", "In Progress")))
        assertFalse(HomeHubs.continueHub(hub("a", "Recently Added")))
        assertTrue(HomeHubs.becauseHub(hub("because:123", "x")))
        assertTrue(HomeHubs.becauseHub(hub("x", "Because You Watched Heat")))
        assertFalse(HomeHubs.contentHomeHub(hub("a", "Empty")))
        assertFalse(HomeHubs.contentHomeHub(hub("home.playlists", "My Playlists", "1")))
        assertTrue(HomeHubs.contentHomeHub(hub("custom.collection", "Marvel", "1")))
        assertFalse(HomeHubs.realPinnedHub(hub("recentlyAdded.6", "Recently Added", "1")))
        assertTrue(HomeHubs.realPinnedHub(hub("custom.collection", "Marvel", "1")))
    }

    @Test fun shellKeysKeepEachPin() {
        val a = j("""{"hubIdentifier":"custom.collection","key":"/hubs/a","title":"Marvel"}""")
        val b = j("""{"hubIdentifier":"custom.collection","key":"/hubs/b","title":"DC"}""")
        val dupe = j("""{"hubIdentifier":"Custom.Collection","key":"/HUBS/A","title":"MARVEL"}""")
        assertEquals("custom.collection|/hubs/a|marvel", HomeHubs.hubShellKey(a))
        assertEquals(listOf(a, b), HomeHubs.uniqueHubShells(listOf(a, b), listOf(dupe)))
        assertEquals("", HomeHubs.hubShellKey(j("{}")))
    }

    @Test fun uniquifyAndMerge() {
        val out = HomeHubs.uniquifyHubs(listOf(hub("x", "A"), hub("x", "B"), j("""{"title":"C"}""")))
        assertEquals(listOf("x", "x:1", "hub-2"), out.map { it.getString("identifier") })
        val merged = HomeHubs.mergeHomeHubs(listOf(hub("a", "A", "1")), listOf(hub("A", "dup", "2"), hub("b", "B", "3"), hub("c", "C")))
        assertEquals(listOf("a", "b"), merged.map { it.getString("identifier") })
    }

    @Test fun repeatTitlesKeepEarliestServerInFirstPlace() {
        val h = j(
            """{"identifier":"x","title":"X","items":[
            {"ratingKey":"1","plexGuid":"g1","serverId":"b"},{"ratingKey":"2","plexGuid":"g2","serverId":"a"},
            {"ratingKey":"3","plexGuid":"g1","serverId":"a"},{"ratingKey":"4"},{"ratingKey":"5"}]}""",
        )
        val out = HomeHubs.dropRepeatTitles(h, listOf("a", "b"))
        assertEquals(listOf("3", "2", "4", "5"), keys(out))
        val untouched = hub("x", "X", "1", "2")
        assertSame(untouched, HomeHubs.dropRepeatTitles(untouched, listOf("a")))
        val cont = j("""{"identifier":"home.continue","title":"Continue Watching","items":[{"ratingKey":"1","plexGuid":"g"},{"ratingKey":"2","plexGuid":"g"}]}""")
        assertSame(cont, HomeHubs.dropRepeatTitles(cont, listOf("a")))
    }

    @Test fun sameTitleMergesDedupesAndDropsUntitled() {
        val rows = listOf(hub("a", "Marvel", "1", "2"), hub("b", "marvel", "2", "3"), hub("c", "", "9"), hub("d", "Solo", "7", "8", extra = ""","randomOrder":true"""))
        val out = HomeHubs.mergeSameTitleHubs(rows, noShuffle)
        assertEquals(2, out.size)
        assertEquals(listOf("1", "2", "3"), keys(out[0]))
        assertEquals("a", out[0].getString("identifier"))
        assertEquals(listOf("8", "7"), keys(out[1]))
    }

    @Test fun sharedLabelsMergeIntoOneRowAtFirstPosition() {
        val rows = listOf(
            hub("a", "Marvel", "1", extra = ""","labels":["Superhero","Kometa"],"hubKey":"/k/a","collectionRatingKey":"10""""),
            hub("b", "Plain", "5"),
            hub("c", "DC", "2", "1", extra = ""","labels":["superhero"],"hubKey":"/k/c""""),
            hub("d", "Other", "6", extra = ""","labels":["Solo"]"""),
        )
        val out = HomeHubs.mergeSameLabelHubs(rows, noShuffle)
        assertEquals(listOf("label:superhero", "b", "d"), out.map { it.getString("identifier") })
        val merged = out[0]
        assertEquals("Superhero", merged.getString("title"))
        assertEquals(listOf("1", "2"), keys(merged))
        assertEquals("10", merged.getString("collectionRatingKey"))
        assertEquals("/k/a", merged.getString("hubKey"))
        assertEquals(JSONArray(listOf("Superhero", "Kometa", "superhero")).toString(), merged.getJSONArray("labels").toString())
    }

    @Test fun reservedLabelsNeverMerge() {
        val rows = listOf(
            hub("a", "A", "1", extra = ""","labels":["Kometa","hero"]"""),
            hub("b", "B", "2", extra = ""","labels":["kometa","Hero"]"""),
        )
        assertEquals(listOf("a", "b"), HomeHubs.mergeSameLabelHubs(rows, noShuffle).map { it.getString("identifier") })
        assertTrue(HomeHubs.isReservedHomeMergeLabel(""))
        assertTrue(HomeHubs.isReservedHomeMergeLabel("Collexions"))
        assertFalse(HomeHubs.isReservedHomeMergeLabel("Christmas"))
    }

    @Test fun heroRowSurvivesMerge() {
        val rows = listOf(hub("a", "Same", "1"), hub("b", "Same", "2", extra = ""","heroRow":true"""))
        val out = HomeHubs.mergeSameTitleHubs(rows, noShuffle)
        assertTrue(out[0].getBoolean("heroRow"))
        assertFalse(HomeHubs.mergeSameTitleHubs(listOf(hub("a", "Same", "1"), hub("b", "Same", "2")), noShuffle)[0].has("heroRow"))
    }
}
