package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.junit.Assert.*
import org.junit.Test
import java.io.StringReader

class IptvPlaylistTest {
    private val m3u = """#EXTM3U url-tvg="http://guide.example/x.xml.gz"
#EXTINF:-1 tvg-id="bbc1.uk" tvg-logo="http://l/1.png" group-title="News",BBC One HD
http://s.example/a.m3u8
#EXTINF:-1 tvg-id="" group-title="Kids",Cartoon Box
http://s.example/b.ts
#EXTGRP:Music
#EXTINF:-1,Tune FM
http://s.example/c.ts

#EXTINF:-1 group-title="news",More News
http://s.example/d.ts
"""

    @Test fun playlistBecomesCategoriesAndChannels() {
        val p = M3uParser.parse(m3u)
        assertEquals("http://guide.example/x.xml.gz", p.epgUrl)
        assertEquals(listOf("News", "Kids", "Music"), p.categories.map { it.name }) // "news" and "News" are one group
        assertEquals(listOf("BBC One HD", "Cartoon Box", "Tune FM", "More News"), p.channels.map { it.name })
        assertEquals("bbc1.uk", p.channels[0].epgId); assertEquals("http://l/1.png", p.channels[0].icon)
        assertEquals(p.channels[0].categoryId, p.channels[3].categoryId)
        assertEquals("http://s.example/b.ts", p.urls[p.channels[1].streamId])
        assertEquals(M3uParser.parse(m3u).channels.map { it.streamId }, p.channels.map { it.streamId }) // ids are stable between reads
    }

    @Test fun aPlaylistAccountReadsThroughTheClient() {
        val seen = ArrayList<String>()
        val tr = PlexTransport { url, _, _ -> seen.add(url); m3u }
        val acc = XtreamAccount("p", "List", listOf("http://list.example/p.m3u"), "", "", kind = "m3u")
        val c = XtreamClient(acc, tr)
        assertTrue(c.status().ok)
        assertEquals(4, c.liveChannels().size); assertEquals(3, c.liveCategories().size)
        assertEquals("http://s.example/a.m3u8", c.liveUrl(c.liveChannels()[0]))
        assertTrue(c.shortEpg(1).isEmpty()); assertTrue(c.movies().isEmpty())
        assertEquals("http://guide.example/x.xml.gz", c.guideUrl())
        assertTrue(seen.all { it == "http://list.example/p.m3u" }) // never asked for player_api.php
        val bad = XtreamClient(acc, PlexTransport { _, _, _ -> "<html>no</html>" })
        assertThrows(XtreamException::class.java) { bad.status() }
    }

    @Test fun catchUpListsEndedProgrammesInsideTheArchiveWindow() {
        val now = 1_800_000_000L
        fun row(s: Long, e: Long, a: Int) = """{"title":"VGl0bGU=","description":"","start_timestamp":"$s","stop_timestamp":"$e","has_archive":$a}"""
        val body = """{"epg_listings":[${row(now - 7200, now - 3600, 1)},${row(now - 3600, now - 1800, 0)},${row(now - 1800, now + 1800, 1)},${row(now - 5 * 86400, now - 5 * 86400 + 1800, 1)},${row(now - 90000, now - 88200, 1)}]}"""
        val c = XtreamClient(XtreamAccount("x", "X", listOf("http://s.example:80"), "u", "p"), PlexTransport { _, _, _ -> body })
        val list = c.archiveEpg(7, 3, now)
        assertEquals(listOf(now - 7200, now - 90000), list.map { it.start }) // not archived, still airing and older than 3 days are left out; newest first
        assertEquals("Title", list[0].title)
        assertTrue(c.archiveEpg(7, 0, now).isEmpty())
        val url = c.timeshiftUrl(7, EpgEntry("t", "", 1_766_000_000L, 1_766_000_000L + 3601))
        assertTrue(url, url.startsWith("http://s.example:80/timeshift/u/p/61/2025-12-17:") && url.endsWith("/7.ts"))
    }

    @Test fun xmltvKeepsOnlyTheWindowAndReadsZonesAndEntities() {
        val xml = """<?xml version="1.0"?><tv>
<programme start="20261217180000 +0100" stop="20261217190000 +0100" channel="BBC1.uk"><title lang="en">News &amp; Weather</title><desc>It&apos;s <![CDATA[live]]></desc></programme>
<programme start="20261217190000 +0100" stop="20261217200000 +0100" channel="bbc1.uk"><title>Next</title></programme>
<programme start="20261101100000 +0000" stop="20261101110000 +0000" channel="bbc1.uk"><title>Old</title></programme>
<programme start="20261217180000" stop="20261217190000" channel="itv"><title>ITV</title></programme></tv>"""
        val from = XmltvGuide.time("20261217170000 +0000"); val to = from + 6 * 3600
        val g = XmltvGuide.parse(StringReader(xml), from, to)
        val bbc = g.forChannel("BBC1.UK")
        assertEquals(listOf("News & Weather", "Next"), bbc.map { it.title })
        assertEquals("It's live", bbc[0].description)
        assertEquals(XmltvGuide.time("20261217170000 +0000"), bbc[0].start) // 18:00 at +0100 is 17:00 UTC
        assertEquals(1, g.forChannel("itv").size); assertTrue(g.forChannel("").isEmpty()); assertTrue(g.forChannel("none").isEmpty())
    }

    @Test fun xmltvIsReadFromSmallChunks() {
        val sb = StringBuilder("<tv>"); for (i in 0 until 2000) sb.append("<programme start=\"20261217180000 +0000\" stop=\"20261217190000 +0000\" channel=\"c$i\"><title>T$i</title></programme>"); sb.append("</tv>")
        val slow = object : java.io.Reader() { val r = StringReader(sb.toString()); override fun read(b: CharArray, o: Int, l: Int) = r.read(b, o, minOf(l, 37)); override fun close() {} }
        val g = XmltvGuide.parse(slow, XmltvGuide.time("20261217120000 +0000"), Long.MAX_VALUE / 2)
        assertEquals(2000, g.channelCount); assertEquals("T1999", g.forChannel("c1999")[0].title)
    }

    @Test fun adultContentIsHiddenUntilSwitchedOnAndThePinWorks() {
        val cats = listOf(LiveCategory("1", "News"), LiveCategory("2", "Adult XXX"), LiveCategory("3", "Kids"))
        val ch = listOf(LiveChannel(1, 1, "BBC", "", "", "1", false, 0), LiveChannel(2, 2, "Night", "", "", "2", false, 0), LiveChannel(3, 3, "Tom XXX Show", "", "", "3", false, 0), LiveChannel(4, 4, "Cartoon", "", "", "3", false, 0))
        val hidden = IptvRules.apply(cats, ch, IptvRule.listFromJson(IptvAdult.withFilter("[]", false)))
        assertEquals(listOf("News", "Kids"), hidden.categories.map { it.name }); assertEquals(listOf("BBC", "Cartoon"), hidden.channels.map { it.name })
        val shown = IptvRules.apply(cats, ch, IptvRule.listFromJson(IptvAdult.withFilter("[]", true)))
        assertEquals(4, shown.channels.size)
        val user = IptvRule.listToJson(listOf(IptvRule(IptvRule.STRIP_QUALITY)))
        assertEquals(2, IptvRule.listFromJson(IptvAdult.withFilter(user, true)).size + 1) // user rules are kept alongside
        val stored = IptvAdult.encodePin("1234", "ab12")
        assertTrue(IptvAdult.check(stored, "1234")); assertFalse(IptvAdult.check(stored, "1235")); assertFalse(stored.contains("1234"))
        assertTrue(IptvAdult.check("", "anything"))
    }
}
