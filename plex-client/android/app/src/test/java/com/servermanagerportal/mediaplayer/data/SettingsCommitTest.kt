package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsCommitTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }
    private val export = UserDataManifest.EXPORT_PREFIX

    @Test fun settingsGoUnderTheDataPrefixAndAddressesUnderTheirOwnNames() {
        val m = Mem()
        val done = SettingsCommit.apply(m, linkedMapOf(
            NativeSettings.PLAYER_KEY to "{\"seekBackSec\":30}", NativeSettings.DIRECT_KEY to "{}", PlayerMemory.HERO_CONFIG to "{\"mode\":\"x\"}",
            SettingsSave.KEY_PORTAL to "https://a.example", SettingsSave.KEY_RELAY to "https://r.example", "something.else" to "no"), export)
        assertEquals("{\"seekBackSec\":30}", m.get(export + NativeSettings.PLAYER_KEY))
        assertEquals("{\"mode\":\"x\"}", m.get(export + PlayerMemory.HERO_CONFIG))
        assertEquals("https://a.example", m.get(SettingsSave.KEY_PORTAL))
        assertEquals("https://r.example", m.get(SettingsSave.KEY_RELAY))
        assertNull(m.get("something.else"))
        assertEquals(5, done.size)
    }

    @Test fun aNullRemovesTheKeyAndTheNativeCopyIsNotTouchedBeforeTheFlip() {
        val m = Mem()
        m.put(SettingsSave.KEY_PORTAL, "https://old.example")
        m.put(UserDataImporter.NATIVE_PREFIX + NativeSettings.PLAYER_KEY, "{\"kept\":1}")
        SettingsCommit.apply(m, mapOf(SettingsSave.KEY_PORTAL to null, NativeSettings.PLAYER_KEY to "{}"), export)
        assertNull(m.get(SettingsSave.KEY_PORTAL))
        assertEquals("{\"kept\":1}", m.get(UserDataImporter.NATIVE_PREFIX + NativeSettings.PLAYER_KEY))
    }
}
