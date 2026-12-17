package com.servermanagerportal.mediaplayer.data.iptv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class IptvRulesTest {
    private fun ch(id: Long, name: String, cat: String, epg: String = "x") = LiveChannel(id, id.toInt(), name, "", epg, cat, false, 0)
    private val cats = listOf(LiveCategory("1", "UK| NEWS FHD"), LiveCategory("2", "|DE| SPORT"), LiveCategory("3", "####### EVENTS #######"), LiveCategory("4", "XXX Adult"), LiveCategory("5", "Kids"))
    private val chans = listOf(
        ch(1, "UK| BBC One FHD", "1"), ch(2, "|UK| Sky   News ᴴᴰ", "1", ""), ch(3, "DE: Sport1 HD", "2"), ch(4, "[DE] EUROSPORT 4K", "2"),
        ch(5, "####### x #######", "1"), ch(6, "Hot channel", "4"), ch(7, "Cartoon Net", "5"), ch(8, "", "5"))
    private fun rule(type: String, vararg kv: Pair<String, Any>) = IptvRule(type, JSONObject().also { o -> kv.forEach { o.put(it.first, it.second) } })

    @Test fun separatorsAndEmptyNamesAlwaysGo() {
        val out = IptvRules.apply(cats, chans, emptyList())
        assertFalse(out.channels.any { it.name.startsWith("###") || it.name.isEmpty() }); assertFalse(out.categories.any { it.name.startsWith("###") })
    }

    @Test fun prefixesQualityAndSpacesAreCleaned() {
        val out = IptvRules.apply(cats, chans, listOf(rule(IptvRule.STRIP_PREFIX), rule(IptvRule.STRIP_QUALITY), rule(IptvRule.TIDY, "titleCase" to true)))
        assertEquals(listOf("BBC One", "Sky News", "Sport1", "Eurosport", "Hot Channel", "Cartoon Net"), out.channels.map { it.name })
        assertEquals(listOf("NEWS", "SPORT", "Kids"), out.categories.map { it.name }.filter { it != "XXX Adult" })
        assertEquals(4, out.effects[0])
    }

    @Test fun categoriesWithTheSameCleanedNameMerge() {
        val c = listOf(LiveCategory("1", "UK| NEWS"), LiveCategory("2", "DE| news"))
        val out = IptvRules.apply(c, listOf(ch(1, "a", "1"), ch(2, "b", "2")), listOf(rule(IptvRule.STRIP_PREFIX)))
        assertEquals(1, out.categories.size); assertEquals(setOf("1"), out.channels.map { it.categoryId }.toSet())
    }

    @Test fun hidingAndKeepingCategoriesTakesTheirChannels() {
        val hide = IptvRules.apply(cats, chans, listOf(rule(IptvRule.HIDE_CATEGORY, "match" to "xxx, sport")))
        assertEquals(listOf("UK| NEWS FHD", "Kids"), hide.categories.map { it.name }); assertEquals(3, hide.channels.size); assertEquals(3, hide.effects[0])
        val only = IptvRules.apply(cats, chans, listOf(rule(IptvRule.ONLY_CATEGORY, "match" to "news")))
        assertEquals(listOf("1"), only.categories.map { it.id }); assertEquals(2, only.channels.size)
    }

    @Test fun channelFiltersGuideAndRegex() {
        assertFalse(IptvRules.apply(cats, chans, listOf(rule(IptvRule.HIDE_NO_EPG))).channels.any { it.epgId.isEmpty() })
        val r = IptvRules.apply(cats, chans, listOf(rule(IptvRule.HIDE_CHANNEL, "match" to "(sky|bbc)", "regex" to true)))
        assertEquals(listOf(3L, 4L, 6L, 7L), r.channels.map { it.streamId })
        assertEquals(6, IptvRules.apply(cats, chans, listOf(rule(IptvRule.HIDE_CHANNEL, "match" to "([", "regex" to true))).channels.size) // a broken pattern matches nothing
    }

    @Test fun disabledRulesDoNothingAndOrderMatters() {
        val off = IptvRule(IptvRule.HIDE_CATEGORY, JSONObject().put("match", "kids"), enabled = false)
        assertEquals(6, IptvRules.apply(cats, chans, listOf(off)).channels.size)
        val a = IptvRules.apply(cats, chans, listOf(rule(IptvRule.STRIP_PREFIX), rule(IptvRule.HIDE_CHANNEL, "match" to "uk|")))
        assertTrue(a.channels.any { it.streamId == 1L }) // the prefix was gone before the filter ran
    }

    @Test fun pinAndSortCategories() {
        val pin = IptvRules.apply(cats, chans, listOf(rule(IptvRule.PIN_CATEGORY, "match" to "kids")))
        assertEquals("Kids", pin.categories.first().name)
        val byName = IptvRules.apply(cats, chans, listOf(rule(IptvRule.SORT_CATEGORIES, "by" to "name")))
        assertEquals(byName.categories.map { it.name }, byName.categories.map { it.name }.sortedBy { it.lowercase() })
    }

    @Test fun rulesRoundTripAsJson() {
        val rules = listOf(rule(IptvRule.HIDE_CATEGORY, "match" to "kids"), IptvRule(IptvRule.TIDY, JSONObject(), false))
        val back = IptvRule.listFromJson(IptvRule.listToJson(rules))
        assertEquals(2, back.size); assertEquals("kids", back[0].params.getString("match")); assertFalse(back[1].enabled)
        assertTrue(IptvRule.listFromJson("not json").isEmpty())
    }
}
