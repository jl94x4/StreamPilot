package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class ScreenStringsTest {
    @Test fun fixedLinesKeysAndPlaceholdersMatchThePages() {
        val en = mapOf("mediaPlayerPage.downloadProgress" to "{percent}% done")
        val s = Strings(en, en)
        assertEquals("ABC123", ScreenStrings.watchTogether(s)["codeHint"])
        assertEquals("Make Home", ScreenStrings.firstRun(s)["headline1"])
        assertEquals(14, ScreenStrings.firstRun(s).size)
        assertEquals(12, ScreenStrings.watchTogether(s).size)
        assertEquals(8, ScreenStrings.liveTv(s).size)
        assertEquals(9, ScreenStrings.downloads(s).size)
        assertEquals("{percent}% done", ScreenStrings.downloads(s)["downloadProgress"])
    }

    @Test fun realCatalogHasEveryKey() {
        val dir = File("src/main/assets/i18n")
        assumeTrue(File(dir, "en.json").exists())
        val e = Strings.parse(File(dir, "en.json").readText())
        val s = Strings(e, e)
        val all = ScreenStrings.firstRun(s) + ScreenStrings.watchTogether(s) + ScreenStrings.liveTv(s) + ScreenStrings.downloads(s)
        for ((k, v) in all) assertFalse("missing $k", v.startsWith("mediaPlayerPage."))
    }
}
