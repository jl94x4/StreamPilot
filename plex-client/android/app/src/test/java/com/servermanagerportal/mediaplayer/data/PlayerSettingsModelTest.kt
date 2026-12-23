package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlayerSettingsModelTest {
    private val recording = JSONObject(PlayerSettingsModelTest::class.java.getResourceAsStream("/fixtures/settings.json")!!.bufferedReader().use { it.readText() })

    @Test fun defaultsMatchTheJs() {
        assertNull(Fixture.same(recording.getJSONObject("defaults"), PlayerSettingsModel.defaults(), skip = CHANGED, ignoreNew = true))
    }

    /** Defaults the native app changed on purpose after the JS client was recorded; checked on their own below. */
    private val CHANGED = setOf("hiddenNavItems", "showEpisodeFilePills", "appFont")

    @Test fun theDefaultsChangedOnPurposeAre() {
        val d = PlayerSettingsModel.defaults()
        assertEquals("picks", d.getJSONArray("hiddenNavItems").join(",").replace("\"", ""))
        assertEquals(false, d.getBoolean("showEpisodeFilePills"))
        assertEquals("inter", d.getString("appFont"))
    }

    @Test fun everyRecordedCaseNormalisesTheSame() {
        val cases = recording.getJSONObject("cases")
        val names = cases.keys().asSequence().toList()
        assertTrue(names.size >= 30)
        for (name in names) {
            val case = cases.getJSONObject(name)
            val raw = case.opt("raw").let { if (it is JSONObject && it != JSONObject.NULL) it else null }
            val diff = Fixture.same(case.getJSONObject("normalized"), PlayerSettingsModel.normalize(raw), skip = CHANGED, ignoreNew = true)
            assertNull("$name: $diff", diff)
        }
    }

    @Test fun normalisingTwiceChangesNothing() {
        val once = PlayerSettingsModel.normalize(recording.getJSONObject("cases").getJSONObject("sparse_user").getJSONObject("raw"))
        assertNull(Fixture.same(once, PlayerSettingsModel.normalize(once)))
    }

    private fun store(vararg pairs: Pair<String, String>) = KeyValueStore { k -> pairs.toMap()[k] }
    private fun exported(key: String) = UserDataManifest.exportKey(key)

    @Test fun nothingExportedReadsAsDefaultsAndNotExported() {
        val s = exportSettings(store())
        assertFalse(s.exported())
        assertNull(Fixture.same(PlayerSettingsModel.defaults(), s.player()))
    }

    @Test fun exportedPlayerSettingsAreNormalised() {
        val s = exportSettings(store(UserDataManifest.EXPORT_DONE_KEY to "1", exported("portal-media-player-settings") to """{"accentColor":"teal","focusRingWidth":"nope","hiddenNavItems":["search"]}"""))
        assertTrue(s.exported())
        val p = s.player()
        assertEquals("teal", p.getString("accentColor"))
        assertEquals("normal", p.getString("focusRingWidth"))
        assertEquals("search", p.getJSONArray("hiddenNavItems").getString(0))
    }

    @Test fun unreadableBlobFallsBackToDefaults() {
        val s = exportSettings(store(exported("portal-media-player-settings") to "{not json"))
        assertNull(Fixture.same(PlayerSettingsModel.defaults(), s.player()))
    }

    @Test fun playSettingsTakeBurnAndBoostFromThePlayerSettings() {
        val s = exportSettings(store(
            exported("portal-media-player-settings") to """{"burnSubtitles":"always","audioBoost":300,"extra":1}""",
            exported("plexClient.directSettings") to """{"defaultQualityId":"720-4","audioLanguage":"fr"}""",
        ))
        val m = s.forPlay()
        assertEquals("720-4", m.getString("defaultQualityId"))
        assertEquals("fr", m.getString("audioLanguage"))
        // Burn-in and boost come from the player settings, as the JS /play reads them.
        assertEquals("always", m.getString("burnSubtitles"))
        assertEquals(300, m.getInt("audioBoost"))
        assertFalse(m.has("extra"))
    }

    @Test fun exporterKeysMatchTheManifest() {
        val ts = listOf("client/plex-client/userDataExport.ts", "../../../client/plex-client/userDataExport.ts", "../../../../client/plex-client/userDataExport.ts")
            .map { File(it) }.first { it.exists() }.readText()
        val block = ts.substringAfter("MIGRATE_KEYS = [").substringBefore("] as const")
        val keys = Regex("'([^']+)'").findAll(block).map { it.groupValues[1] }.toList()
        assertEquals(UserDataManifest.MIGRATE, keys)
    }

    @Test
    fun rowChangesSavedOffBeforeTheyWereTheDefaultComeOnOnce() {
        val old = PlayerSettingsModel.normalize(JSONObject().put("plexHomeTransition", false))
        assertEquals(true, old.getBoolean("plexHomeTransition"))
        val turnedOff = PlayerSettingsModel.normalize(old.put("plexHomeTransition", false))
        assertEquals(false, PlayerSettingsModel.normalize(turnedOff).getBoolean("plexHomeTransition"))
    }
}

/** The tests below cover the reader of the WebView's exported copy (the app itself now reads the native copy). */
private fun exportSettings(store: KeyValueStore) = NativeSettings(store, UserDataManifest.EXPORT_PREFIX)
