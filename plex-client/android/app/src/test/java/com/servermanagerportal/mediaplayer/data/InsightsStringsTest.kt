package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class InsightsStringsTest {
    @Test fun keyListsAreTheWebPagesAndPlaceholdersStayForTheScreenToFill() {
        assertEquals(57, InsightsStrings.PAGE_KEYS.size)
        assertEquals(81, InsightsStrings.DETAIL_KEYS.size)
        val en = mapOf("mediaPlayerPage.insightsFactDays" to "{days} days", "mediaPlayerPage.insightsDetOfTotal" to "{count} of {finished}")
        val s = Strings(en, en)
        assertEquals("{days} days", InsightsStrings.forPage(s)["insightsFactDays"])
        assertEquals("{count} of {finished}", InsightsStrings.forDetail(s)["insightsDetOfTotal"])
    }

    @Test fun realCatalogHasEveryKey() {
        val dir = File("src/main/assets/i18n")
        assumeTrue(File(dir, "en.json").exists())
        val e = Strings.parse(File(dir, "en.json").readText())
        val s = Strings(e, e)
        for ((k, v) in InsightsStrings.forPage(s) + InsightsStrings.forDetail(s)) assertFalse("missing $k", v.startsWith("mediaPlayerPage."))
    }
}
