package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserDataImporterTest {
    private class Mem(vararg pairs: Pair<String, String>) : KeyValueWriter {
        val map = linkedMapOf(*pairs)
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val settings = "portal-media-player-settings"
    private val finished = "portal-media-player-finished"

    @Test fun waitsUntilTheExporterHasFinishedAPass() {
        val s = Mem(UserDataManifest.exportKey(settings) to "{}")
        val r = UserDataImporter(s).run()
        assertFalse(r.ran)
        assertNull(s.get(UserDataImporter.IMPORTED_KEY))
        assertNull(s.get(UserDataImporter.nativeKey(settings)))
    }

    @Test fun copiesEveryExportedKeyOnceAndMarksItDone() {
        val s = Mem(UserDataManifest.EXPORT_DONE_KEY to "1", UserDataManifest.exportKey(settings) to """{"accentColor":"teal"}""", UserDataManifest.exportKey(finished) to "[1]")
        val r = UserDataImporter(s).run { 42 }
        assertTrue(r.ran)
        assertEquals(listOf(settings, finished), r.imported.sortedBy { UserDataManifest.MIGRATE.indexOf(it) })
        assertEquals("""{"accentColor":"teal"}""", s.get(UserDataImporter.nativeKey(settings)))
        assertEquals("42", s.get(UserDataImporter.IMPORTED_KEY))
        // A later export does not overwrite the native copy: the import is once.
        s.put(UserDataManifest.exportKey(settings), """{"accentColor":"red"}""")
        assertFalse(UserDataImporter(s).run().ran)
        assertEquals("""{"accentColor":"teal"}""", s.get(UserDataImporter.nativeKey(settings)))
    }

    @Test fun aNativeValueAlreadyThereWins() {
        val s = Mem(UserDataManifest.EXPORT_DONE_KEY to "1", UserDataManifest.exportKey(settings) to "old", UserDataImporter.nativeKey(settings) to "new")
        val r = UserDataImporter(s).run()
        assertEquals(listOf(settings), r.kept)
        assertEquals("new", s.get(UserDataImporter.nativeKey(settings)))
    }

    @Test fun keysThatWereNeverExportedAreSkipped() {
        val s = Mem(UserDataManifest.EXPORT_DONE_KEY to "1")
        val r = UserDataImporter(s).run()
        assertTrue(r.ran)
        assertTrue(r.imported.isEmpty())
    }
}
