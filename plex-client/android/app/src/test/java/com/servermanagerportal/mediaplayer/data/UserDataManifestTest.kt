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
}
