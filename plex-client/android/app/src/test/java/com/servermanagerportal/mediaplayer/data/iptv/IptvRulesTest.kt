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

    @Test fun duplicatesCollapseKeepingTheBestOrLowestQualityWhateverTheOrderOfRules() {
        val c = listOf(LiveCategory("1", "News"), LiveCategory("2", "Other"))
        val l = listOf(ch(1, "UK| BBC One HD", "1"), ch(2, "UK| BBC One 4K", "1"), ch(3, "BBC One SD", "1"), ch(4, "ITV", "1"), ch(5, "BBC One HD", "2"))
        val best = IptvRules.apply(c, l, listOf(rule(IptvRule.STRIP_QUALITY), rule(IptvRule.DEDUPE))) // names lose their tags first, the choice still uses the originals
        assertEquals(listOf(2L, 4L, 5L), best.channels.map { it.streamId }) // another category keeps its own copy
        val low = IptvRules.apply(c, l, listOf(rule(IptvRule.DEDUPE, "keep" to "lowest")))
        assertEquals(listOf(3L, 4L, 5L), low.channels.map { it.streamId })
    }

    @Test fun itemEditsAreRulesOfTheirOwnKind() {
        val c = listOf(LiveCategory("1", "A")); val l = listOf(ch(1, "One", "1"), ch(2, "Two", "1"))
        var rules = IptvItemEdits.hide(emptyList(), "live", 1); rules = IptvItemEdits.rename(rules, "live", 2, "Deux"); rules = IptvItemEdits.hide(rules, "live", 1)
        assertEquals(2, rules.size); assertEquals(1, rules[0].params.getJSONArray("ids").length())
        assertEquals(listOf("Deux"), IptvRules.apply(c, l, rules).channels.map { it.name })
        assertEquals(listOf("One", "Two"), IptvRules.apply(c, l, rules, "movies").channels.map { it.name }) // a live edit never touches films
        assertEquals(listOf("Two"), IptvRules.apply(c, l, IptvItemEdits.rename(rules, "live", 2, "")).channels.map { it.name })
    }

    @Test fun categoriesCanBeRenamed() {
        val out = IptvRules.apply(listOf(LiveCategory("1", "news")), listOf(ch(1, "a", "1")), listOf(rule(IptvRule.RENAME_CATEGORY, "from" to "NEWS", "to" to "Headlines")))
        assertEquals(listOf("Headlines"), out.categories.map { it.name })
    }

    @Test fun listsAndTheSharedFileRoundTrip() {
        val m = HashMap<String, String>()
        val s = object : com.servermanagerportal.mediaplayer.data.KeyValueWriter { override fun get(key: String) = m[key]; override fun put(key: String, value: String) { m[key] = value }; override fun remove(key: String) { m.remove(key) } }
        val l = IptvLists(s, "a"); l.add("Kids", 7); l.add("Kids", 7); l.add("News", 9); l.remove("News", 9)
        assertEquals(listOf("Kids", "News"), l.names()); assertEquals(listOf(7L), l.ids("Kids")); assertTrue(l.ids("News").isEmpty())
        l.rename("Kids", "Little"); assertEquals(listOf(7L), l.ids("Little")); l.delete("News"); assertEquals(listOf("Little"), l.names())
        val text = IptvSorterFile.encode(listOf(rule(IptvRule.HIDE_CATEGORY, "match" to "xxx")), l.toJson())
        assertFalse(text.contains("http")) // no server address in it
        val back = IptvSorterFile.decode(text)!!
        assertEquals("xxx", back.first[0].params.getString("match")); assertEquals(1, back.second.getJSONArray("Little").length())
        assertNull(IptvSorterFile.decode("{}")); assertNull(IptvSorterFile.decode("nope"))
    }

    @Test fun rulesRoundTripAsJson() {
        val rules = listOf(rule(IptvRule.HIDE_CATEGORY, "match" to "kids"), IptvRule(IptvRule.TIDY, JSONObject(), false))
        val back = IptvRule.listFromJson(IptvRule.listToJson(rules))
        assertEquals(2, back.size); assertEquals("kids", back[0].params.getString("match")); assertFalse(back[1].enabled)
        assertTrue(IptvRule.listFromJson("not json").isEmpty())
    }
}
