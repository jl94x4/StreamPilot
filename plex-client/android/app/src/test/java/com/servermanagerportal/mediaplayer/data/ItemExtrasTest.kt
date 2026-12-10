package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemExtrasTest {
    private fun obj(vararg p: Pair<String, Any?>) = JSONObject().also { o -> p.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) } }
    private fun arr(vararg v: Any) = JSONArray().also { a -> v.forEach { a.put(it) } }

    private val item = obj(
        "title" to "A Film", "tagline" to "Tag", "summary" to "Story.",
        "directors" to arr("Ann", "", "Bob", "Cy"),
        "guestStars" to arr(obj("name" to "Guest One")),
        "cast" to arr(obj("id" to "7", "name" to "Guest One", "role" to "G"), obj("id" to "", "name" to "No Id", "role" to "R"), obj("id" to "9", "name" to "Star", "role" to "Hero")),
    )
    private val related = arr(
        obj("identifier" to "similar", "title" to "More like this", "items" to arr(obj("ratingKey" to 55, "title" to "Other", "year" to 2001, "watched" to true), obj("ratingKey" to "56", "title" to "Third", "year" to null, "watched" to false))),
        obj("identifier" to "seasons", "title" to "Seasons", "items" to arr(obj("ratingKey" to "1", "title" to "Season 1"))),
        obj("identifier" to "empty", "title" to "Nothing", "items" to arr()),
    )

    @Test fun plainFieldsAndDirectorLine() {
        val d = ItemExtras.derive(item, related, "Top Cast", "Directed by {names}")
        assertEquals("A Film", d.getString("title"))
        assertEquals("Tag", d.getString("tagline"))
        assertEquals("Story.", d.getString("summary"))
        assertEquals("Directed by Ann, Bob", d.getString("castSub"))
    }

    @Test fun noDirectorsMeansNoLine() {
        assertEquals("", ItemExtras.derive(obj("title" to "x", "directors" to arr("", "")), arr(), "Cast", "Directed by {names}").getString("castSub"))
    }

    @Test fun seasonsFirstThenCastWithoutGuestsThenOtherShelvesAndEmptyOnesDropped() {
        val rails = ItemExtras.derive(item, related, "Top Cast", "x").getJSONArray("rails")
        assertEquals(listOf("Seasons", "Top Cast", "More like this"), (0 until rails.length()).map { rails.getJSONObject(it).getString("title") })
        val cast = rails.getJSONObject(1).getJSONArray("cards")
        assertEquals(listOf("No Id", "9"), listOf(cast.getJSONObject(0).getString("key"), cast.getJSONObject(1).getString("key")))
        assertEquals("Hero", cast.getJSONObject(1).getString("sub"))
        val more = rails.getJSONObject(2).getJSONArray("cards")
        assertEquals("2001", more.getJSONObject(0).getString("sub"))
        assertEquals("", more.getJSONObject(1).getString("sub"))
        assertTrue(more.getJSONObject(0).getBoolean("watched"))
        assertTrue(rails.getJSONObject(0).getBoolean("seasons"))
    }

    @Test fun castIsCappedAtFifteen() {
        val many = JSONArray().also { a -> (1..20).forEach { a.put(obj("id" to "$it", "name" to "P$it", "role" to "")) } }
        val rails = ItemExtras.derive(obj("cast" to many), arr(), "Cast", "x").getJSONArray("rails")
        assertEquals(15, rails.getJSONObject(0).getJSONArray("cards").length())
    }

    @Test fun diffAgreesOnItsOwnOutputAndNamesWhatDiffers() {
        val d = ItemExtras.derive(item, related, "Top Cast", "Directed by {names}")
        assertTrue(ItemExtras.diff(d, JSONObject(d.toString())).isEmpty())
        val page = JSONObject(d.toString()).put("tagline", "Other")
        page.getJSONArray("rails").getJSONObject(2).getJSONArray("cards").getJSONObject(0).put("watched", false)
        val diffs = ItemExtras.diff(d, page)
        assertEquals(2, diffs.size)
        assertTrue(diffs[0].startsWith("tagline"))
        assertTrue(diffs[1].contains("watched"))
    }

    @Test fun pageExtraRailsAreIgnored() {
        val d = ItemExtras.derive(item, arr(), "Cast", "x")
        val page = JSONObject(d.toString())
        page.getJSONArray("rails").put(obj("title" to "Extras", "kind" to "extra", "cards" to arr()))
        assertTrue(ItemExtras.diff(d, page).isEmpty())
    }
}
