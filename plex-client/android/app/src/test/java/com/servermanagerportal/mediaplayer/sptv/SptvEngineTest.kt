package com.servermanagerportal.mediaplayer.sptv

import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SptvEngineTest {
    private val H = SptvEngine.HOUR_MS
    private val T0 = 1_800_000_000_000L - (1_800_000_000_000L % SptvEngine.SLOT_MS) + 7 * 60_000L // a few minutes past a half hour

    private fun eps(show: String, seasons: Int = 2, per: Int = 5, mins: Long = 30): List<Item> =
        (1..seasons).flatMap { s -> (1..per).map { e -> Item("$show-S${s}E$e", "srv", "Ep $e", show, s, e, mins * 60_000L, addedAtMs = (s * 100 + e).toLong()) } }

    private class Lib(val tracks: MutableMap<String, List<Item>>, val fill: List<Item> = emptyList()) : SptvLibrary {
        override fun items(track: Track) = tracks[track.id].orEmpty()
        override fun fillers(channel: Channel) = fill
    }

    private fun channel(vararg tracks: Track, fillers: Boolean = false, pick: PickMode = PickMode.ROTATION, seed: Long = 42L) =
        Channel("ch", "Test", 1, tracks.toList(), pick, fillers, seed = seed)

    private fun programmes(s: ChannelState) = s.programmes.filter { it.kind == Kind.PROGRAMME }

    /** Each track's titles in guide order must follow its own list: the next one, wrapping at the end. */
    private fun assertInOrder(lib: Lib, s: ChannelState) {
        for ((id, items) in lib.tracks) {
            val seen = programmes(s).filter { it.trackId == id }.map { p -> items.indexOfFirst { it.key == p.key } }
            for (i in 1 until seen.size) assertEquals("track $id at $i", (seen[i - 1] + 1) % items.size, seen[i])
        }
    }

    @Test fun interleavedShowsEachFollowTheirOwnOrder() {
        val lib = Lib(mutableMapOf("A" to eps("A"), "B" to eps("B"), "C" to eps("C")))
        val ch = channel(Track("A"), Track("B"), Track("C"))
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        assertTrue(programmes(s).size >= 24)
        assertInOrder(lib, s)
        assertEquals(setOf("A", "B", "C"), programmes(s).map { it.trackId }.toSet())
    }

    @Test fun sameShowNeverTwiceInARowWhenThereAreOthers() {
        val lib = Lib(mutableMapOf("A" to eps("A"), "B" to eps("B"), "C" to eps("C")))
        for (mode in PickMode.values()) {
            val ch = channel(Track("A"), Track("B", weight = 3), Track("C"), pick = mode)
            val p = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state)
            for (i in 1 until p.size) assertNotEquals("$mode at $i", p[i - 1].trackId, p[i].trackId)
        }
    }

    @Test fun oneTrackMayRepeatItself() {
        val lib = Lib(mutableMapOf("A" to eps("A")))
        val ch = channel(Track("A"))
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        assertTrue(programmes(s).size > 10)
        assertInOrder(lib, s)
    }

    @Test fun rotationGivesEveryShowOnceEachRound() {
        val lib = Lib(mutableMapOf("A" to eps("A"), "B" to eps("B"), "C" to eps("C"), "D" to eps("D")))
        val ch = channel(Track("A"), Track("B"), Track("C"), Track("D"))
        val ids = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).map { it.trackId }
        // the back-to-back rule can move a show across a round boundary, so each window of 8 holds every show at least once
        for (w in 0..(ids.size - 8)) assertEquals(setOf("A", "B", "C", "D"), ids.subList(w, w + 8).toSet())
    }

    @Test fun weightsMakeAShowComeUpMoreOften() {
        val lib = Lib(mutableMapOf("A" to eps("A", 20, 10), "B" to eps("B", 20, 10)))
        val ch = channel(Track("A", weight = 2), Track("B"))
        val ids = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0 + 0).state).map { it.trackId }
        // two tracks cannot alternate and keep a 2:1 ratio without the back-to-back rule giving way, so just check A is not rarer than B
        assertTrue(ids.count { it == "A" } >= ids.count { it == "B" })
    }

    @Test fun horizonIsTwelveHoursThenGrowsBySixWhenItShrinks() {
        val lib = Lib(mutableMapOf("A" to eps("A", 10, 10), "B" to eps("B", 10, 10)))
        val ch = channel(Track("A"), Track("B"))
        val s1 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        assertTrue(s1.endMs - T0 >= 12 * H)
        assertFalse(SptvEngine.needsExtension(s1, T0))
        // nothing to do while 12 hours remain
        val same = SptvEngine.extend(ch, lib, s1, T0 + 10 * 60_000)
        assertTrue(same.added.isEmpty())
        // 7 hours later only 5 remain: six more hours are added
        assertTrue(SptvEngine.needsExtension(s1, T0 + 7 * H))
        val s2 = SptvEngine.extend(ch, lib, s1, T0 + 7 * H)
        assertTrue(s2.state.endMs - s1.endMs >= 6 * H)
        assertTrue(s2.state.endMs - (T0 + 7 * H) >= 12 * H)
        assertInOrder(lib, s2.state)
    }

    @Test fun guideIsOneUnbrokenTimeline() {
        val lib = Lib(mutableMapOf("A" to eps("A"), "B" to eps("B")), fill = listOf(Item("t1", "srv", "T1", "", 0, 0, 120_000), Item("t2", "srv", "T2", "", 0, 0, 90_000), Item("t3", "srv", "T3", "", 0, 0, 200_000)))
        val ch = channel(Track("A"), Track("B"), fillers = true)
        val s1 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val s2 = SptvEngine.extend(ch, lib, s1, T0 + 8 * H).state
        for (i in 1 until s2.programmes.size) assertEquals(s2.programmes[i - 1].endMs, s2.programmes[i].startMs)
    }

    @Test fun fillersFollowEveryProgrammeAndNeverRepeatBackToBack() {
        val fill = (1..6).map { Item("t$it", "srv", "T$it", "", 0, 0, (60 + it * 20) * 1000L) }
        val lib = Lib(mutableMapOf("A" to eps("A"), "B" to eps("B")), fill)
        val ch = channel(Track("A"), Track("B"), fillers = true)
        val p = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state.programmes
        assertEquals(Kind.PROGRAMME, p.first().kind)
        for (i in 1 until p.size) {
            if (p[i].kind == Kind.PROGRAMME) assertEquals(Kind.FILLER, p[i - 1].kind)
            if (p[i].kind == Kind.FILLER && p[i - 1].kind == Kind.FILLER) assertNotEquals(p[i - 1].key, p[i].key)
        }
        // a break is at least the minimum length, unless the pool ran out of items
        var i = 0
        while (i < p.size) {
            if (p[i].kind == Kind.FILLER) {
                var j = i; var total = 0L
                while (j < p.size && p[j].kind == Kind.FILLER) { total += p[j].endMs - p[j].startMs; j++ }
                assertTrue("break of $total", total >= ch.breakMinMs)
                i = j
            } else i++
        }
    }

    @Test fun noFillersWhenOffOrWhenThereAreNone() {
        val lib = Lib(mutableMapOf("A" to eps("A")), fill = listOf(Item("t1", "srv", "T", "", 0, 0, 100_000)))
        val off = channel(Track("A"), fillers = false)
        assertTrue(SptvEngine.extend(off, lib, ChannelState.fresh(off), T0).state.programmes.none { it.kind == Kind.FILLER })
        val none = channel(Track("A"), fillers = true)
        assertTrue(SptvEngine.extend(none, Lib(mutableMapOf("A" to eps("A"))), ChannelState.fresh(none), T0).state.programmes.none { it.kind == Kind.FILLER })
    }

    @Test fun sameSeedAndStateGiveTheSameGuide() {
        val lib = Lib(mutableMapOf("A" to eps("A"), "B" to eps("B"), "C" to eps("C")), fill = listOf(Item("t1", "srv", "T1", "", 0, 0, 120_000), Item("t2", "srv", "T2", "", 0, 0, 100_000)))
        val ch = channel(Track("A"), Track("B"), Track("C"), fillers = true)
        val a = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val b = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        assertEquals(a, b)
        val ch7 = channel(Track("A"), Track("B"), Track("C"), fillers = true, seed = 7)
        assertNotEquals(a.programmes.map { it.key }, SptvEngine.extend(ch7, lib, ChannelState.fresh(ch7), T0).state.programmes.map { it.key })
    }

    @Test fun savingAndReloadingMidwayChangesNothing() {
        val lib = Lib(mutableMapOf("A" to eps("A", 4, 6), "B" to eps("B", 4, 6), "C" to eps("C", 4, 6)), fill = listOf(Item("t1", "srv", "T1", "", 0, 0, 120_000), Item("t2", "srv", "T2", "", 0, 0, 100_000), Item("t3", "srv", "T3", "", 0, 0, 80_000)))
        val ch = channel(Track("A", Order.SHUFFLE_BAG), Track("B"), Track("C", Order.SEQ_FROM_UNWATCHED), fillers = true)
        val first = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val continuous = SptvEngine.extend(ch, lib, first, T0 + 8 * H).state
        val reloaded = SptvJson.state(org.json.JSONObject(SptvJson.state(first).toString()))
        assertEquals(first, reloaded)
        assertEquals(continuous, SptvEngine.extend(ch, lib, reloaded, T0 + 8 * H).state)
        assertEquals(ch, SptvJson.channel(org.json.JSONObject(SptvJson.channel(ch).toString())))
    }

    @Test fun aShowPicksUpWhereItLeftOffAfterATopUp() {
        val lib = Lib(mutableMapOf("A" to eps("A", 5, 10), "B" to eps("B", 5, 10)))
        val ch = channel(Track("A"), Track("B"))
        val s1 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val lastA = programmes(s1).last { it.trackId == "A" }
        val s2 = SptvEngine.extend(ch, lib, s1, T0 + 8 * H).state
        val nextA = programmes(s2).first { it.trackId == "A" && it.startMs >= s1.endMs }
        val items = lib.tracks["A"]!!
        assertEquals((items.indexOfFirst { it.key == lastA.key } + 1) % items.size, items.indexOfFirst { it.key == nextA.key })
    }

    @Test fun randomStartVariesWithTheSeedThenFollowsOn() {
        val starts = (1L..30L).map { seed ->
            val lib = Lib(mutableMapOf("A" to eps("A", 4, 10)))
            val ch = channel(Track("A", Order.SEQ_RANDOM_START), seed = seed)
            val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
            assertInOrder(lib, s)
            programmes(s).first().key
        }
        assertTrue(starts.toSet().size > 5)
    }

    @Test fun fromStartAndFromUnwatched() {
        val items = eps("A", 1, 6).mapIndexed { i, it -> it.copy(watched = i < 3) }
        val lib = Lib(mutableMapOf("A" to items))
        val a = channel(Track("A", Order.SEQ_FROM_START))
        assertEquals("A-S1E1", programmes(SptvEngine.extend(a, lib, ChannelState.fresh(a), T0).state).first().key)
        val b = channel(Track("A", Order.SEQ_FROM_UNWATCHED))
        assertEquals("A-S1E4", programmes(SptvEngine.extend(b, lib, ChannelState.fresh(b), T0).state).first().key)
        val allSeen = Lib(mutableMapOf("A" to items.map { it.copy(watched = true) }))
        assertEquals("A-S1E1", programmes(SptvEngine.extend(b, allSeen, ChannelState.fresh(b), T0).state).first().key)
    }

    @Test fun shuffleBagAirsEverythingBeforeAnyRepeat() {
        val items = eps("A", 1, 8)
        val lib = Lib(mutableMapOf("A" to items))
        val ch = channel(Track("A", Order.SHUFFLE_BAG))
        val keys = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).map { it.key }
        assertTrue(keys.size >= 16)
        for (r in 0 until keys.size / 8) assertEquals(items.map { it.key }.toSet(), keys.subList(r * 8, r * 8 + 8).toSet())
        for (i in 1 until keys.size) assertNotEquals(keys[i - 1], keys[i])
    }

    @Test fun randomOrderNeverRepeatsTheSameTitleInARow() {
        val lib = Lib(mutableMapOf("A" to eps("A", 1, 4)))
        val ch = channel(Track("A", Order.RANDOM))
        val keys = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).map { it.key }
        for (i in 1 until keys.size) assertNotEquals(keys[i - 1], keys[i])
        assertTrue(keys.toSet().size > 1)
    }

    @Test fun newestAndOldestFirstFollowTheAddedDate() {
        val lib = Lib(mutableMapOf("A" to eps("A", 1, 4)))
        val n = channel(Track("A", Order.NEWEST_FIRST))
        assertEquals(listOf("A-S1E4", "A-S1E3", "A-S1E2", "A-S1E1", "A-S1E4"), programmes(SptvEngine.extend(n, lib, ChannelState.fresh(n), T0).state).take(5).map { it.key })
        val o = channel(Track("A", Order.OLDEST_FIRST))
        assertEquals(listOf("A-S1E1", "A-S1E2"), programmes(SptvEngine.extend(o, lib, ChannelState.fresh(o), T0).state).take(2).map { it.key })
    }

    @Test fun wrapsAtTheEndOrDropsTheShow() {
        val lib = Lib(mutableMapOf("A" to eps("A", 1, 3), "B" to eps("B", 1, 40)))
        val wrap = channel(Track("A", Order.SEQ_FROM_START), Track("B", Order.SEQ_FROM_START))
        val w = programmes(SptvEngine.extend(wrap, lib, ChannelState.fresh(wrap), T0).state).filter { it.trackId == "A" }.map { it.key }
        assertEquals(listOf("A-S1E1", "A-S1E2", "A-S1E3", "A-S1E1"), w.take(4))
        val drop = channel(Track("A", Order.SEQ_FROM_START, atEnd = AtEnd.DROP), Track("B", Order.SEQ_FROM_START))
        val d = SptvEngine.extend(drop, lib, ChannelState.fresh(drop), T0).state
        assertEquals(3, programmes(d).count { it.trackId == "A" })
        assertTrue(programmes(d).count { it.trackId == "B" } > 10)
    }

    @Test fun aChannelWhoseEveryShowEndsStopsWithoutLooping() {
        val lib = Lib(mutableMapOf("A" to eps("A", 1, 3)))
        val ch = channel(Track("A", Order.SEQ_FROM_START, atEnd = AtEnd.DROP))
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        assertEquals(3, programmes(s).size)
        assertTrue(SptvEngine.extend(ch, lib, s, T0 + 20 * H).added.isEmpty())
    }

    @Test fun anEmptyOrMissingShowIsSkipped() {
        val lib = Lib(mutableMapOf("A" to emptyList(), "B" to eps("B")))
        val ch = channel(Track("A"), Track("B"))
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        assertTrue(programmes(s).isNotEmpty())
        assertTrue(programmes(s).all { it.trackId == "B" })
    }

    @Test fun aVanishedEpisodeCarriesOnFromItsPlace() {
        val full = eps("A", 1, 10)
        val lib = Lib(mutableMapOf("A" to full))
        val ch = channel(Track("A", Order.SEQ_FROM_START))
        val s1 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val last = programmes(s1).last().key
        val idx = full.indexOfFirst { it.key == last }
        lib.tracks["A"] = full.filter { it.key != last }
        val s2 = SptvEngine.extend(ch, lib, s1, T0 + 8 * H).state
        val first = programmes(s2).first { it.startMs >= s1.endMs }
        assertEquals(lib.tracks["A"]!![minOf(idx, lib.tracks["A"]!!.size - 1)].key, first.key)
    }

    @Test fun newEpisodesAreReachedWhenTheShowGetsThere() {
        val lib = Lib(mutableMapOf("A" to eps("A", 1, 3)))
        val ch = channel(Track("A", Order.SEQ_FROM_START))
        val s1 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0 + 0).state
        val last = programmes(s1).last().key
        lib.tracks["A"] = eps("A", 1, 8)
        val s2 = SptvEngine.extend(ch, lib, s1, T0 + 8 * H).state
        val after = programmes(s2).first { it.startMs >= s1.endMs }.key
        val n = lib.tracks["A"]!!
        assertEquals(n[(n.indexOfFirst { it.key == last } + 1) % n.size].key, after)
    }

    @Test fun aStaleGuideRestartsAtTheCurrentHalfHourKeepingEachPlace() {
        val lib = Lib(mutableMapOf("A" to eps("A", 5, 10), "B" to eps("B", 5, 10)))
        val ch = channel(Track("A"), Track("B"))
        val s1 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val lastA = programmes(s1).last { it.trackId == "A" }.key
        val later = T0 + 5 * 24 * H + 11 * 60_000
        val s2 = SptvEngine.extend(ch, lib, s1, later).state
        val firstNew = s2.programmes.first { it.endMs > later - SptvEngine.KEEP_PAST_MS }
        assertEquals(SptvEngine.floorSlot(later), firstNew.startMs)
        assertTrue(s2.programmes.none { it.endMs <= later - SptvEngine.KEEP_PAST_MS })
        val items = lib.tracks["A"]!!
        val nextA = programmes(s2).first { it.trackId == "A" }.key
        assertEquals((items.indexOfFirst { it.key == lastA } + 1) % items.size, items.indexOfFirst { it.key == nextA })
    }

    @Test fun onNowGivesTheEntryAndTheOffsetIntoIt() {
        val lib = Lib(mutableMapOf("A" to eps("A")))
        val ch = channel(Track("A"))
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val (p, off) = SptvEngine.onNow(s, T0)!!
        assertTrue(p.startMs <= T0 && T0 < p.endMs)
        assertEquals(T0 - p.startMs, off)
        assertEquals(p.endMs, SptvEngine.upNext(s, T0, 2).first().startMs)
        assertEquals(null, SptvEngine.onNow(s, s.endMs + 1))
    }

    @Test fun pastEntriesAreDroppedAfterSixHours() {
        val lib = Lib(mutableMapOf("A" to eps("A", 10, 10)))
        val ch = channel(Track("A"))
        val s1 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val s2 = SptvEngine.extend(ch, lib, s1, T0 + 9 * H).state
        assertTrue(s2.programmes.none { it.endMs <= T0 + 9 * H - SptvEngine.KEEP_PAST_MS })
        assertTrue(s2.programmes.any { it.startMs <= T0 + 9 * H })
    }

    @Test fun titlesWithNoLengthAreNeverScheduled() {
        val broken = eps("A", 1, 3).map { it.copy(durationMs = 0) } + eps("B", 1, 3)
        val lib = Lib(mutableMapOf("A" to broken))
        val ch = channel(Track("A", Order.SEQ_FROM_START))
        assertTrue(programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).all { it.key.startsWith("B-") })
    }

    @Test fun programmesCarryTheirServerAndSeason() {
        val lib = Lib(mutableMapOf("A" to listOf(Item("k1", "serverX", "Pilot", "Show", 2, 3, 1_800_000))))
        val ch = channel(Track("A"))
        val p = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).first()
        assertEquals("serverX", p.serverId); assertEquals(2, p.season); assertEquals(3, p.episode); assertEquals("Show", p.showTitle)
    }

    private class Mem : KeyValueWriter {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    @Test fun storeKeepsChannelsAndGuidesPerProfile() {
        val kv = Mem()
        val a = SptvStore(kv, "profileA"); val b = SptvStore(kv, "profileB")
        val ch = channel(Track("A"), Track("B"))
        a.save(ch); a.save(ch.copy(name = "Renamed")); b.save(ch.copy(id = "other"))
        assertEquals(listOf("Renamed"), a.channels().map { it.name })
        assertEquals(listOf("other"), b.channels().map { it.id })
        val lib = Lib(mutableMapOf("A" to eps("A"), "B" to eps("B")))
        val s = SptvEngine.extend(ch, lib, a.state(ch), T0).state
        a.saveState(ch, s)
        assertEquals(s, a.state(ch))
        a.reset(ch)
        assertEquals(ChannelState.fresh(ch), a.state(ch))
        a.saveState(ch, s); a.delete(ch.id)
        assertTrue(a.channels().isEmpty()); assertEquals(ChannelState.fresh(ch), a.state(ch))
        kv.put("smp.native.sptv.v1:profileA:channels", "not json")
        assertTrue(a.channels().isEmpty())
    }

    private fun entry(key: String, startMin: Long, lenMin: Long, kind: Kind = Kind.PROGRAMME) =
        Programme("ch", T0 + startMin * 60_000, T0 + (startMin + lenMin) * 60_000, kind, key, "srv", "t", key, "S", 1, 1)

    private fun guide() = ChannelState(1L, programmes = listOf(entry("a", 0, 30), entry("t1", 30, 3, Kind.FILLER), entry("b", 33, 30), entry("c", 63, 30)), endMs = T0 + 93 * 60_000)

    @Test fun afterAProgrammeTheNextEntryPlaysFromItsBeginning() {
        val s = guide()
        // a finishes a minute early: the filler that follows is next, from its start
        assertEquals("t1" to 0L, SptvEngine.nextAfter(s, "a", T0 + 29 * 60_000)!!.let { it.first.key to it.second })
        // the filler ends on time: b from the start
        assertEquals("b" to 0L, SptvEngine.nextAfter(s, "t1", T0 + 33 * 60_000)!!.let { it.first.key to it.second })
        // a minute and a half late is still on time
        assertEquals("b" to 0L, SptvEngine.nextAfter(s, "t1", T0 + 34 * 60_000 + 30_000)!!.let { it.first.key to it.second })
    }

    @Test fun afterALongPauseTheViewerJoinsWhereTheGuideIs() {
        val s = guide()
        val (p, off) = SptvEngine.nextAfter(s, "t1", T0 + 33 * 60_000 + 12 * 60_000)!!
        assertEquals("b", p.key); assertEquals(12 * 60_000L, off)
    }

    @Test fun entriesAlreadyOverArePassedAndTheEndOfTheGuideGivesNothing() {
        val s = guide()
        assertEquals("c", SptvEngine.nextAfter(s, "t1", T0 + 33 * 60_000 + 29 * 60_000 + 30_000)!!.first.key) // b has under a minute left: c
        assertEquals(null, SptvEngine.nextAfter(s, "c", T0 + 93 * 60_000))
        assertEquals(null, SptvEngine.nextAfter(s, "b", T0 + 100 * 60_000))
    }

    @Test fun anUnknownEndedKeyFallsBackToWhatStartsNext() {
        val s = guide()
        assertEquals("b", SptvEngine.nextAfter(s, "missing", T0 + 31 * 60_000)!!.first.key)
    }

    @Test fun anEntryThatPlayedEarlyDoesNotComeRoundAgain() {
        // "a" was skipped to its end well before 30 min: the trailer is not on the clock yet, and when it ends "b" follows (not the trailer again)
        val s = guide()
        assertEquals("b", SptvEngine.nextAfter(s, "t1", T0 + 20 * 60_000)!!.first.key)
        assertEquals("t1", SptvEngine.nextAfter(s, "a", T0 + 20 * 60_000)!!.first.key)
    }

    private fun trailers(vararg secs: Long) = secs.mapIndexed { i, sec -> Item("t$i", "srv", "Trailer $i", "", 0, 0, sec * 1000) }

    @Test fun timeSlotsStartOnTheHalfHourAndTrailersFillTheGap() {
        val lib = Lib(mutableMapOf("A" to eps("A", mins = 22)), fill = trailers(60, 90, 120, 45))
        val ch = channel(Track("A"), fillers = true).copy(slots = true)
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val progs = programmes(s)
        assertTrue(progs.size > 10)
        // the first starts at the current half hour; every later one on a half hour
        for (p in progs) assertEquals("start of ${p.key}", 0L, p.startMs % SptvEngine.SLOT_MS)
        // the break between two programmes is made of trailers and never spills past the next start
        val fillers = s.programmes.filter { it.kind == Kind.FILLER }
        assertTrue(fillers.isNotEmpty())
        for (i in 1 until s.programmes.size) assertTrue(s.programmes[i - 1].endMs <= s.programmes[i].startMs)
        val firstGap = progs[1].startMs - progs[0].endMs
        assertEquals(8L * 60_000, firstGap) // 30 - 22 minutes
        val filled = s.programmes.filter { it.kind == Kind.FILLER && it.startMs >= progs[0].endMs && it.endMs <= progs[1].startMs }.sumOf { it.endMs - it.startMs }
        assertTrue("trailers filled $filled of $firstGap", filled > firstGap - 60_000)
    }

    @Test fun timeSlotsWithNoTrailersJustRunBackToBack() {
        val lib = Lib(mutableMapOf("A" to eps("A", mins = 22)))
        val ch = channel(Track("A"), fillers = true).copy(slots = true)
        val p = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state)
        assertEquals(p[0].endMs, p[1].startMs)
    }

    @Test fun anExactHalfHourEpisodeLeavesNoGap() {
        val lib = Lib(mutableMapOf("A" to eps("A", mins = 30)), fill = trailers(60))
        val ch = channel(Track("A"), fillers = true).copy(slots = true)
        val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        assertTrue(s.programmes.none { it.kind == Kind.FILLER })
    }

    @Test fun slotSettingSurvivesSaving() {
        val ch = channel(Track("A"), fillers = true).copy(slots = true)
        assertTrue(SptvJson.channel(SptvJson.channel(ch)).slots)
    }

    @Test fun everyShowInAMixStartsAtItsOwnRandomEpisode() {
        val starts = (1L..20L).map { seed ->
            val lib = Lib(mutableMapOf("A" to eps("A", 5, 10), "B" to eps("B", 6, 8), "C" to eps("C", 3, 12), "D" to eps("D", 4, 9)))
            val ch = channel(Track("A"), Track("B"), Track("C"), Track("D"), seed = seed)
            val s = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
            assertInOrder(lib, s)
            programmes(s).groupBy { it.trackId }.map { (k, v) -> k to v.first().key.substringAfter("-") }.toMap()
        }
        for (show in listOf("A", "B", "C", "D")) assertTrue("show $show", starts.map { it[show] }.toSet().size > 5)
        assertTrue(starts.any { it.values.toSet().size > 1 }) // one show's start does not decide the others
    }

    @Test fun skipWatchedLeavesWatchedTitlesOut() {
        val items = eps("A", 1, 6).mapIndexed { i, it -> it.copy(watched = i < 3) }
        val lib = Lib(mutableMapOf("A" to items))
        val ch = channel(Track("A", Order.SEQ_FROM_START)).copy(hideWatched = true)
        val keys = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).map { it.key }.toSet()
        assertEquals(setOf("A-S1E4", "A-S1E5", "A-S1E6"), keys)
        val all = channel(Track("A", Order.SEQ_FROM_START)).copy(hideWatched = true)
        val seen = Lib(mutableMapOf("A" to items.map { it.copy(watched = true) }))
        assertTrue(programmes(SptvEngine.extend(all, seen, ChannelState.fresh(all), T0).state).isEmpty())
    }

    @Test fun aHeavierShowComesUpMoreOften() {
        val lib = Lib(mutableMapOf("A" to eps("A", 4, 10), "B" to eps("B", 4, 10), "C" to eps("C", 4, 10)))
        val ch = channel(Track("A", weight = 4), Track("B", weight = 1), Track("C", weight = 1), pick = PickMode.RANDOM)
        val p = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state)
        assertTrue(p.count { it.trackId == "A" } > p.count { it.trackId == "B" })
        assertTrue(p.count { it.trackId == "A" } > p.count { it.trackId == "C" })
    }

    @Test fun blockSizeStaysOnAShowForEpisodesOrMinutes() {
        val lib = Lib(mutableMapOf("A" to eps("A", 4, 30), "B" to eps("B", 4, 30)))
        val byEp = channel(Track("A"), Track("B")).copy(blockEpisodes = 3)
        val p = programmes(SptvEngine.extend(byEp, lib, ChannelState.fresh(byEp), T0).state).map { it.trackId }
        val runs = p.fold(mutableListOf<Pair<String, Int>>()) { acc, t -> if (acc.isNotEmpty() && acc.last().first == t) acc[acc.size - 1] = t to acc.last().second + 1 else acc.add(t to 1); acc }
        assertTrue(runs.dropLast(1).all { it.second == 3 })
        val byMin = channel(Track("A"), Track("B")).copy(blockMinutes = 60)
        val q = programmes(SptvEngine.extend(byMin, lib, ChannelState.fresh(byMin), T0).state)
        assertTrue(q.take(2).all { it.trackId == q[0].trackId })
        assertTrue(q[2].trackId != q[0].trackId)
    }

    private fun films(vararg f: Triple<String, String, Double>) = f.mapIndexed { i, (t, rel, r) -> Item("F$i", "srv", t, t, 0, 0, (60 + i * 10) * 60_000L, released = rel, rating = r) }

    @Test fun filmOrdersBySortKey() {
        val lib = Lib(mutableMapOf("F" to films(Triple("Beta", "2001-05-01", 6.0), Triple("alpha", "1999-01-01", 9.0), Triple("Gamma", "2010-03-03", 7.5))))
        fun first(o: Order): List<String> {
            val ch = channel(Track("F", o))
            return programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).take(3).map { it.title }
        }
        assertEquals(listOf("Gamma", "Beta", "alpha"), first(Order.RELEASE_NEWEST))
        assertEquals(listOf("alpha", "Beta", "Gamma"), first(Order.RELEASE_OLDEST))
        assertEquals(listOf("alpha", "Beta", "Gamma"), first(Order.ALPHABETICAL))
        assertEquals(listOf("alpha", "Gamma", "Beta"), first(Order.BEST_RATED))
        assertEquals(listOf("Beta", "alpha", "Gamma"), first(Order.SHORTEST_FIRST))
    }

    @Test fun shuffleAgainKeepsTheGuideUpToNowAndChangesWhatComesNext() {
        val lib = Lib(mutableMapOf("A" to eps("A", 3, 20), "B" to eps("B", 3, 20)))
        val ch = channel(Track("A", Order.SHUFFLE_BAG), Track("B", Order.SHUFFLE_BAG), pick = PickMode.RANDOM)
        val s0 = SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state
        val now = T0 + 45 * 60_000L
        val (ch2, s1) = SptvEngine.shuffleAgain(ch, s0, now, 777L)!!
        val cur = SptvEngine.onNow(s0, now)!!.first
        assertEquals(cur.endMs, s1.endMs)
        assertTrue(s1.programmes.all { it.endMs <= cur.endMs })
        val s2 = SptvEngine.extend(ch2, lib, s1, now).state
        val before = s0.programmes.filter { it.startMs >= cur.endMs }.take(6).map { it.key }
        val after = s2.programmes.filter { it.startMs >= cur.endMs }.take(6).map { it.key }
        assertTrue(before != after)
        assertNull(SptvEngine.shuffleAgain(ch, ChannelState.fresh(ch), now, 1L))
    }

    private fun localMs(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long = java.util.Calendar.getInstance().also { it.clear(); it.set(y, mo - 1, d, h, mi, 0) }.timeInMillis

    @Test fun aTimeBlockOnlyPlaysItsOwnShows() {
        val lib = Lib(mutableMapOf("A" to eps("A", 3, 20), "B" to eps("B", 3, 20)))
        val ch = channel(Track("A"), Track("B")).copy(dayparts = listOf(Daypart(Days.ALL, 6 * 60, 12 * 60, listOf("A"))))
        val start = localMs(2026, 3, 2, 5, 0) // a Monday
        val p = programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), start).state)
        val morning = p.filter { SptvEngine.Sched.inPart(ch.dayparts[0], it.startMs) }
        assertTrue(morning.isNotEmpty() && morning.all { it.trackId == "A" })
        assertTrue(p.any { !SptvEngine.Sched.inPart(ch.dayparts[0], it.startMs) && it.trackId == "B" })
    }

    @Test fun aThemedNightUsesItsOwnSourceOnThatWeekdayOnly() {
        val lib = Lib(mutableMapOf("A" to eps("A", 3, 40), "M" to eps("M", 3, 40)))
        val friday = Days.bit(4)
        val ch = channel(Track("A"), Track("M")).copy(dayparts = listOf(Daypart(friday, 0, 1440, listOf("M"))))
        var st = ChannelState.fresh(ch)
        val t = localMs(2026, 3, 5, 12, 0) // a Thursday noon
        val seen = java.util.TreeMap<Long, Programme>()
        for (h in 0..48 step 6) { st = SptvEngine.extend(ch, lib, st, t + h * 3_600_000L).state; programmes(st).forEach { seen[it.startMs] = it } }
        val ps = seen.values.toList()
        val fri = ps.filter { it.startMs >= localMs(2026, 3, 6, 0, 0) && it.startMs < localMs(2026, 3, 7, 0, 0) }
        assertTrue(fri.isNotEmpty() && fri.all { it.trackId == "M" })
        assertTrue(ps.filter { it.startMs < localMs(2026, 3, 6, 0, 0) }.all { it.trackId == "A" })
    }

    @Test fun aPinnedShowStartsAtTheFirstChangeAfterItsTimeAndOnlyThen() {
        val lib = Lib(mutableMapOf("A" to eps("A", 3, 40), "N" to eps("N", 1, 40)))
        val ch = channel(Track("A"), Track("N")).copy(pins = listOf(Pin("N", Days.ALL, 18 * 60)))
        val start = localMs(2026, 3, 2, 9, 0)
        var st = ChannelState.fresh(ch)
        val seen = java.util.TreeMap<Long, Programme>()
        for (h in 0..30 step 6) { st = SptvEngine.extend(ch, lib, st, start + h * 3_600_000L).state; programmes(st).forEach { seen[it.startMs] = it } }
        val n = seen.values.filter { it.trackId == "N" }
        assertTrue(n.size >= 2)
        for (p in n) {
            val c = java.util.Calendar.getInstance().also { it.timeInMillis = p.startMs }
            val m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
            assertTrue("starts $m", m in (18 * 60)..(18 * 60 + 30)) // the programme on air at 18:00 ends within 30 minutes
        }
        assertEquals(n.size, n.map { java.util.Calendar.getInstance().also { c -> c.timeInMillis = it.startMs }.get(java.util.Calendar.DAY_OF_YEAR) }.distinct().size)
    }

    @Test fun repeatTheDayCopiesTheFirstFullDayToTheSameTimes() {
        val lib = Lib(mutableMapOf("A" to eps("A", 4, 40), "B" to eps("B", 4, 40)))
        val ch = channel(Track("A", Order.SHUFFLE_BAG), Track("B", Order.SHUFFLE_BAG), pick = PickMode.RANDOM).copy(repeatDay = true)
        val now = localMs(2026, 3, 2, 10, 0)
        var st = ChannelState.fresh(ch)
        val seen = java.util.TreeMap<Long, Programme>()
        for (d in 0..3) { val r = SptvEngine.extend(ch, lib, st, now + d * SptvEngine.DAY_MS); st = r.state; st.programmes.forEach { seen[it.startMs] = it }; r.added.forEach { seen[it.startMs] = it } }
        val m = st.templateStart
        assertTrue(m > 0 && st.template.isNotEmpty())
        val day1 = seen.values.filter { it.startMs >= m && it.startMs < m + SptvEngine.DAY_MS }.map { it.startMs - m to it.key }
        val day2 = seen.values.filter { it.startMs >= m + SptvEngine.DAY_MS && it.startMs < m + 2 * SptvEngine.DAY_MS }.map { it.startMs - m - SptvEngine.DAY_MS to it.key }
        assertTrue(day2.isNotEmpty())
        assertEquals(day1, day2)
        // no gaps or overlaps across the whole guide
        seen.values.zipWithNext().forEach { (a, b2) -> assertEquals(a.endMs, b2.startMs) }
    }

    @Test fun seasonOrdersKeepEpisodesInOrderWithinEachSeason() {
        val lib = Lib(mutableMapOf("A" to eps("A", 4, 3)))
        fun run(o: Order): List<Pair<Int, Int>> {
            val ch = channel(Track("A", o))
            return programmes(SptvEngine.extend(ch, lib, ChannelState.fresh(ch), T0).state).take(12).map { it.season to it.episode }
        }
        assertEquals(listOf(4, 4, 4, 3, 3, 3, 2, 2, 2, 1, 1, 1), run(Order.LATEST_SEASON_FIRST).map { it.first })
        val s = run(Order.SEASONS_SHUFFLED)
        assertEquals(listOf(1, 2, 3), s.take(3).map { it.second })
        assertEquals(4, s.map { it.first }.distinct().size)
        s.chunked(3).forEach { c -> assertEquals(1, c.map { it.first }.distinct().size); assertEquals(listOf(1, 2, 3), c.map { it.second }) }
    }
}
