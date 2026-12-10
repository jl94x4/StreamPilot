package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectSettingsStoreTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val key = UserDataImporter.NATIVE_PREFIX + NativeSettings.DIRECT_KEY

    @Test fun nothingStoredIsTheDefaults() {
        val m = Mem()
        assertEquals(PlayerSettingsModel.defaults().toString(), DirectSettingsStore(m).read().toString())
        assertNull(m.get(key))
    }

    @Test fun anUpdateKeepsEarlierChangesAndStoresTheWholeResult() {
        val m = Mem(); val s = DirectSettingsStore(m)
        s.update(JSONObject().put("defaultQualityId", "720-4"))
        val next = s.update(JSONObject().put("subtitleMode", "always").put("somethingNew", 5))
        assertEquals("720-4", next.getString("defaultQualityId"))
        assertEquals("always", next.getString("subtitleMode"))
        assertEquals(5, next.getInt("somethingNew"))
        assertEquals(next.toString(), JSONObject(m.get(key)!!).let { stored -> DirectSettingsStore(m).read().toString() })
        assertEquals(true, JSONObject(m.get(key)!!).has("accentColor"))
    }

    @Test fun valuesAreNotNormalisedOnTheWay() {
        val s = DirectSettingsStore(Mem())
        assertEquals("nonsense", s.update(JSONObject().put("accentColor", "nonsense")).getString("accentColor"))
    }

    @Test fun aNullBodyJustStoresTheCurrentSettings() {
        val m = Mem()
        assertEquals(PlayerSettingsModel.defaults().toString(), DirectSettingsStore(m).update(null).toString())
    }

    @Test fun unreadableStoredTextGivesTheDefaults() {
        val m = Mem(); m.put(key, "[oops")
        assertEquals(PlayerSettingsModel.defaults().toString(), DirectSettingsStore(m).read().toString())
    }

    @Test fun agreesWithWhatTheRouterReadsFromTheSameKey() {
        val m = Mem()
        DirectSettingsStore(m, "x.").update(JSONObject().put("defaultQualityId", "1080-8"))
        m.put(UserDataManifest.exportKey(NativeSettings.DIRECT_KEY), m.get("x." + NativeSettings.DIRECT_KEY)!!)
        assertEquals("1080-8", exportSettings(m).direct().getString("defaultQualityId"))
    }
}

/** The tests below cover the reader of the WebView's exported copy (the app itself now reads the native copy). */
private fun exportSettings(store: KeyValueStore) = NativeSettings(store, UserDataManifest.EXPORT_PREFIX)
