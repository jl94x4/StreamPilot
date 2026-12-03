package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeUserDataTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private fun exported() = Mem().also {
        it.put(UserDataManifest.exportKey("portal-media-player-settings"), "{}")
        it.put(UserDataManifest.exportKey("plexClient.tmdbApiKey"), "k")
        it.put(UserDataManifest.EXPORT_DONE_KEY, "1")
    }

    @Test fun theSwitchIsOffWhileTheWebViewExists() {
        assertFalse(NativeUserData.NATIVE_ONLY)
        val s = exported()
        assertNull(NativeUserData.onLaunch(s))
        assertNull(s.get(UserDataImporter.IMPORTED_KEY))
    }

    @Test fun aNativeOnlyLaunchImportsOnceAndNotAgain() {
        val s = exported()
        val first = NativeUserData.onLaunch(s, true)!!
        assertTrue(first.ran)
        assertEquals(setOf("portal-media-player-settings", "plexClient.tmdbApiKey"), first.imported.toSet())
        assertEquals("k", s.get(UserDataImporter.nativeKey("plexClient.tmdbApiKey")))
        assertFalse(NativeUserData.onLaunch(s, true)!!.ran)
    }

    @Test fun aDryRunReportsButWritesNothing() {
        val s = exported()
        val before = s.map.toMap()
        val r = NativeUserData.dryRun(s)
        assertTrue(r.ran)
        assertEquals(2, r.imported.size)
        assertEquals(before, s.map)
        assertEquals(2, NativeUserData.toJson(r).getJSONArray("imported").length())
    }
}
