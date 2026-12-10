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

    @Test fun theSwitchIsOnInTheBuildWithoutAWebView() {
        assertTrue(NativeUserData.NATIVE_ONLY)
        val s = exported()
        assertTrue(NativeUserData.onLaunch(s)!!.ran)
        assertEquals(UserDataImporter.NATIVE_PREFIX, NativeUserData.dataPrefix())
        assertNull(NativeUserData.onLaunch(Mem(), false))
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
    @Test fun aNativeOnlyBuildReadsTheImportedCopyNotTheExport() {
        assertEquals(UserDataManifest.EXPORT_PREFIX, NativeUserData.dataPrefix(false))
        assertEquals(UserDataImporter.NATIVE_PREFIX, NativeUserData.dataPrefix(true))
        val s = Mem()
        s.put(UserDataManifest.exportKey("discoveryGridSize.v2"), "7")
        s.put(UserDataManifest.EXPORT_DONE_KEY, "1")
        val fromExport = NativeSettings(s, NativeUserData.dataPrefix(false))
        val fromNative = NativeSettings(s, NativeUserData.dataPrefix(true))
        assertEquals(7.0, fromExport.posterSize(), 0.0)
        assertTrue(fromExport.exported())
        // Before the import the native copy is empty: the default, and not "exported" yet.
        assertEquals(NativeSettings.DEFAULT_POSTER_SIZE, fromNative.posterSize(), 0.0)
        assertFalse(fromNative.exported())
        NativeUserData.onLaunch(s, true)
        assertEquals(7.0, fromNative.posterSize(), 0.0)
        assertTrue(fromNative.exported())
        // A native change wins over the stale export copy.
        s.put(UserDataImporter.nativeKey("discoveryGridSize.v2"), "11")
        assertEquals(11.0, fromNative.posterSize(), 0.0)
        assertEquals(7.0, fromExport.posterSize(), 0.0)
    }
}
