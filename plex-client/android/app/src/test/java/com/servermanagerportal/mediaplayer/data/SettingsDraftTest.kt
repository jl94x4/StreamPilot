package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Presses on the schema's rows give the same settings the page's `updateSettings` calls would. */
class SettingsDraftTest {
    private val catalog = File("src/main/assets/i18n/en.json")
    private fun strings(): Strings { val en = Strings.parse(catalog.readText()); return Strings(en, en) }
    private fun label(k: String) = strings().t("mediaPlayerPage.$k")
    private val device get() = PlayerSettingsModel.normalize(JSONObject(SettingsDraftTest::class.java.getResourceAsStream("/fixtures/settings_device_blob.json")!!.bufferedReader().use { it.readText() }))
    private fun schema(settings: JSONObject = device) = SettingsSchema(settings, strings())
    private fun key(rows: JSONArray, kind: String, title: String): String =
        (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.getString("k") == kind && it.getString("t") == title }.getJSONArray("keys").getString(0)
    private fun ready() = assumeTrue("generated i18n catalog missing", catalog.exists())

    @Test fun aToggleFlipsItsSetting() {
        ready()
        val before = device.optBoolean("playerInfoChips")
        val patch = schema().press("playback", key(schema().playback(), "toggle", label("playerInfoChips")))!!
        assertEquals(!before, patch.settings.optBoolean("playerInfoChips"))
    }

    @Test fun aChoiceWritesNumbersAsNumbersAndStringsAsStrings() {
        ready()
        val rows = schema().playback()
        val back = schema().press("playback", key(rows, "choice", label("seekBackSec")), "30")!!
        assertEquals(30, back.settings.getInt("seekBackSec"))
        val q = schema().press("playback", key(rows, "choice", label("defaultQuality")), "720-4")!!
        assertEquals("720-4", q.settings.getString("defaultQualityId"))
    }

    @Test fun skipModesAlsoSetTheirAutoFlag() {
        ready()
        val rows = schema().playback()
        val intro = key(rows, "choice", label("autoSkipIntro"))
        val on = schema().press("playback", intro, "auto")!!
        assertEquals("auto", on.settings.getString("skipIntroMode")); assertTrue(on.settings.getBoolean("autoSkipIntro"))
        assertFalse(schema().press("playback", intro, "manual")!!.settings.getBoolean("autoSkipIntro"))
        val who = schema().press("playback", key(rows, "choice", label("whoIsOnScreen")), "button")!!
        assertTrue(who.settings.getBoolean("whoIsOnScreen")); assertTrue(who.settings.getBoolean("whoIsOnScreenButton"))
        val trailers = schema().press("playback", key(rows, "choice", label("cinemaTrailers")), "3")!!
        assertEquals(3, trailers.settings.getInt("cinemaTrailerCount")); assertTrue(trailers.settings.getBoolean("cinemaTrailers"))
    }

    @Test fun theClockChoiceSetsTwoFlags() {
        ready()
        val k = key(schema().display(), "choice", label("showClock"))
        val plain = schema().press("display", k, "plain")!!
        assertTrue(plain.settings.getBoolean("showClock")); assertFalse(plain.settings.getBoolean("clockBackground"))
        assertFalse(schema().press("display", k, "off")!!.settings.getBoolean("showClock"))
    }

    @Test fun theLastTrailerSourceCannotBeSwitchedOff() {
        ready()
        val s = device.put("homeTrailers", "both").put("homeTrailersSources", JSONArray().put("new"))
        val patch = schema(s).press("home", key(schema(s).home(false), "toggle", label("homeTrailerSource_new")))!!
        assertEquals("new", patch.settings.getJSONArray("homeTrailersSources").getString(0))
        assertEquals(1, patch.settings.getJSONArray("homeTrailersSources").length())
    }

    @Test fun aLibraryMoveAndResetWriteTheOrder() {
        ready()
        val libs = listOf(SettingsSchema.Library("1", "A", "movie", "s", "S"), SettingsSchema.Library("2", "B", "show", "s", "S"), SettingsSchema.Library("3", "C", "movie", "s", "S"))
        val s = schema()
        val rows = s.layout(libs)
        val down = (0 until rows.length()).map { rows.getJSONObject(it) }.first { it.getString("k") == "reorder" && it.getString("t") == "A" }.getJSONArray("keys").getString(1)
        val moved = s.press("layout", down, libraries = libs)!!
        assertEquals(listOf("2", "1", "3"), (0 until 3).map { moved.settings.getJSONArray("libraryNavOrder").getString(it) })
        val s2 = schema(moved.settings)
        val reset = s2.layout(libs).let { r -> (0 until r.length()).map { r.getJSONObject(it) }.first { it.getString("k") == "btn" }.getJSONArray("keys").getString(0) }
        assertEquals(0, s2.press("layout", reset, libraries = libs)!!.settings.getJSONArray("libraryNavOrder").length())
    }

    @Test fun aHeartWritesEveryLibraryAndIsImmediate() {
        ready()
        val libs = listOf(SettingsSchema.Library("1", "A", "movie", "s", "S"), SettingsSchema.Library("2", "B", "show", "s", "S"))
        val s = schema()
        val patch = s.press("layout", key(s.layout(libs), "heart", "A"), libraries = libs)!!
        assertTrue(patch.immediate)
        val picks = patch.settings.getJSONObject("homeLibraries")
        assertEquals(false, picks.getBoolean("s::1")); assertEquals(true, picks.getBoolean("s::2"))
    }

    @Test fun theDraftIsDirtyUntilSavedOrDiscarded() {
        ready()
        val draft = SettingsDraft(device)
        assertFalse(draft.dirty)
        val k = key(schema().playback(), "toggle", label("playerInfoChips"))
        draft.apply(schema(draft.draft).press("playback", k)!!)
        assertTrue(draft.dirty)
        draft.discard(); assertFalse(draft.dirty)
        draft.apply(schema(draft.draft).press("playback", k)!!)
        val written = draft.save(); assertFalse(draft.dirty)
        assertEquals(!device.optBoolean("playerInfoChips"), written.optBoolean("playerInfoChips"))
    }

    @Test fun theHomePosterChoiceKeepsTheDraftDirtyUntilSaved() {
        ready()
        val draft = SettingsDraft(device, savedCwSeasonPoster = false)
        val patch = schema().press("home", key(schema().home(false), "choice", label("continueWatchingPosterChoice")), "season")!!
        draft.apply(patch)
        assertTrue(draft.cwSeasonPoster); assertTrue(draft.dirty)
        draft.save(); assertFalse(draft.dirty); assertTrue(draft.savedCwSeasonPoster)
    }

    @Test fun anUnknownRowHasNoAction() { ready(); assertNull(schema().press("playback", "playback|toggle|nope")) }
    @Test fun everyToggleAndChoiceOnEveryTabHasAnAction() {
        ready()
        // Weather on shows the city, position and unit rows too.
        val settings = JSONObject(device.toString()).put("screensaverWeather", "glass")
        val s = schema(settings)
        val missing = ArrayList<String>()
        for (tab in listOf("home", "layout", "playback", "audio", "titles", "display", "screensaver")) {
            val rows = s.rows(tab, emptyList(), false, java.util.Locale.ENGLISH, SettingsSchema.PerfFlags()) ?: continue
            for (i in 0 until rows.length()) {
                val row = rows.getJSONObject(i)
                if (row.getString("k") != "toggle" && row.getString("k") != "choice") continue
                val k = row.getJSONArray("keys").getString(0)
                if (tab == "display" && k.contains("perf", ignoreCase = true)) continue
                val value = if (row.getString("k") == "choice") s.choices(tab, k, emptyList(), false, SettingsSchema.PerfFlags(), java.util.Locale.ENGLISH).firstOrNull() ?: "" else ""
                if (SettingsSchema(settings, strings()).press(tab, k, value) == null) missing.add(k)
            }
        }
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun aSaveFromAllLibrariesIsNotUndoneByThePageBehindIt() {
        val draft = SettingsDraft(JSONObject())
        draft.savedElsewhere(PlayerSettingsModel.normalize(JSONObject().put("libraryNavOrder", JSONArray().put("2").put("1"))), "libraryNavOrder")
        assertFalse(draft.dirtyPlayer)
        assertEquals("[\"2\",\"1\"]", draft.save().getJSONArray("libraryNavOrder").toString())
    }
}
