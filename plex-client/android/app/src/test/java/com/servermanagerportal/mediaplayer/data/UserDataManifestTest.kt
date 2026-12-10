package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UserDataManifestTest {
    @Test fun noKeyIsInTwoLists() {
        val all = UserDataManifest.AUTH + UserDataManifest.MIGRATE + UserDataManifest.REVIEW + UserDataManifest.DROP
        assertEquals(all.size, all.toSet().size)
    }

    @Test fun mirroredAuthKeysAreTheOnesTheStateReads() {
        for (key in listOf(MirroredPlexState.KEY_SERVERS, MirroredPlexState.KEY_SERVER, MirroredPlexState.KEY_CLIENT_ID,
            MirroredPlexState.KEY_SESSION_TOKEN, MirroredPlexState.KEY_OWNER_TOKEN, MirroredPlexState.KEY_AUTH_MODE, MirroredPlexState.KEY_HOME_USER)) {
            assertTrue(key, key in UserDataManifest.AUTH)
        }
    }

    @Test fun classifyAndExportKey() {
        assertEquals("migrate", UserDataManifest.classify("portal-media-player-settings"))
        assertEquals("drop", UserDataManifest.classify("portal-media-player-home-cache-v10"))
        assertEquals("unknown", UserDataManifest.classify("something-new"))
        assertEquals("smp.export.v1.portal-media-player-settings", UserDataManifest.exportKey("portal-media-player-settings"))
    }

    @Test fun nothingIsLeftToReview() {
        assertTrue(UserDataManifest.REVIEW.isEmpty())
        assertEquals("migrate", UserDataManifest.classify("portal-media-player-local-playback"))
        assertEquals("drop", UserDataManifest.classify("smp-ss-place-v1"))
        assertEquals("migrate", UserDataManifest.classify("plexClient.tmdbApiKey"))
        assertEquals("drop", UserDataManifest.classify("smp-app-logs-v1"))
    }

    /** The exporter in the web layer and this manifest must list the same keys (the file is outside the Android module). */
    @Test fun theWebExporterListsTheSameMigrateKeys() {
        val file = listOf("../../client/plex-client/userDataExport.ts", "../../../client/plex-client/userDataExport.ts", "client/plex-client/userDataExport.ts")
            .map { java.io.File(it) }.firstOrNull { it.exists() } ?: return
        val body = file.readText().substringAfter("MIGRATE_KEYS = [").substringBefore("] as const")
        val web = Regex("'([^']+)'").findAll(body).map { it.groupValues[1] }.toList()
        assertEquals(UserDataManifest.MIGRATE, web)
    }

    @Test fun thePosterSizeIsCarriedOver() {
        assertEquals("migrate", UserDataManifest.classify("discoveryGridSize.v2"))
        assertEquals("migrate", UserDataManifest.classify("discoveryGridSize.phone.v3"))
        assertEquals("drop", UserDataManifest.classify("smpNativeScreens"))
    }
}
