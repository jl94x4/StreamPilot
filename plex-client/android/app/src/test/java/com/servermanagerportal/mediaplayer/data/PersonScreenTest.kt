package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PersonScreenTest {
    private val p = PersonScreen { LocalDate.of(2026, 12, 4) }
    private val s = mapOf("careerLabel" to "Career", "careerSpan" to "{from} – {to}", "careerYears" to "{count} years", "busiestDecade" to "Busiest decade",
        "decadeLabel" to "{decade}s", "filmographyCount" to "{count} credits", "creditsLabel" to "Credits", "creditsSplit" to "{movies} films · {shows} shows",
        "nextBirthday" to "Next birthday", "inDays" to "in {count} days", "today" to "Today", "yearsOld" to "{count} years old", "bornLabel" to "Born",
        "diedLabel" to "Died", "aged" to "aged {count}", "birthplaceLabel" to "Birthplace", "noBiography" to "No bio for {name}.", "more" to "More",
        "fullFilmography" to "Full filmography", "movieType" to "Film", "showType" to "Series", "onServerBadge" to "On server")

    private fun credit(year: Int?, tv: Boolean = false) = PersonScreen.Credit("i$year$tv", "T", year, tv, "", false, "")

    @Test fun signatureTileShowsOnlyWithASignature() {
        val with = p.page("Name", JSONObject().put("biography", "x").put("signature", "https://example.test/sig.png"), emptyList(), emptyList(), s + ("signature" to "Signature"), "en", false, false).toString()
        val without = p.page("Name", JSONObject().put("biography", "x"), emptyList(), emptyList(), s + ("signature" to "Signature"), "en", false, false).toString()
        assertTrue(with.contains("https://example.test/sig.png"))
        assertTrue(with.contains("SIGNATURE"))
        assertTrue(!without.contains("SIGNATURE"))
    }

    @Test fun ageCountsWholeYears() {
        assertEquals(55, p.ageYears("1971-03-12"))
        assertEquals(54, p.ageYears("1971-12-05"))
        assertEquals(30, p.ageYears("1950-01-01", "1980-01-01"))
        assertNull(p.ageYears("nope"))
        assertNull(p.ageYears("2030-01-01"))
    }

    @Test fun nextBirthdayDays() {
        assertEquals(0, p.daysUntilNextBirthday("1990-12-04"))
        assertEquals(1, p.daysUntilNextBirthday("1990-12-05"))
        assertEquals(98, p.daysUntilNextBirthday("1971-03-12"))
    }

    @Test fun biographyPreview() {
        assertEquals(Triple("", "", false), p.bioPreview("  "))
        assertEquals(Triple("a", "b\n\nc", true), p.bioPreview("a\n\nb\n\nc"))
        assertEquals(Triple("short", "", false), p.bioPreview("short"))
        val long = ("Sentence number one is here. ".repeat(30)).trim()
        val (pre, rest, more) = p.bioPreview(long)
        assertTrue(more && pre.length <= 420 && (pre + " " + rest).replace(Regex("\\s+"), " ") == long)
    }

    @Test fun glanceTilesFollowThePagesOrderAndCap() {
        val rows = listOf(credit(1994), credit(1995), credit(2005, true), credit(2025))
        val g = p.glance(rows, "1971-03-12", false, s)
        assertEquals(listOf("Career", "Busiest decade", "Credits", "Next birthday"), g.map { it.label })
        assertEquals("1994 – 2025", g[0].value); assertEquals("31 years", g[0].sub)
        assertEquals("1990s", g[1].value); assertEquals("2 credits", g[1].sub)
        assertEquals("4", g[2].value); assertEquals("3 films · 1 shows", g[2].sub)
        assertEquals("in 98 days", g[3].value); assertEquals("56 years old", g[3].sub)
    }

    @Test fun oneDecadeHasNoBusiestTileAndTheDeceasedNoBirthday() {
        val g = p.glance(listOf(credit(1991), credit(1999)), "1950-01-01", true, s)
        assertEquals(listOf("Career", "Credits"), g.map { it.label })
        assertEquals("", p.glance(listOf(credit(2001)), "", false, s)[0].sub)
    }

    @Test fun lifeFactsOnlyWhatTheProfileHas() {
        val f = p.lifeFacts(JSONObject().put("birthday", "1950-01-01").put("deathday", "1980-06-01").put("placeOfBirth", "Rome"), "en-US", s)
        assertEquals(listOf("Born", "Birthplace", "Died"), f.map { it.label })
        assertEquals("Jan 1, 1950", f[0].value)
        assertEquals("Jun 1, 1980 · aged 30", f[2].value)
        assertEquals(emptyList<PersonScreen.Tile>(), p.lifeFacts(null, "en", s))
    }

    @Test fun decadesNewestFirstUndatedLast() {
        val d = p.decades(listOf(credit(1994), credit(null), credit(2011), credit(1999)))
        assertEquals(listOf("2010", "1990", "—"), d.map { it.first })
        assertEquals(2, d[1].second.size)
    }

    @Test fun theFilmographyFallsBackToTheServerTitles() {
        val items = listOf(JSONObject().put("ratingKey", "9").put("title", "Show").put("year", 2001).put("type", "show"))
        val c = p.credits(emptyList(), items)
        assertEquals(1, c.size); assertTrue(c[0].tv && c[0].onServer && c[0].ratingKey == "9")
    }

    @Test fun thePageHasTheBlocksInOrderAndFocusableCredits() {
        val profile = JSONObject().put("biography", "One.\n\nTwo.").put("birthday", "1971-03-12").put("knownForDepartment", "Acting")
        val fil = JSONArray().put(JSONObject().put("id", "1").put("title", "A").put("year", "1994").put("mediaType", "movie").put("onServer", true).put("ratingKey", "77"))
        val page = p.page("Name", profile, emptyList(), (0 until fil.length()).map { fil.getJSONObject(it) }, s, "en", false, false)
        val blocks = page.getJSONArray("blocks")
        val hero = blocks.getJSONObject(0)
        assertEquals("image", hero.getString("type"))
        assertTrue(page.toString().contains("\"text\":\"ACTING\"") && page.toString().contains("\"text\":\"Name\""))
        assertTrue(hero.getBoolean("circle"))
        assertTrue(page.toString().contains("\"key\":\"credit~77\""))
        assertTrue(page.toString().contains("person-bio-more"))
        assertEquals(61.0, page.getDouble("padL"), 0.0)
    }

    @Test fun phoneRailIsACaptionedThreeColumnGrid() {
        val rail = org.json.JSONArray()
        for (n in 1..4) rail.put(org.json.JSONObject().put("key", "k$n").put("img", "u$n").put("title", "Title $n").put("sub", "202$n"))
        val extras = org.json.JSONObject().put("phone", true).put("vw", 195).put("rail", rail).put("railTitle", "On this server").put("tab", "server")
        val page = PersonScreen().page("Name", null, emptyList(), emptyList(), emptyMap(), "en", false, false, extras).toString()
        assertTrue(page.contains("Title 4") && page.contains("2024") && page.contains("rail~k4"))
        assertTrue(!page.contains("\"hscroll\""))
    }

    @Test fun resolutionChipsFilterTheGridAndTheAboutTabHoldsTheRest() {
        fun item(k: String, res: String) = org.json.JSONObject().put("ratingKey", k).put("title", "T$k").put("versions", org.json.JSONArray().put(org.json.JSONObject().put("resolution", res)))
        val rows = listOf(item("1", "4K"), item("2", "1080p"), item("3", "1080p"), item("4", "720p"))
        assertEquals("4K", PersonScreen.resOf(rows[0])); assertEquals("1080p", PersonScreen.resOf(rows[1])); assertEquals("", PersonScreen.resOf(org.json.JSONObject()))
        val rail = PersonScreen.railCards(rows) { "u" }
        val extras = org.json.JSONObject().put("phone", true).put("vw", 195).put("rail", rail).put("railTitle", "On this server").put("tab", "server")
        val all = PersonScreen().page("Name", null, rows, emptyList(), emptyMap(), "en", false, false, extras).toString()
        assertTrue(all.contains("person-res-4K") && all.contains("person-res-1080p") && all.contains("person-tab-about") && all.contains("rail~4"))
        val only = PersonScreen().page("Name", null, rows, emptyList(), emptyMap(), "en", false, false, extras.put("res", "1080p")).toString()
        assertTrue(only.contains("rail~2") && only.contains("rail~3") && !only.contains("rail~1") && !only.contains("rail~4"))
        val about = PersonScreen().page("Name", null, rows, emptyList(), emptyMap(), "en", false, false, extras.put("res", "").put("tab", "about")).toString()
        assertTrue(!about.contains("rail~1") && about.contains("person-tab-server"))
    }
}
