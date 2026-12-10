package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ItemTechPillsTest {
    @Test fun resolutionRules() {
        assertEquals("4K", ItemExtras.formatResolution(null, "4k", null))
        assertEquals("1080p", ItemExtras.formatResolution(1080, null, "progressive"))
        assertEquals("1080i", ItemExtras.formatResolution(null, "1080", "interlaced"))
        assertEquals("720p", ItemExtras.formatResolution(null, "720p", null))
        assertEquals("480p", ItemExtras.formatResolution(500, null, null))
        assertEquals("sd", ItemExtras.formatResolution(null, "sd", null))
        assertEquals("", ItemExtras.formatResolution(null, null, null))
    }

    @Test fun pillsToneAndLabel() {
        val item = JSONObject("""{"versions":[{"height":1080,"videoCodec":"h264","audioCodec":"eac3"}]}""")
        val p = ItemExtras.techPills(item)
        assertEquals("1080p", p.getJSONObject(0).getString("l")); assertEquals("1080", p.getJSONObject(0).getString("tone"))
        assertEquals("H264", p.getJSONObject(1).getString("l")); assertEquals("h264", p.getJSONObject(1).getString("tone"))
        assertEquals("EAC3", p.getJSONObject(2).getString("l")); assertEquals("eac3", p.getJSONObject(2).getString("tone"))
        val media = JSONObject("""{"mediaInfo":[{"videoResolution":"4k","videoCodec":"hevc","audioCodec":"truehd_atmos"}]}""")
        val q = ItemExtras.techPills(media)
        assertEquals("TRUEHD-ATMOS", q.getJSONObject(2).getString("l")); assertEquals("truehd", q.getJSONObject(2).getString("tone"))
    }

    @Test fun trackChips() {
        val a = JSONObject("""{"language":"English","codec":"eac3","channels":6}""")
        val s = JSONObject("""{"language":"English","codec":"srt","forced":true}""")
        val c = ItemExtras.trackChips(a, s)
        assertEquals("English (EAC3 5.1)", c.getString("audio"))
        assertEquals("English Forced (SRT)", c.getString("subs"))
        assertEquals("Off", ItemExtras.trackChips(a, null).getString("subs"))
    }
}
