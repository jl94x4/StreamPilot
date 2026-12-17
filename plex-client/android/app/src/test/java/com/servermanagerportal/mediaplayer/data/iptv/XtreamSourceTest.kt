package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class XtreamSourceTest {
    private val acc = XtreamAccount("a", "Mine", listOf("http://h:80"), "u", "p")
    private var calls = ArrayList<String>()
    private val tr = PlexTransport { url, _, _ ->
        calls.add(url)
        when {
            "get_live_categories" in url -> """[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sport"},{"category_id":"3","category_name":"Empty"},{"category_id":"4","category_name":"### SEP ###"}]"""
            "get_live_streams" in url -> """[{"stream_id":"10","name":"One","category_id":"1","stream_icon":"i.png"},{"stream_id":"11","name":"Two","category_id":"1"},{"stream_id":"20","name":"Three","category_id":"2"},{"stream_id":"21","name":"###","category_id":"2"},{"stream_id":"30","name":"","category_id":"2"}]"""
            "get_short_epg" in url -> """{"epg_listings":[{"title":"U2hvdw==","description":"","start_timestamp":"1000","stop_timestamp":"2000"}]}"""
            else -> "{}"
        }
    }
    private fun source(category: String = "", on: Boolean = true, fav: Set<String> = emptySet(), rules: String = "", lists: Map<String, Set<Long>> = emptyMap()) =
        XtreamSource({ acc }, tr, { on }, { category }, { fav }, { rules }, { lists }, { 1500_000L })

    @Test fun showsOneCategoryAtATimeAndSkipsSeparatorsAndEmptyOnes() {
        val s = source("2")
        val ch = s.channels(100)
        assertEquals(listOf("Three"), ch.map { it.getString("title") })
        assertEquals("100", ch[0].getString("number")); assertEquals("iptv", ch[0].getString("dvrId"))
        val info = s.categoryInfo()!!
        assertEquals(listOf("News", "Sport"), (0 until info.getJSONArray("categories").length()).map { info.getJSONArray("categories").getJSONObject(it).getString("name") })
        assertEquals("Sport", info.getString("categoryName"))
        assertEquals(2, source("").channelCount()) // no choice yet: the biggest category
    }

    @Test fun sorterRulesRenameAndHideWhatTheGuideShows() {
        val rules = IptvRule.listToJson(listOf(IptvRule(IptvRule.HIDE_CATEGORY, JSONObject().put("match", "sport")), IptvRule(IptvRule.REMOVE_TEXT, JSONObject().put("match", "On"))))
        val s = source("", rules = rules)
        assertEquals(listOf("1"), (0 until s.categoryInfo()!!.getJSONArray("categories").length()).map { s.categoryInfo()!!.getJSONArray("categories").getJSONObject(it).getString("id") })
        assertEquals(listOf("e", "Two"), s.channels().map { it.getString("title") })
    }

    @Test fun myListsShowAsChipsAndHoldTheirChannels() {
        val s = source("list:Mix", lists = mapOf("Mix" to setOf(11L, 20L), "Gone" to setOf(999L)))
        val info = s.categoryInfo()!!; val cats = info.getJSONArray("categories")
        assertEquals("list:Mix", cats.getJSONObject(0).getString("id")); assertEquals(2, cats.getJSONObject(0).getInt("count"))
        assertEquals("★ Mix", info.getString("categoryName"))
        assertEquals(listOf("Two", "Three"), s.channels().map { it.getString("title") })
        assertFalse((0 until cats.length()).any { cats.getJSONObject(it).getString("id") == "list:Gone" }) // a list with nothing left is not shown
    }

    @Test fun favouritesComeFirstAndSwitchedOffIsEmpty() {
        assertEquals(listOf("Two", "One"), source("1", fav = setOf("iptv:11")).channels().map { it.getString("title") })
        assertTrue(source(on = false).channels().isEmpty()); assertNull(source(on = false).source())
    }

    @Test fun guideRowsCarryTheProvidersNowAndNext() {
        val rows = source("1").guideRows(900, 3000, 1, 0, 60)
        assertEquals(2, rows.size)
        val a = rows[0].getJSONArray("airings")
        assertEquals(1, a.length()); assertEquals("Show", a.getJSONObject(0).optString("title"))
        assertEquals(1000L, a.getJSONObject(0).optLong("liveStartsAt"))
    }

    @Test fun tuneBuildsTheStreamAddressAndIsMarkedFree() {
        val out = source("1").tune(JSONObject().put("channelId", "10"))
        assertEquals("http://h:80/live/u/p/10.m3u8", out.getString("src")); assertTrue(out.getBoolean("free")); assertTrue(out.getBoolean("live"))
        assertEquals("live:iptv:10", out.getJSONObject("item").getString("ratingKey"))
        assertFalse(calls.any { "/live/u/p/" in it && "player_api" !in it }) // tuning never opens the stream
    }
}
