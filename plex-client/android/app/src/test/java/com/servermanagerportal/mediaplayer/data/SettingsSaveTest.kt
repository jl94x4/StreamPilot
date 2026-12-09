package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSaveTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }
    private val p = UserDataImporter.NATIVE_PREFIX

    private fun patchOf(draft: SettingsDraft, f: (JSONObject) -> Unit) =
        SettingsSchema.Patch(JSONObject(draft.draft.toString()).also(f), null, null)

    @Test fun saveWritesTheDraftToBothStoresAndLeavesTheHeroAloneWhenThePosterIsUnchanged() {
        val m = Mem()
        val d = SettingsDraft(PlayerSettingsModel.defaults())
        d.apply(patchOf(d) { it.put("seekBackSec", 30) })
        val out = SettingsSave(m).save(d)
        assertEquals(30, out.getInt("seekBackSec"))
        assertEquals(30, JSONObject(m.get(p + NativeSettings.PLAYER_KEY)!!).getInt("seekBackSec"))
        assertEquals(30, JSONObject(m.get(p + NativeSettings.DIRECT_KEY)!!).getInt("seekBackSec"))
        assertNull(m.get(p + PlayerMemory.HERO_CONFIG))
        assertFalse(d.dirty)
    }

    @Test fun aChangedPosterChoiceWritesTheHeroConfigKeepingItsMode() {
        val m = Mem()
        m.put(p + PlayerMemory.HERO_CONFIG, """{"mode":"continue_watching","seasonalInWindowOnly":true}""")
        val d = SettingsDraft(PlayerSettingsModel.defaults(), false)
        d.apply(SettingsSchema.Patch(JSONObject(d.draft.toString()), true, null))
        SettingsSave(m).save(d)
        val hero = JSONObject(m.get(p + PlayerMemory.HERO_CONFIG)!!)
        assertEquals("continue_watching", hero.getString("mode"))
        assertTrue(hero.getBoolean("seasonalInWindowOnly"))
        assertTrue(hero.getBoolean("continueWatchingSeasonPoster"))
    }

    @Test fun saveNowWritesWholeNormalisedSettings() {
        val m = Mem()
        SettingsSave(m).saveNow(PlayerSettingsModel.defaults().put("seekBackSec", 15))
        assertEquals(15, JSONObject(m.get(p + NativeSettings.DIRECT_KEY)!!).getInt("seekBackSec"))
    }
}
