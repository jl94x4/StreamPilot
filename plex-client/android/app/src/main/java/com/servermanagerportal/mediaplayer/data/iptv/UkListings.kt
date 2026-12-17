package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.PlexTransport
import java.util.Calendar
import java.util.TimeZone

/** One live sport broadcast on UK TV: what it is called, the league line, the channel it is on and when it starts (seconds). */
class UkListing(val title: String, val sub: String, val league: String, val channel: String, val start: Long)

/**
 * Which UK channel shows which game (Sky Sports, TNT Sports, ITV and so on), read from the public pages of tvguideuk.com (the "football on TV"
 * and "sport on TV" pages, which its robots file allows). Nothing about the user is sent. The pages are read at most every 30 minutes and an
 * answer that cannot be read is ignored, so a change to the site only means fewer channels are confirmed.
 */
class UkListings(private val transport: PlexTransport) {
    companion object {
        private const val BASE = "https://tvguideuk.com/"
        private val PAGES = listOf("football-on-tv-today/", "football-on-tv-tonight/", "sport-on-tv-today/")
        private const val TTL = 30 * 60L
        private val JUNK = setOf("uk", "gb", "hd", "fhd", "uhd", "4k", "sd", "raw", "vip", "60fps", "50fps", "hevc", "ra", "h265", "backup", "plus")
        @Volatile private var cache: Pair<Long, List<UkListing>>? = null
        fun forget() { cache = null }

        /** "UK| Sky Sports Football FHD RAW" and "Sky Sports Football" give the same key. */
        fun channelKey(name: String): String = SportsFeed.words(name).split(' ').filter { it.isNotEmpty() && it !in JUNK }.joinToString(" ")

        private fun decode(s: String) = s.replace("&amp;", "&").replace("&#039;", "'").replace("&quot;", "\"").replace("&nbsp;", " ").replace(Regex("&#(\\d+);")) { it.groupValues[1].toInt().toChar().toString() }.trim()
        private fun grab(block: String, re: Regex) = re.find(block)?.groupValues?.get(1)?.let { decode(it) }.orEmpty()

        /** "Thu 17 Dec" and "19:30" in UK time, to seconds; the year is the nearest one to [now]. */
        internal fun when_(day: String, hm: String, now: Long): Long? = try {
            val d = Regex("""(\d{1,2})\s+([A-Za-z]{3})""").find(day)!!.groupValues
            val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
            val mo = months.indexOf(d[2].lowercase()); val t = hm.split(':')
            val tz = TimeZone.getTimeZone("Europe/London")
            val year = Calendar.getInstance(tz).apply { timeInMillis = now * 1000 }.get(Calendar.YEAR)
            var best = 0L
            for (y in listOf(year - 1, year, year + 1)) {
                val s = Calendar.getInstance(tz).apply { clear(); set(y, mo, d[1].toInt(), t[0].toInt(), t[1].toInt()) }.timeInMillis / 1000
                if (best == 0L || Math.abs(s - now) < Math.abs(best - now)) best = s
            }
            best
        } catch (_: Exception) { null }

        /** The "football on TV" cards: title, league line, "TV 19:30" with the day beneath, and the channel ("Sky Sports Football +1 other"). */
        internal fun parseFootball(html: String, now: Long): List<UkListing> = html.split("<a class=\"sport-event ").drop(1).mapNotNull { b ->
            val title = grab(b, Regex("""sport-event-title">([^<]*)<"""))
            val league = grab(b, Regex("""sport-event-meta">\s*<span>([^<]*)</span>"""))
            val hm = Regex("""sport-time">TV (\d\d:\d\d)<small>([^<]*)</small>""").find(b)
            val channel = grab(b, Regex("""sport-event-channel[a-z0-9-]*">([^<]*)<""")).replace(Regex("""\s*\+\d+ other$"""), "")
            val start = hm?.let { when_(it.groupValues[2], it.groupValues[1], now) }
            if (title.isEmpty() || channel.isEmpty() || start == null) null else UkListing(title, "", league, channel, start)
        }

        /** The "sport on TV" cards: a title, a subtitle (often the two sides), the channel and "Thu 17 Dec 21:45". */
        internal fun parseSports(html: String, now: Long): List<UkListing> = html.split("<a class=\"seo-programme-card seo-sports-card\"").drop(1).mapNotNull { b ->
            val title = grab(b, Regex("""<strong>([^<]*)</strong>"""))
            val sub = grab(b, Regex("""seo-sports-card-subtitle[^"]*">([^<]*)<"""))
            val channel = grab(b, Regex("""seo-sports-card-channel">([^<]*)<"""))
            val tm = grab(b, Regex("""seo-sports-card-time">([^<]*)<"""))
            val m = Regex("""(.*\d{1,2} [A-Za-z]{3})\s+(\d\d:\d\d)""").find(tm)
            val start = m?.let { when_(it.groupValues[1], it.groupValues[2], now) }
            if (title.isEmpty() || channel.isEmpty() || start == null) null else UkListing(title, sub, "", channel, start)
        }
    }

    /** All the listings found; empty when the site could not be read. */
    fun listings(now: Long): List<UkListing> {
        cache?.let { if (now - it.first < TTL) return it.second }
        val out = ArrayList<UkListing>()
        for (p in PAGES) {
            val html = try { transport.get(BASE + p, mapOf("User-Agent" to "StreamPilot/1.0 (Android TV media player)", "Accept" to "text/html"), 15_000) } catch (_: Exception) { null } ?: continue
            out.addAll(if (p.startsWith("football")) parseFootball(html, now) else parseSports(html, now))
        }
        val all = out.distinctBy { it.channel + "|" + it.title + "|" + it.start }
        if (all.isNotEmpty()) cache = now to all
        return all
    }
}
