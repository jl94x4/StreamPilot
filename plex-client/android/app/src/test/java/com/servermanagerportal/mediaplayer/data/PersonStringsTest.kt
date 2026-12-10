package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class PersonStringsTest {
    private val en = mapOf("person.more" to "More", "person.inDays" to "In {count} days", "person.inDays_plural" to "In {count} days",
        "common.showLess" to "Show less", "mediaPlayerPage.emptyPerson" to "Nothing for {name}", "person.careerSpan" to "{from} to {to}")

    @Test fun keepsThePlaceholdersForThePageToFillAndAddsTheTwoExtraLines() {
        val m = PersonStrings.forPage(Strings(en, en), "Ann Lee")
        assertEquals("More", m["more"])
        assertEquals("In {count} days", m["inDays"])
        assertEquals("{from} to {to}", m["careerSpan"])
        assertEquals("Show less", m["showLess"])
        assertEquals("Nothing for Ann Lee", m["emptyPerson"])
        // an unknown key reads as its own key, as on the page
        assertEquals("person.deceased", m["deceased"])
    }

    @Test fun realCatalogHasEveryKey() {
        val dir = File("src/main/assets/i18n")
        assumeTrue(File(dir, "en.json").exists())
        val e = Strings.parse(File(dir, "en.json").readText())
        val m = PersonStrings.forPage(Strings(e, e), "Ann")
        for (k in PersonStrings.KEYS) assertFalse("missing person.$k", m[k]!!.startsWith("person.") || m[k] == "common.showLess")
        assertFalse(m["emptyPerson"]!!.startsWith("mediaPlayerPage."))
    }
}
