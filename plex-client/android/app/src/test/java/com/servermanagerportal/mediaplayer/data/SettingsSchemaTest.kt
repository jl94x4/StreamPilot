package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** The Screensaver tab's rows against what the web scan (NativeSettingsBridge) sent for the same settings on the TV emulator. */
class SettingsSchemaTest {
    private val catalog = File("src/main/assets/i18n/en.json")
    private fun strings(): Strings { val en = Strings.parse(catalog.readText()); return Strings(en, en) }

    /** The recorded payload without the page's own rows: from the first heading to the row before Save / Discard. */
    private fun recorded(tab: String = "screensaver"): JSONArray {
        val all = JSONObject(SettingsSchemaTest::class.java.getResourceAsStream("/fixtures/settings_${tab}_rows.json")!!.bufferedReader().use { it.readText() }).getJSONArray("rows")
        val out = JSONArray()
        var on = false
        for (i in 0 until all.length()) {
            val row = all.getJSONObject(i)
            if (row.getString("k") == "save") break
            if (row.getString("k") == "h") on = true
            if (on) out.put(row)
        }
        return out
    }

    @Test fun theDefaultScreensaverTabIsTheRecordedScan() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val actual = SettingsSchema(PlayerSettingsModel.defaults().put("screensaverDelayMin", 2).put("screensaverSlideSec", 14), strings()).screensaver()
        // the recorded device had the defaults except the picture source line, which is the default too
        assertNull(Fixture.same(recorded(), actual))
    }

    @Test fun weatherOnAddsTheCityHintPositionAndUnitRows() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val rows = SettingsSchema(PlayerSettingsModel.defaults().put("screensaverWeather", "glass"), strings()).screensaver()
        val kinds = (0 until rows.length()).map { rows.getJSONObject(it).getString("k") }
        assertEquals(listOf("choice", "input", "p", "choice", "choice"), kinds.takeLast(5))
        assertEquals("Glass card", rows.getJSONObject(rows.length() - 5).getString("v"))
        assertEquals("screensaver|input|City", rows.getJSONObject(rows.length() - 4).getJSONArray("keys").getString(0))
    }

    @Test fun anUnknownValueShowsTheFirstOption() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val rows = SettingsSchema(PlayerSettingsModel.defaults().put("screensaverDim", "bogus"), strings()).screensaver()
        val dim = (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.optString("t") == "Shading" }
        assertEquals("Light", dim.getString("v"))
    }

    private fun device() = PlayerSettingsModel.normalize(JSONObject(SettingsSchemaTest::class.java.getResourceAsStream("/fixtures/settings_device_blob.json")!!.bufferedReader().use { it.readText() }))

    private fun same(tab: String, actual: JSONArray) = assertNull("$tab: " + Fixture.same(recorded(tab), actual), Fixture.same(recorded(tab), actual))

    @Test fun everyPureSettingTabIsTheRecordedScanOfTheSameDevice() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val schema = SettingsSchema(device(), strings())
        same("screensaver", schema.screensaver())
        same("home", schema.home(cwSeasonPoster = false))
        same("playback", schema.playback())
        same("audio", schema.audio())
        same("titles", schema.titles())
        same("display", schema.display())
    }

    /** The libraries behind the recorded Menu & libraries tab, read back off its heart rows (titles, type labels, server groups). */
    private fun recordedLibraries(): List<SettingsSchema.Library> {
        val rows = JSONObject(SettingsSchemaTest::class.java.getResourceAsStream("/fixtures/settings_layout_rows.json")!!.bufferedReader().use { it.readText() }).getJSONArray("rows")
        val out = ArrayList<SettingsSchema.Library>()
        var seenLibrariesToShow = false
        var server = ""
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val k = row.getString("k")
            if (k == "h" && row.getString("t") == "Libraries to show") seenLibrariesToShow = true
            else if (seenLibrariesToShow && k == "h") server = row.getString("t")
            else if (seenLibrariesToShow && k == "heart") out.add(SettingsSchema.Library("${out.size + 1}", row.getString("t"),
                when (row.getString("d")) { "Movies" -> "movie"; "TV shows" -> "show"; else -> "artist" }, "srv-$server", server))
        }
        return out
    }

    @Test fun theMenuAndLibrariesTabIsTheRecordedScan() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        same("layout", SettingsSchema(device(), strings()).layout(recordedLibraries()))
    }

    @Test fun aSavedLibraryOrderMovesOnlyTheOrderListAndAddsReset() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val libs = recordedLibraries()
        val third = libs[2].title
        val rows = SettingsSchema(device().put("libraryNavOrder", JSONArray().put("3")), strings()).layout(libs)
        val all = (0 until rows.length()).map { rows.getJSONObject(it) }
        val reorders = all.filter { it.getString("k") == "reorder" }
        assertEquals(third, reorders.first().getString("t"))
        assertEquals(true, all.any { it.getString("k") == "btn" })
        val search = all.filter { it.getString("k") == "toggle" && it.getString("t").contains(" · ") }.map { it.getString("t") }
        assertEquals(libs[0].title + " · " + libs[0].serverName, search.first())
    }
}
