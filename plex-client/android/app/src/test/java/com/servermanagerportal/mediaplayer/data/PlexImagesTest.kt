package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlexImagesTest {
    private val server = PlexServer("s1", "Home", "http://192.168.1.5:32400/", "tok en")

    @Test fun libraryPathStripsHostQueryAndHash() {
        assertEquals("/library/metadata/5/thumb/9", PlexImages.libraryImagePath("http://127.0.0.1:32400/library/metadata/5/thumb/9?x=1#f"))
        assertEquals("/hubs/x", PlexImages.libraryImagePath("/hubs/x"))
        assertEquals("", PlexImages.libraryImagePath("https://cdn.example.com/a.jpg"))
        assertEquals("", PlexImages.libraryImagePath(null))
    }

    @Test fun transcodeUrlMatchesJsOutput() {
        // Produced by the JS imageUrl() for the same inputs.
        assertEquals(
            "http://192.168.1.5:32400/photo/:/transcode?width=300&height=450&minSize=1&upscale=0&quality=90" +
                "&url=%2Flibrary%2Fmetadata%2F5%2Fthumb%2F9&X-Plex-Token=tok+en",
            PlexImages.imageUrl(server, "/library/metadata/5/thumb/9", 300, 450),
        )
    }

    @Test fun noCropAndOriginal() {
        assertEquals(
            "http://192.168.1.5:32400/photo/:/transcode?width=1&height=2&upscale=0&quality=70&url=%2Fa%2Fb&X-Plex-Token=tok+en",
            PlexImages.imageUrl(server, "a/b", 1, 2, crop = false, quality = 70),
        )
        assertEquals(
            "http://192.168.1.5:32400/library/metadata/5/art?X-Plex-Token=tok+en",
            PlexImages.imageUrl(server, "http://x:1/library/metadata/5/art", 1, 1, original = true),
        )
    }

    @Test fun remoteCdnKeptAndNullsPropagate() {
        assertEquals("https://images.plex.tv/a.png", PlexImages.imageUrl(server, "https://images.plex.tv/a.png", 1, 1))
        assertNull(PlexImages.imageUrl(null, "/library/x", 1, 1))
        assertNull(PlexImages.imageUrl(server, "  ", 1, 1))
    }
}
