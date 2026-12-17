package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class IptvVodTest {
    private val acc = XtreamAccount("a", "Mine", listOf("http://h:80"), "u", "p")
    private val tr = PlexTransport { url, _, _ ->
        when {
            "get_vod_categories" in url -> """[{"category_id":"1","category_name":"UK| Action"},{"category_id":"2","category_name":"DE| Action"},{"category_id":"3","category_name":"Empty"}]"""
            "get_vod_streams" in url -> """[{"stream_id":"10","name":"UK| Big Film HD","stream_icon":"posters/a.png","rating":"7.1","category_id":"1","container_extension":"mkv"},{"stream_id":"11","name":"Other","stream_icon":"http://x/y.png","category_id":"2","container_extension":"mp4"}]"""
            "get_vod_info" in url -> """{"info":{"plot":"A plot","releasedate":"2020-05-01","genre":"Action","cast":"A, B","duration_secs":6000}}"""
            "get_series_categories" in url -> """[{"category_id":"5","category_name":"Drama"}]"""
            "get_series&" in url || url.endsWith("get_series") || "action=get_series&" in url -> """[{"series_id":"50","name":"Show","cover":"c.png","plot":"P","rating":"8","category_id":"5"}]"""
            "get_series_info" in url -> """{"episodes":{"1":[{"id":"501","season":1,"episode_num":1,"title":"One","container_extension":"mkv","info":{"duration_secs":2400}}],"2":[{"id":"502","season":2,"episode_num":1,"title":"Two","container_extension":"mp4","info":{}}]}}"""
            else -> "[]"
        }
    }
    private fun vod(rules: String = "") = IptvVod(acc, tr, { rules }, { 1L })
    @Before fun fresh() = IptvVod.clearCaches()

    @Test fun categoriesAndItemsFollowTheRules() {
        val rules = IptvRule.listToJson(listOf(IptvRule(IptvRule.STRIP_PREFIX), IptvRule(IptvRule.STRIP_QUALITY)))
        val v = vod(rules)
        val cats = v.categories(VodKind.MOVIES)
        assertEquals(listOf("Action"), cats.map { it.name }) // merged, the empty one dropped
        val items = v.items(VodKind.MOVIES, cats[0].id)
        assertEquals(listOf("Big Film", "Other"), items.map { it.title })
        assertEquals("http://h:80/posters/a.png", items[0].image); assertEquals("http://x/y.png", items[1].image)
    }

    @Test fun filmInfoAndStreamAddress() {
        val v = vod(); val m = v.items(VodKind.MOVIES, "1")[0]
        val i = v.movieInfo(m.id)
        assertEquals("A plot", i.plot); assertEquals("2020", i.year); assertEquals(100, i.durationSec / 60)
        assertEquals("http://h:80/movie/u/p/10.mkv", v.movieUrl(m))
    }

    @Test fun seriesGroupBySeasonAndBuildEpisodeAddresses() {
        val v = vod(); val s = v.items(VodKind.SERIES, "5")
        assertEquals(1, s.size)
        val seasons = v.seasons(50)
        assertEquals(listOf(1, 2), seasons.keys.toList())
        assertEquals("http://h:80/series/u/p/501.mkv", v.episodeUrl(seasons[1]!![0]))
    }

    @Test fun progressIsKeptPerAccountAndIgnoresTheFirstSeconds() {
        val map = HashMap<String, String>()
        val store = object : KeyValueWriter { override fun get(key: String) = map[key]; override fun put(key: String, value: String) { map[key] = value }; override fun remove(key: String) { map.remove(key) } }
        val p = IptvProgress(store, "a")
        p.record("m", 1, 10_000, false); assertEquals(0L, p.get("m", 1))
        p.record("m", 1, 90_000, false); assertEquals(90_000L, p.get("m", 1))
        p.record("m", 1, 100, true); assertEquals(IptvProgress.WATCHED, p.get("m", 1))
        assertEquals(0L, IptvProgress(store, "b").get("m", 1))
        assertTrue(map.keys.none { it.contains("u") && it.contains("p/") })
    }
}
