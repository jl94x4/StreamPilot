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
            if (row.getString("k") !in setOf("eyebrow", "title", "hint", "tabs")) on = true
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
        assertEquals(listOf("choice", "input", "p", "choice", "toggle", "choice"), kinds.takeLast(6))
        assertEquals("Glass card", rows.getJSONObject(rows.length() - 6).getString("v"))
        assertEquals("screensaver|input|City", rows.getJSONObject(rows.length() - 5).getJSONArray("keys").getString(0))
    }

    @Test fun anUnknownValueShowsTheFirstOption() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val rows = SettingsSchema(PlayerSettingsModel.defaults().put("screensaverDim", "bogus"), strings()).screensaver()
        val dim = (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.optString("t") == "Shading" }
        assertEquals("Light", dim.getString("v"))
    }

    private fun device() = PlayerSettingsModel.normalize(JSONObject(SettingsSchemaTest::class.java.getResourceAsStream("/fixtures/settings_device_blob.json")!!.bufferedReader().use { it.readText() }))

    private fun same(tab: String, actual: JSONArray) = assertNull("$tab: " + Fixture.same(recorded(tab), actual), Fixture.same(recorded(tab), actual))

    /** Rows added after the page's scan was recorded. */
    private fun withoutNewRows(rows: JSONArray): JSONArray {
        val out = JSONArray()
        for (i in 0 until rows.length()) if (rows.getJSONObject(i).optString("t") !in setOf("Ratings & reviews", "Discussions", "Plex-style row changes", "Continue Watching layout", "Version to play", "Theme music volume", "OK shows the controls first", "Up next button", "This is how your subtitles will look.", "Library grid", "Browse titles")) out.put(rows.getJSONObject(i))
        return out
    }

    @Test fun everyPureSettingTabIsTheRecordedScanOfTheSameDevice() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val schema = SettingsSchema(device(), strings())
        same("screensaver", schema.screensaver())
        same("home", withoutNewRows(schema.home(cwSeasonPoster = false)))
        same("playback", withoutNewRows(schema.playback()))
        same("audio", withoutNewRows(schema.audio()))
        same("titles", withoutNewRows(schema.titles()))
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

    /** Native shows Library pages above the order lists; the recorded web page had it after them. Moves the block back to compare. */
    private fun libraryPagesBackInWebOrder(rows: JSONArray): JSONArray {
        val list = (0 until rows.length()).map { rows.getJSONObject(it) }
        fun isHeading(i: Int) = list[i].getString("k") == "h"
        val from = list.indexOfFirst { it.getString("k") == "h" && it.optString("t").equals("Library pages", true) }
        if (from < 0) return rows
        var to = from + 1
        while (to < list.size && !isHeading(to)) to++
        val block = list.subList(from, to).toList()
        val rest = list.filterIndexed { i, _ -> i < from || i >= to }
        // the web page had Library pages right after the Home row order list
        val homeRows = rest.indexOfFirst { it.getString("k") == "h" && it.optString("t").contains("Home row order", true) }
        var at = homeRows + 1
        while (at < rest.size && rest[at].getString("k") != "h") at++
        val out = JSONArray()
        (rest.subList(0, at) + block + rest.subList(at, rest.size)).forEach { out.put(it) }
        return out
    }

    @Test fun theMenuAndLibrariesTabIsTheRecordedScan() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        same("layout", withoutNewRows(libraryPagesBackInWebOrder(SettingsSchema(device(), strings()).layout(recordedLibraries()))))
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

    private fun titles(rows: JSONArray, kind: String) = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { it.getString("k") == kind }.map { it.getString("t") }

    @Test fun oneLibraryHasNoSearchSectionAndOneServerNoServerHeading() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val s = strings()
        val rows = SettingsSchema(device(), s).layout(listOf(SettingsSchema.Library("srv::1", "Films", "movie", "srv", "Home")))
        val headings = titles(rows, "h")
        assertEquals(false, headings.contains(s.t("mediaPlayerPage.settingsSectionSearchLibraries")))
        assertEquals(listOf("Films"), titles(rows, "heart"))
        // with one server the hearts have no server heading: the last heading is the "Libraries to show" one
        assertEquals(s.t("mediaPlayerPage.homeLibraries"), headings.last())
    }

    @Test fun noLibrariesShowsTheEmptyLineAndNoOrderList() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val s = strings()
        val rows = SettingsSchema(device(), s).layout(emptyList())
        assertEquals(0, titles(rows, "heart").size)
        assertEquals(s.t("mediaPlayerPage.homeLibrariesEmpty"), titles(rows, "p").last())
    }

    /** The date-format picker's examples in every shipped language against `toLocaleDateString` as the page computes them (recorded from Node's ICU, which Chromium shares). */
    @Test fun dateExamplesMatchThePagesAcrossLanguages() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val expected = JSONObject(SettingsSchemaTest::class.java.getResourceAsStream("/fixtures/date_examples.json")!!.bufferedReader().use { it.readText() })
        val bad = ArrayList<String>()
        for (lang in expected.keys()) {
            val formats = expected.getJSONObject(lang)
            for (format in formats.keys()) {
                val rows = SettingsSchema(device().put("dateFormat", format), strings()).display(java.util.Locale.forLanguageTag(lang))
                val shown = (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.optString("t") == strings().t("mediaPlayerPage.dateFormat") }.getString("v")
                // ICU adds a no-break space before some suffixes; compare with all spaces folded
                fun fold(x: String) = x.map { if (it.isWhitespace() || it.code == 0xA0 || it.code == 0x202F) ' ' else it }.joinToString("").trim()
                if (fold(shown) != fold(formats.getString(format))) bad.add("$lang/$format: native='$shown' page='${formats.getString(format)}'")
            }
        }
        assertEquals(bad.joinToString("\n"), 0, bad.size)
    }

    private fun accountInfo(portal: String = "", saved: Boolean = false, error: String = "", servers: Int = 2) = SettingsSchema.AccountInfo(
        showAutoSignIn = true, autoSignIn = true, servers = listOf("SubZero", "BKFTV").take(servers).map { SettingsSchema.Server(it, it, true) },
        showPortal = true, portalUrl = portal, portalSaved = saved, portalError = error, joinAvailable = true)

    @Test fun theAccountTabIsTheRecordedScan() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val all = JSONObject(SettingsSchemaTest::class.java.getResourceAsStream("/fixtures/settings_account_rows.json")!!.bufferedReader().use { it.readText() }).getJSONArray("rows")
        val body = JSONArray()
        var on = false
        for (i in 0 until all.length()) {
            val row = all.getJSONObject(i)
            if (row.getString("k") == "save") break
            if (on) body.put(row)
            if (row.getString("k") == "tabs") on = true
        }
        assertNull(Fixture.same(body, SettingsSchema(device(), strings()).account(accountInfo())))
    }

    @Test fun accountBranchesFollowThePageState() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val s = strings()
        val one = SettingsSchema(device(), s).account(accountInfo(servers = 1))
        assertEquals(false, titles(one, "h").contains(s.t("mediaPlayerPage.plexServers")))
        val typed = SettingsSchema(device(), s).account(accountInfo(portal = "https://p.example", saved = true))
        assertEquals(s.t("mediaPlayerPage.settingsPortalUrlClear"), titles(typed, "btn").first())
        assertEquals(true, titles(typed, "p").contains(s.t("mediaPlayerPage.settingsPortalUrlSaved")))
        val bad = SettingsSchema(device(), s).account(accountInfo(portal = "x", error = "Enter a full address"))
        assertEquals(true, (0 until bad.length()).map { bad.getJSONObject(it) }.any { it.getString("k") == "p" && it.getBoolean("err") })
    }

    private fun keyOf(rows: JSONArray, kind: String, title: String): String =
        (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.getString("k") == kind && it.optString("t") == title }.getJSONArray("keys").getString(0)

    @Test fun accountPressesDoWhatThePageDoes() {
        assumeTrue("generated i18n catalog missing", catalog.exists())
        val s = strings()
        val schema = SettingsSchema(device(), s)
        val info = accountInfo(portal = "https://p.example", saved = true)
        val rows = schema.account(info)
        assertEquals(false, schema.accountPress(info, keyOf(rows, "toggle", s.t("mediaPlayerPage.homeAutoSignIn")))!!.autoSignIn)
        assertEquals(listOf("BKFTV"), schema.accountPress(info, keyOf(rows, "toggle", "SubZero"))!!.serverIds)
        assertEquals(true, schema.accountPress(info, keyOf(rows, "btn", s.t("mediaPlayerPage.settingsPortalUrlClear")))!!.clearPortal)
        assertEquals("/media-player/watch-together/join", schema.accountPress(info, keyOf(rows, "btn", s.t("mediaPlayerPage.settingsWatchTogetherJoin")))!!.navigate)
        // the last enabled server cannot be switched off
        val lone = SettingsSchema.AccountInfo(true, true, listOf(SettingsSchema.Server("a", "A", true), SettingsSchema.Server("b", "B", false)), false, "", false, "", false)
        val loneRows = schema.account(lone)
        val e = schema.accountPress(lone, keyOf(loneRows, "toggle", "A"))!!
        assertNull(e.serverIds); assertNull(e.autoSignIn)
        assertEquals(listOf("a", "b"), schema.accountPress(lone, keyOf(loneRows, "toggle", "B"))!!.serverIds)
    }
}
