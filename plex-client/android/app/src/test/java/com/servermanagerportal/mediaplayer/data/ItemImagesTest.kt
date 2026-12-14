package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ItemImagesTest {
    private val art = "https://192-168-1-5.abc.plex.direct:32400/photo/:/transcode?width=1920&height=1080&minSize=1&upscale=0&quality=90&url=%2Flibrary%2Fmetadata%2F1%2Fart%2F9&X-Plex-Token=T"
    private val tv = ItemImages.Device(true, false, false, 1920.0, 4.0, false)

    @Test fun resizeKeepsOrderAndSetsQuality() {
        assertEquals(
            "https://192-168-1-5.abc.plex.direct:32400/photo/:/transcode?width=300&height=450&minSize=1&upscale=0&quality=90&url=%2Flibrary%2Fmetadata%2F1%2Fart%2F9&X-Plex-Token=T",
            ItemImages.resize(art, 300, 450, 90),
        )
        assertEquals("/library/x", ItemImages.resize("/library/x", 1, 1, 1))
    }

    @Test fun backdropTiers() {
        assertEquals(ItemImages.resize(art, 1920, 1080, 95), ItemImages.backdrop(art, tv))
        assertEquals(ItemImages.resize(art, 1920, 1080, 95), ItemImages.backdrop(art, ItemImages.Device(true, false, false, 1280.0, 4.0, false)))
        assertEquals(ItemImages.resize(art, 1280, 720, 75), ItemImages.backdrop(art, ItemImages.Device(true, false, true, 1920.0, 4.0, false)))
        assertEquals(ItemImages.resize(art, 1920, 1080, 95), ItemImages.backdrop(art, ItemImages.Device(false, true, false, 2400.0, 8.0, false)))
        assertEquals("", ItemImages.backdrop("", tv))
    }

    @Test fun cards() {
        assertEquals(ItemImages.resize(art, 360, 540, 90), ItemImages.card(JSONObject("""{"type":"movie","thumb":"$art"}""")))
        assertEquals(ItemImages.resize(art, 360, 360, 90), ItemImages.card(JSONObject("""{"type":"album","thumb":"$art"}""")))
        assertNull(ItemImages.card(JSONObject("""{"heroCard":true,"thumb":"$art"}""")))
    }
}
