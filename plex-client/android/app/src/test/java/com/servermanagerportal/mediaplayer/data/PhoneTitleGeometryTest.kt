package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** Computed geometry against profiles the web page measured at three phone widths (Pixel 9 Pro XL resized, density 3). */
class PhoneTitleGeometryTest {
    private val recorded = JSONObject(PhoneTitleGeometryTest::class.java.getResourceAsStream("/fixtures/phone_profiles.json")!!.bufferedReader().use { it.readText() })

    private fun same(path: String, a: Any?, b: Any?, out: MutableList<String>) {
        when {
            a is JSONObject && b is JSONObject -> (a.keys().asSequence().toSet() + b.keys().asSequence().toSet()).sorted().forEach { k ->
                if (k == "tick" && (!a.has(k) || !b.has(k))) return@forEach // ticks are not in the recordings (no watched first card)
                same("$path.$k", a.opt(k), b.opt(k), out)
            }
            a is Number && b is Number -> if (Math.abs(a.toDouble() - b.toDouble()) > 0.001) out.add("$path computed=$a recorded=$b")
            a != b -> out.add("$path computed=$a recorded=$b")
        }
    }

    private fun check(w: Int) {
        val rec = recorded.getJSONObject(w.toString())
        // the logo's natural aspect: wide enough to hit the width cap, which is what the recordings (a wide logo) show
        val built = PhoneTitleGeometry.profile(w.toDouble(), 16.0, 3.0, 5.0)
        val out = ArrayList<String>()
        same("$", built, rec, out)
        assertEquals(emptyList<String>(), out)
    }

    @Test fun at360() = check(360)
    @Test fun at412() = check(412)
    @Test fun at448() = check(448)
}
