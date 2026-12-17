package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import com.servermanagerportal.mediaplayer.data.PlexHttpException
import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.junit.Assert.*
import org.junit.Test

private class MemStore : KeyValueWriter {
    val m = HashMap<String, String>()
    override fun get(key: String) = m[key]
    override fun put(key: String, value: String) { m[key] = value }
    override fun remove(key: String) { m.remove(key) }
}
private object ReverseCipher : SecretCipher {
    override fun encrypt(plain: String) = "enc:" + plain.reversed()
    override fun decrypt(text: String) = text.removePrefix("enc:").reversed()
}

class IptvTest {
    private fun account(vararg servers: String) = XtreamAccount("a1", "Mine", servers.toList(), "us er", "p&w", userAgent = "UA/1")
    private val ok = """{"user_info":{"auth":1,"status":"Active","exp_date":"2000000000","max_connections":"2","active_cons":"1","is_trial":"0","allowed_output_formats":["m3u8","ts"]},"server_info":{}}"""

    @Test fun fiveQuickPressesUnlockAndFourDoNot() {
        var t = 0L; val s = MemStore(); val d = DevMode(s) { t }
        repeat(4) { t += 500; assertTrue(d.press() is DevMode.Result.Counting) }
        assertFalse(d.enabled())
        t += 500; assertEquals(DevMode.Result.Unlocked, d.press()); assertTrue(d.enabled())
        assertEquals(DevMode.Result.AlreadyOn, d.press())
        d.set(false); assertFalse(d.enabled())
    }

    @Test fun slowPressesStartAgainAndAnnounceFromTheSecond() {
        var t = 0L; val d = DevMode(MemStore()) { t }
        val first = d.press() as DevMode.Result.Counting; assertFalse(first.announce); assertEquals(4, first.left)
        t += 500; val second = d.press() as DevMode.Result.Counting; assertTrue(second.announce); assertEquals(3, second.left)
        t += 5000; val again = d.press() as DevMode.Result.Counting; assertEquals(4, again.left)
    }

    @Test fun streamUrlsEncodeTheLoginAndRedactionHidesIt() {
        val u = XtreamStreams.live("http://h:80/", "us er", "p&w", 7, hls = true)
        assertEquals("http://h:80/live/us%20er/p%26w/7.m3u8", u)
        assertEquals("http://h/movie/a/b/5.mkv", XtreamStreams.movie("http://h", "a", "b", 5, "mkv"))
        assertEquals("http://h/series/a/b/9.mp4", XtreamStreams.episode("http://h", "a", "b", 9, ""))
        assertEquals("http://h/timeshift/a/b/60/2026-12-17:20-30/4.ts", XtreamStreams.timeshift("http://h", "a", "b", 4, 1797539400000L, 60))
        val r = XtreamStreams.redact("Playback error http://h:80/live/us%20er/p%26w/7.m3u8 and http://h/player_api.php?username=x&password=y&action=z")
        assertFalse(r.contains("us%20er") || r.contains("p%26w") || r.contains("password=y") || r.contains("username=x"))
        assertTrue(r.contains("/live/***/***/7.m3u8"))
    }

    @Test fun loginReadsTheStatusLeniently() {
        val c = XtreamClient(account("http://p"), PlexTransport { _, _, _ -> ok })
        val s = c.status()
        assertTrue(s.ok); assertEquals("Active", s.status); assertEquals(2, s.maxConnections); assertEquals(1, s.activeConnections); assertEquals(listOf("m3u8", "ts"), s.formats)
        val bad = XtreamClient(account("http://p"), PlexTransport { _, _, _ -> """{"user_info":{"auth":0}}""" })
        assertFalse(bad.status().ok)
        try { XtreamClient(account("http://p"), PlexTransport { _, _, _ -> "<html>" }).status(); fail() } catch (e: XtreamException) { assertFalse(e.message!!.contains("us er")) }
    }

    @Test fun requestsCarryTheEncodedLoginAndUserAgent() {
        var url = ""; var ua = ""
        XtreamClient(account("http://p:1/"), PlexTransport { u, h, _ -> url = u; ua = h["User-Agent"]!!; "[]" }).liveCategories()
        assertEquals("http://p:1/player_api.php?username=us+er&password=p%26w&action=get_live_categories", url); assertEquals("UA/1", ua)
    }

    @Test fun failsOverToTheBackupAndRetriesThePrimaryLater() {
        var t = 0L; val hits = ArrayList<String>(); var primaryUp = false
        val tr = PlexTransport { u, _, _ ->
            hits.add(u.substringBefore("/player_api"))
            if (u.startsWith("http://one") && !primaryUp) throw java.net.ConnectException("refused") else ok
        }
        val c = XtreamClient(account("http://one", "http://two"), tr) { t }
        assertTrue(c.status().ok); assertEquals(1, c.current); assertEquals(listOf("http://one", "http://two"), hits)
        hits.clear(); c.status(); assertEquals(listOf("http://two"), hits) // sticks to the one that works
        primaryUp = true; hits.clear(); t += XtreamClient.RETRY_PRIMARY_MS + 1
        c.status(); assertEquals(listOf("http://one"), hits); assertEquals(0, c.current)
        assertEquals("http://one", c.streamServer())
    }

    @Test fun aRefusedLoginDoesNotFailOver() {
        val hits = ArrayList<String>()
        val c = XtreamClient(account("http://one", "http://two"), PlexTransport { u, _, _ -> hits.add(u); throw PlexHttpException(403, "no") })
        try { c.status(); fail() } catch (e: XtreamException) { assertTrue(e.refused) }
        assertEquals(1, hits.size)
        val down = XtreamClient(account("http://one", "http://two"), PlexTransport { _, _, _ -> throw PlexHttpException(503, "busy") })
        try { down.status(); fail() } catch (e: XtreamException) { assertFalse(e.refused) }
    }

    @Test fun backupCanHaveItsOwnLogin() {
        val seen = ArrayList<String>()
        val a = account("http://one", "http://two").copy(altLogins = mapOf(1 to ("bu" to "bp")))
        val c = XtreamClient(a, PlexTransport { u, _, _ -> seen.add(u); if (u.startsWith("http://one")) throw java.io.IOException("x") else ok })
        c.status(); assertTrue(seen.last().contains("username=bu&password=bp"))
        assertEquals("bu", c.streamLogin().first)
    }

    @Test fun listsParseWithStringsForNumbersAndEmptySections() {
        val body = """[{"num":"1","name":" Harbour TV HD ","stream_id":"42","stream_icon":null,"epg_channel_id":"","category_id":3,"tv_archive":1,"tv_archive_duration":"3"},{"name":"no id"}]"""
        val c = XtreamClient(account("http://p"), PlexTransport { _, _, _ -> body })
        val ch = c.liveChannels().single()
        assertEquals(42L, ch.streamId); assertEquals("Harbour TV HD", ch.name); assertEquals("", ch.icon); assertEquals("3", ch.categoryId); assertTrue(ch.archive); assertEquals(3, ch.archiveDays)
        assertTrue(XtreamClient(account("http://p"), PlexTransport { _, _, _ -> "{}" }).movies().isEmpty())
        assertTrue(XtreamClient(account("http://p"), PlexTransport { _, _, _ -> "false" }).series().isEmpty())
    }

    @Test fun epgTitlesAreBase64AndEpisodesComeBackInOrder() {
        val epg = """{"epg_listings":[{"title":"U2hvdyA1","description":"QW4gaW52ZW50ZWQgcHJvZ3JhbW1lLg==","start_timestamp":"100","stop_timestamp":"200"},{"title":"x","start_timestamp":"0","stop_timestamp":"0"}]}"""
        val e = XtreamClient(account("http://p"), PlexTransport { _, _, _ -> epg }).shortEpg(1).single()
        assertEquals("Show 5", e.title); assertEquals("An invented programme.", e.description); assertEquals(100L, e.start)
        val info = """{"episodes":{"2":[{"id":"21","episode_num":1,"season":2,"title":"B","container_extension":"mkv"}],"1":[{"id":"12","episode_num":2,"season":1,"title":"A2"},{"id":"11","episode_num":1,"season":1,"title":"A1","info":{"duration_secs":2700}}]}}"""
        val eps = XtreamClient(account("http://p"), PlexTransport { _, _, _ -> info }).episodes(5)
        assertEquals(listOf(11L, 12L, 21L), eps.map { it.id }); assertEquals(2700, eps[0].durationSec)
    }

    @Test fun accountsAreStoredEncryptedAndRoundTrip() {
        val s = MemStore(); val store = IptvAccounts(s, ReverseCipher)
        val a = account("http://one", "http://two").copy(altLogins = mapOf(1 to ("bu" to "bp")), preferHls = false)
        store.save(a)
        assertFalse(s.m[IptvAccounts.KEY]!!.contains("p&w")); assertFalse(s.m[IptvAccounts.KEY]!!.contains("us er")); assertFalse(s.m[IptvAccounts.KEY]!!.contains("bp"))
        val back = store.get("a1")!!
        assertEquals(a, back); assertEquals("a1", store.active()!!.id)
        store.delete("a1"); assertTrue(store.list().isEmpty()); assertNull(store.active())
    }
}
