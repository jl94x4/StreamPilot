package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class StringsTest {
    private val en = mapOf("a.hello" to "Hello {name}", "a.item" to "{count} item", "a.item_plural" to "{count} items", "a.only" to "English only", "a.same" to "same")
    private val de = mapOf("a.hello" to "Hallo {name}", "a.item" to "{count} Eintrag", "a.item_plural" to "{count} Einträge")
    private val s = Strings(de, en)

    @Test fun interpolatesAndKeepsUnknownPlaceholders() {
        assertEquals("Hallo Ann", s.t("a.hello", mapOf("name" to "Ann")))
        assertEquals("Hallo {name}", s.t("a.hello"))
        assertEquals("Hallo {name}", s.t("a.hello", mapOf("other" to 1)))
    }

    @Test fun pluralOnlyWhenCountIsANumberOtherThanOne() {
        assertEquals("1 Eintrag", s.t("a.item", mapOf("count" to 1)))
        assertEquals("0 Einträge", s.t("a.item", mapOf("count" to 0)))
        assertEquals("2 Einträge", s.t("a.item", mapOf("count" to 2)))
        assertEquals("-1 Eintrag", s.t("a.item", mapOf("count" to -1)))
        assertEquals("{count} Eintrag", s.t("a.item"))
        assertEquals("2 Eintrag", s.t("a.item", mapOf("count" to "2")))
    }

    @Test fun fallsBackToEnglishThenToTheKey() {
        assertEquals("English only", s.t("a.only"))
        assertEquals("missing.key", s.t("missing.key"))
        // a plural form missing in the locale: the locale's singular wins over English plural (the page tries locale candidates first)
        val partial = Strings(mapOf("a.item" to "{count} Eintrag"), en)
        assertEquals("3 Eintrag", partial.t("a.item", mapOf("count" to 3)))
    }

    @Test fun matchesLocalesLikeThePage() {
        assertEquals("en", Strings.match(null))
        assertEquals("en", Strings.match("xx"))
        assertEquals("fr", Strings.match("fr-CA"))
        assertEquals("pt-BR", Strings.match("pt_br"))
        assertEquals("en", Strings.match("pt"))
        assertEquals("de", Strings.match("DE"))
    }

    @Test fun realCatalogsHaveTheSameLookups() {
        val dir = File("src/main/assets/i18n")
        assumeTrue(File(dir, "en.json").exists())
        val real = Strings(Strings.parse(File(dir, "de.json").readText()), Strings.parse(File(dir, "en.json").readText()))
        assertEquals("Directed by Ann, Bob", Strings(Strings.parse(File(dir, "en.json").readText()), emptyMap()).t("mediaPlayerPage.directedByNames", mapOf("names" to "Ann, Bob")))
        assertEquals("directed.nothing", real.t("directed.nothing"))
    }
}
