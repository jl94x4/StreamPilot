package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlayerSettingsStoreTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val key = UserDataImporter.NATIVE_PREFIX + NativeSettings.PLAYER_KEY

    @Test fun nothingStoredGivesTheDefaultsAndWritesNothing() {
        val m = Mem()
        assertNull(PlayerSettingsStore(m).read().let { m.get(key) })
        assertEquals(PlayerSettingsModel.defaults().toString(), PlayerSettingsStore(m).read().toString())
    }

    @Test fun writingNormalisesAndNotifies() {
        val m = Mem(); var events = 0
        val s = PlayerSettingsStore(m) { events++ }
        s.write(JSONObject().put("accentColor", "nonsense").put("seekBackSec", "30").put("showClock", false))
        val back = JSONObject(m.get(key)!!)
        assertEquals(PlayerSettingsModel.defaults().get("accentColor"), back.get("accentColor"))
        assertEquals(false, back.getBoolean("showClock"))
        assertEquals(1, events)
    }

    @Test fun updateKeepsTheOtherSettings() {
        val m = Mem(); val s = PlayerSettingsStore(m)
        s.write(JSONObject().put("accentColor", "blue").put("posterCorners", "square"))
        val r = s.update(JSONObject().put("posterCorners", "rounded"))
        assertEquals("blue", r.getString("accentColor"))
        assertEquals(PlayerSettingsModel.normalize(JSONObject().put("posterCorners", "rounded")).get("posterCorners"), r.get("posterCorners"))
    }

    @Test fun anOldContinueWatchingVersionIsSavedBackOnce() {
        val m = Mem()
        m.put(key, """{"continueWatchingSort":"title","continueWatchingSortVersion":1,"accentColor":"blue"}""")
        val r = PlayerSettingsStore(m).read()
        assertEquals("plex", r.getString("continueWatchingSort"))
        assertEquals(2, JSONObject(m.get(key)!!).getInt("continueWatchingSortVersion"))
    }

    @Test fun aCurrentCopyIsLeftAlone() {
        val m = Mem()
        val text = """{"continueWatchingSort":"title","continueWatchingSortVersion":2}"""
        m.put(key, text)
        assertEquals("title", PlayerSettingsStore(m).read().getString("continueWatchingSort"))
        assertEquals(text, m.get(key))
    }

    @Test fun unreadableStoredTextGivesTheDefaults() {
        val m = Mem(); m.put(key, "{oops")
        assertEquals(PlayerSettingsModel.defaults().toString(), PlayerSettingsStore(m).read().toString())
    }
}
