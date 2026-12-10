package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class ItemChipsTest {
    private fun env(fmt: String = "long", locale: String = "en") = ItemChips.Env({ k, v -> k + v.toString() }, locale, fmt, LocalDate.of(2026, 12, 6))

    @Test fun durations() {
        assertEquals("1h 28m", ItemChips.duration(5280000))
        assertEquals("2h", ItemChips.duration(7200000))
        assertEquals("45m", ItemChips.duration(2700000))
        assertEquals("", ItemChips.duration(null))
    }

    @Test fun dates() {
        assertEquals("2001-05-18", ItemChips.date("2001-05-18", env("iso")))
        assertEquals("18/05/2001", ItemChips.date("2001-05-18", env("numericDMY")))
        assertEquals("05/18/2001", ItemChips.date("2001-05-18", env("numericMDY")))
        assertEquals("18th May 2001", ItemChips.date("2001-05-18", env("ordinal")))
        assertEquals("1st May 2001", ItemChips.date("2001-05-01", env("ordinal")))
        assertEquals("11th May 2001", ItemChips.date("2001-05-11", env("ordinal")))
        assertEquals("18 May 2001", ItemChips.date("2001-05-18", env("longDayFirst")))
        assertEquals("", ItemChips.date(null, env()))
    }

    @Test fun futureDates() {
        assertEquals(false, ItemChips.isFuture("2026-12-06", env()))
        assertEquals(true, ItemChips.isFuture("2026-12-07", env()))
    }

    @Test fun hdr() {
        val dv = JSONArray("""[{"parts":[{"fileName":"x.mkv","video":{"DOVIPresent":true,"colorTrc":"smpte2084","colorPrimaries":"bt2020"}}]}]""")
        assertEquals("DV HDR10", ItemChips.hdrBadge(dv, 0))
        val name = JSONArray("""[{"parts":[{"fileName":"Movie.2020.HDR10+.2160p.mkv"}]}]""")
        assertEquals("HDR10+", ItemChips.hdrBadge(name, 0))
        assertEquals(null, ItemChips.hdrBadge(JSONArray("""[{"parts":[{"fileName":"Movie.DVDRip.mkv"}]}]"""), 0))
    }

    @Test fun movieChips() {
        val item = JSONObject("""{"type":"movie","contentRating":"PG","originallyAvailableAt":"2001-05-18","durationMs":5280000,"audienceRating":7.9}""")
        val out = ItemChips.derive(item, null, 0, env("iso"))
        assertEquals(listOf("PG", "2001-05-18", "1h 28m", "7.9"), (0 until out.length()).map { out.getJSONObject(it).getString("l") })
        assertEquals("cal", out.getJSONObject(1).getString("i"))
        assertEquals(emptyList<String>(), ItemChips.diff(out, out))
    }
}

class RatingPillsTest {
    @Test fun pills() {
        val r = JSONObject("""{"rottenTomatoes":{"percent":88,"fresh":true},"popcorn":{"percent":60,"fresh":false},"imdb":{"value":79},"tmdb":{"percent":77},"tvdb":{"value":8.25}}""")
        val p = ItemChips.ratingPills(r, JSONObject("""{"imdb":true,"rtCritics":true,"rtAudience":true,"tmdb":true,"tvdb":true}"""))
        assertEquals("rt=88%+, rta=60%-, imdb=7.9, tmdb=77%, tvdb=8.3".replace(", ", ","), (0 until p.length()).joinToString(",") { val o = p.getJSONObject(it); "${o.getString("k")}=${o.getString("s")}${if (o.has("f")) (if (o.getBoolean("f")) "+" else "-") else ""}" })
        val off = ItemChips.ratingPills(r, JSONObject("""{"imdb":false,"rtCritics":false,"rtAudience":true,"tmdb":false,"tvdb":false}"""))
        assertEquals(1, off.length())
    }
}

class PremiereLineTest {
    private val env = ItemChips.Env({ k, v -> k + v.toString() }, "en", "long", java.time.LocalDate.of(2026, 12, 6))
    private fun line(date: String, type: String = "movie", on: Boolean = true) =
        ItemChips.premiere(JSONObject("""{"type":"$type","originallyAvailableAt":"$date"}"""), on, env, java.util.Locale.ENGLISH)

    @Test fun lines() {
        assertEquals("mediaPlayerPage.premieresToday{}", line("2026-12-06"))
        assertEquals("mediaPlayerPage.premieresOn{day=Wednesday}", line("2026-12-09"))
        assertEquals("", line("2026-12-05"))
        assertEquals("", line("2026-12-20"))
        assertEquals("", line("2026-12-06", on = false))
        assertEquals("", line("2026-12-06", type = "episode"))
    }
}
