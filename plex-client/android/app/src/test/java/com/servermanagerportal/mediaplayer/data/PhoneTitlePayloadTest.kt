package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertNull
import org.junit.Test

/** The phone title page payload against the one the JS built on a phone (Pixel 9 Pro XL, 448 css px wide) for the same data. */
class PhoneTitlePayloadTest {
    private fun load(name: String) = JSONObject(PhoneTitlePayloadTest::class.java.getResourceAsStream("/fixtures/$name.json")!!.bufferedReader().use { it.readText() })

    /** The recording without icon bytes (they are drawn separately and compared on the device). */
    private fun stripIcons(v: Any?): Any? = when (v) {
        is JSONObject -> JSONObject().also { o -> v.keys().forEach { k -> if (k != "icon" && k != "ph" && k != "backIcon") o.put(k, stripIcons(v.get(k))) } }
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(stripIcons(v.get(i))) }
        else -> v
    }

    private fun check(name: String) {
        val rec = load(name)
        val built = PhoneTitlePayload.build(rec.getJSONObject("data"), rec.getJSONObject("profile"), rec.optJSONObject("fact"), rec.optString("surface"), rec.optBoolean("tint"),
            PhoneTitlePayload.Icons { "ICON" })!!
        assertNull(Fixture.same(stripIcons(rec.getJSONObject("payload")), stripIcons(built)))
    }

    @Test fun aMoviePageIsTheRecordedPayload() = check("phone_title_shrek")
    @Test fun aSeasonPageWithEpisodesIsTheRecordedPayload() = check("phone_title_season")
}
