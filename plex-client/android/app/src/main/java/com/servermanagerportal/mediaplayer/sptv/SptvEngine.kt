package com.servermanagerportal.mediaplayer.sptv

/**
 * The SPTV schedule engine: turns a channel and its saved places into guide entries.
 *
 * - Deterministic: the same channel, saved state, library and clock always give the same entries.
 * - Stable: entries already in the guide are never changed; only new ones are added at the end.
 * - Always populated: [extend] keeps at least [HORIZON_MS] of guide ahead of "now", adding [CHUNK_MS] at a time.
 */
object SptvEngine {
    const val HOUR_MS = 3_600_000L
    const val HORIZON_MS = 12 * HOUR_MS
    const val CHUNK_MS = 6 * HOUR_MS
    const val KEEP_PAST_MS = 6 * HOUR_MS
    const val SLOT_MS = 30 * 60_000L
    /** A trailer or extra longer than this is not used as a break. */
    const val FILLER_MAX_ITEM_MS = 10 * 60_000L
    private const val MAX_STEPS = 4000

    class Result(val state: ChannelState, val added: List<Programme>)

    /** True when the guide is shorter than the horizon (or empty): time to [extend]. */
    fun needsExtension(state: ChannelState, nowMs: Long) = state.endMs < nowMs + HORIZON_MS

    /** The entry on air at [nowMs] and how far into it that is, or null (no guide, or a gap after a long pause). */
    fun onNow(state: ChannelState, nowMs: Long): Pair<Programme, Long>? =
        state.programmes.firstOrNull { it.startMs <= nowMs && nowMs < it.endMs }?.let { it to (nowMs - it.startMs) }

    /** A programme that carries on within this long of its scheduled start is played from its beginning; later than that, the viewer joins it where it is on air. */
    const val JOIN_TOLERANCE_MS = 5 * 60_000L
    /** An entry with less than this left when it would start counts as already aired. */
    const val SKIP_IF_LEFT_MS = 60_000L

    /**
     * What plays when the entry with [endedKey] has just finished: the entry after it in the guide, from its beginning when it is on time (or a
     * little late), or from where it is on air after a long pause; entries already over are passed. Null when the guide has nothing more.
     */
    fun nextAfter(state: ChannelState, endedKey: String?, nowMs: Long): Pair<Programme, Long>? {
        // An entry that played early (the viewer skipped ahead, or the one before it ran short) has not started on the clock yet:
        // it is the nearest one with that key still to come, not "nothing", or it would come round again.
        val ended = state.programmes.indexOfLast { it.key == endedKey && it.startMs <= nowMs }
            .takeIf { it >= 0 } ?: state.programmes.indexOfFirst { endedKey != null && it.key == endedKey && it.startMs > nowMs }
        var i = if (ended >= 0) ended + 1 else state.programmes.indexOfFirst { it.startMs > nowMs }
        while (i in state.programmes.indices) {
            val p = state.programmes[i]
            val late = nowMs - p.startMs
            if (late < p.endMs - p.startMs - SKIP_IF_LEFT_MS) return p to (if (late <= JOIN_TOLERANCE_MS) 0L else late)
            i++
        }
        return null
    }

    /** The entries starting after [nowMs], in order. */
    fun upNext(state: ChannelState, nowMs: Long, count: Int): List<Programme> =
        state.programmes.filter { it.startMs > nowMs }.take(count)

    fun floorSlot(ms: Long) = ms - Math.floorMod(ms, SLOT_MS)
    fun ceilSlot(ms: Long) = floorSlot(ms).let { if (it == ms) ms else it + SLOT_MS }
    /** A gap shorter than this is left empty rather than filled. */
    const val MIN_GAP_MS = 30_000L

    fun extend(channel: Channel, library: SptvLibrary, state: ChannelState, nowMs: Long): Result =
        if (channel.repeatDay) extendRepeating(channel, library, state, nowMs) else extendCore(channel, library, state, nowMs, 0L)

    const val DAY_MS = 24 * HOUR_MS

    /**
     * "Same day every day": the first full local day (midnight to midnight) is made like any guide and kept as a template; every later day is a
     * copy of it at the same times. The guide that comes before that first midnight is made normally.
     */
    private fun extendRepeating(channel: Channel, library: SptvLibrary, state: ChannelState, nowMs: Long): Result {
        var st = state
        val added = ArrayList<Programme>()
        if (st.template.isEmpty()) {
            val first = if (st.programmes.isEmpty()) floorSlot(nowMs) else st.programmes.first().startMs
            val m = Sched.midnightOnOrAfter(first)
            val dayEnd = m + DAY_MS
            val r = extendCore(channel, library, st, nowMs, dayEnd)
            if (r.state.endMs < dayEnd) return r // nothing could be scheduled yet
            val cut = r.state.programmes.filter { it.startMs < dayEnd }.map { if (it.endMs > dayEnd) it.copy(endMs = dayEnd) else it }
            val day = cut.filter { it.endMs > m }.map { it.copy(startMs = maxOf(it.startMs, m)) }
            st = r.state.copy(programmes = cut, endMs = dayEnd, template = day, templateStart = m)
            added.addAll(r.added.filter { it.startMs < dayEnd }.map { if (it.endMs > dayEnd) it.copy(endMs = dayEnd) else it })
        }
        val progs = ArrayList(st.programmes)
        var end = st.endMs
        while (end < nowMs + HORIZON_MS) {
            val shift = end - st.templateStart // a whole number of days
            val copy = st.template.map { it.copy(startMs = it.startMs + shift, endMs = it.endMs + shift) }
            progs.addAll(copy); added.addAll(copy)
            end += DAY_MS
        }
        return Result(st.copy(programmes = progs.filter { it.endMs > nowMs - KEEP_PAST_MS }, endMs = end), added)
    }

    private fun extendCore(channel: Channel, library: SptvLibrary, state: ChannelState, nowMs: Long, minEnd: Long): Result {
        val kept = state.programmes.filter { it.endMs > nowMs - KEEP_PAST_MS }
        if (state.endMs >= maxOf(nowMs + HORIZON_MS, minEnd)) return Result(state.copy(programmes = kept), emptyList())
        val gen = Gen(channel, library, state)
        var end = if (state.endMs < nowMs) floorSlot(nowMs) else state.endMs // a stale or empty guide starts at the current half hour
        var goal = end + CHUNK_MS
        while (goal < nowMs + HORIZON_MS || goal < minEnd) goal += CHUNK_MS
        val added = ArrayList<Programme>()
        var steps = 0
        while (end < goal && steps++ < MAX_STEPS) {
            val (track, item) = gen.next(end) ?: break
            added.add(entry(channel, Kind.PROGRAMME, item, track.id, end))
            end += item.durationMs
            if (channel.slots && channel.fillers) {
                // on the half hour: trailers fill what is left of the slot; with none to use, the next programme just follows
                val boundary = ceilSlot(end)
                val gap = boundary - end
                if (gap > 0) {
                    val fill = gen.fillGap(gap)
                    for (f in fill) { added.add(entry(channel, Kind.FILLER, f, "", end)); end += f.durationMs }
                    if (fill.isNotEmpty() || gap < MIN_GAP_MS) end = boundary
                }
            } else if (channel.fillers) for (f in gen.breakAfter()) {
                added.add(entry(channel, Kind.FILLER, f, "", end))
                end += f.durationMs
            }
        }
        val newEnd = if (added.isEmpty()) state.endMs else end
        return Result(gen.finish(state, kept + added, newEnd), added)
    }

    /**
     * "Shuffle again": a new seed and a new random run from the show on air onward. Everything already in the guide up to the end of the current
     * programme stays; places in sequential orders are kept, random bags start over. Null when nothing is on air (use a full reset then).
     */
    fun shuffleAgain(channel: Channel, state: ChannelState, nowMs: Long, seed: Long): Pair<Channel, ChannelState>? {
        val cur = onNow(state, nowMs)?.first ?: return null
        val again = channel.copy(seed = seed)
        val keep = state.programmes.filter { it.endMs <= cur.endMs }
        return again to state.copy(
            rng = seed, endMs = cur.endMs, programmes = keep, rotationBag = emptyList(), lastTrack = cur.trackId.ifEmpty { null },
            cursors = state.cursors.mapValues { (_, c) -> c.copy(bag = emptyList()) },
        )
    }

    private fun entry(channel: Channel, kind: Kind, item: Item, trackId: String, start: Long) = Programme(
        channelId = channel.id, startMs = start, endMs = start + item.durationMs, kind = kind, key = item.key, serverId = item.serverId,
        trackId = trackId, title = item.title, showTitle = item.showTitle, season = item.season, episode = item.episode, thumb = item.thumb, art = item.art,
    )

    /** Time-of-day rules in the device's local time. */
    object Sched {
        private fun cal(ms: Long) = java.util.Calendar.getInstance().also { it.timeInMillis = ms }
        private fun dayIndex(c: java.util.Calendar) = (c.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7 // Monday = 0

        fun inPart(p: Daypart, at: Long): Boolean {
            val c = cal(at)
            if (p.days and Days.bit(dayIndex(c)) == 0) return false
            val m = c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
            return if (p.startMin == p.endMin) true else if (p.startMin < p.endMin) m in p.startMin until p.endMin else m >= p.startMin || m < p.endMin
        }

        /** The most recent time at or before [at] that [pin] is due, within the last week, or null. */
        fun latestOccurrence(pin: Pin, at: Long): Long? {
            for (back in 0..7) {
                val c = cal(at)
                c.add(java.util.Calendar.DAY_OF_YEAR, -back)
                if (pin.days and Days.bit(dayIndex(c)) == 0) continue
                c.set(java.util.Calendar.HOUR_OF_DAY, pin.minute / 60); c.set(java.util.Calendar.MINUTE, pin.minute % 60)
                c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
                if (c.timeInMillis <= at) return c.timeInMillis
            }
            return null
        }

        fun midnightOnOrAfter(ms: Long): Long {
            val c = cal(ms)
            c.set(java.util.Calendar.HOUR_OF_DAY, 0); c.set(java.util.Calendar.MINUTE, 0); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0)
            if (c.timeInMillis < ms) c.add(java.util.Calendar.DAY_OF_YEAR, 1)
            return c.timeInMillis
        }
    }

    /** SplitMix64: a tiny generator whose whole state is one Long, so it can be saved and resumed exactly. */
    class Rng(var s: Long) {
        fun next(): Long {
            s += -0x61c8864680b583ebL
            var z = s
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }

        fun int(n: Int): Int = if (n <= 1) 0 else ((next() ushr 1) % n).toInt()
        fun long(n: Long): Long = if (n <= 1) 0 else (next() ushr 1) % n
        fun <T> shuffle(list: MutableList<T>) {
            for (i in list.size - 1 downTo 1) {
                val j = int(i + 1)
                val t = list[i]; list[i] = list[j]; list[j] = t
            }
        }
    }

    private class Gen(val channel: Channel, val library: SptvLibrary, state: ChannelState) {
        val rng = Rng(state.rng)
        val cursors = HashMap(state.cursors)
        val bag = ArrayList(state.rotationBag)
        var lastTrack: String? = state.lastTrack
        val recent = ArrayList(state.recentFillers)
        private val cache = HashMap<String, List<Item>>()
        // how long the show on air last has been running, read from the end of the guide so it survives a restart
        private var runCount = 0
        private var runMs = 0L
        init {
            for (p in state.programmes.asReversed()) {
                if (p.kind != Kind.PROGRAMME) continue
                if (p.trackId != state.lastTrack) break
                runCount++; runMs += p.endMs - p.startMs
            }
        }

        fun items(t: Track): List<Item> = cache.getOrPut(t.id) { library.items(t).filter { it.durationMs > 0 && !(channel.hideWatched && it.watched) } }

        private val pinDone = HashMap(state.pinDone)
        private val pinned = channel.pins.map { it.trackId }.toSet()

        private fun playable(t: Track) = cursors[t.id]?.ended != true && items(t).isNotEmpty()

        /** The shows that may play at [at]: not the pinned ones; inside a time block only that block's shows, between blocks only shows no block uses. */
        fun active(at: Long): List<Track> {
            var base = channel.tracks.filter { it.id !in pinned && playable(it) }
            val part = channel.dayparts.firstOrNull { Sched.inPart(it, at) }
            if (part != null) base.filter { it.id in part.trackIds }.let { if (it.isNotEmpty()) base = it }
            else { // between blocks: the shows that belong to no block (all of them when every show has a block)
                val inBlocks = channel.dayparts.flatMap { it.trackIds }.toSet()
                base.filter { it.id !in inBlocks }.let { if (it.isNotEmpty()) base = it }
            }
            return base.ifEmpty { channel.tracks.filter { playable(it) } } // a channel of only pinned shows still plays them
        }

        fun finish(old: ChannelState, programmes: List<Programme>, endMs: Long) = ChannelState(
            rng = rng.s, endMs = endMs, programmes = programmes, cursors = cursors.toMap(), rotationBag = bag.toList(),
            lastTrack = lastTrack, recentFillers = recent.toList(), template = old.template, templateStart = old.templateStart, pinDone = pinDone.toMap(),
        )

        private fun note(track: Track, item: Item) {
            if (track.id == lastTrack) { runCount++; runMs += item.durationMs } else { runCount = 1; runMs = item.durationMs }
            lastTrack = track.id
        }

        /** A show pinned to a time plays at the first programme change after that time, once each time. */
        private fun pinnedNow(at: Long): Pair<Track, Item>? {
            for ((idx, pin) in channel.pins.withIndex()) {
                val occ = Sched.latestOccurrence(pin, at) ?: continue
                val done = pinDone[idx]
                if (done == null) { pinDone[idx] = occ; continue } // a pin first met mid-day does not fire for a time already past
                if (occ <= done) continue
                pinDone[idx] = occ
                val t = channel.tracks.firstOrNull { it.id == pin.trackId }?.takeIf { playable(it) } ?: continue
                val item = nextItem(t) ?: continue
                note(t, item)
                return t to item
            }
            return null
        }

        /** The next programme starting at [at]: which track, then that track's next title. Null when nothing can be scheduled. */
        fun next(at: Long): Pair<Track, Item>? {
            pinnedNow(at)?.let { return it }
            var guard = channel.tracks.size + 1
            while (guard-- > 0) {
                val act = active(at)
                if (act.isEmpty()) return null
                val stay = act.firstOrNull { it.id == lastTrack }?.takeIf { blockOpen() }
                val track = stay ?: pickTrack(act)
                val item = nextItem(track)
                if (item != null) { note(track, item); return track to item }
                // the track just ended (DROP): choose again among those left
            }
            return null
        }

        /** True while the show on air is still inside its block (episodes or minutes in a row). */
        private fun blockOpen() = (channel.blockEpisodes > 0 && runCount < channel.blockEpisodes) ||
            (channel.blockEpisodes <= 0 && channel.blockMinutes > 0 && runMs < channel.blockMinutes * 60_000L)

        private fun pickTrack(act: List<Track>): Track {
            if (act.size == 1) return act[0]
            if (channel.pick == PickMode.RANDOM) {
                val pool = act.filter { it.id != lastTrack }.ifEmpty { act }
                var r = rng.int(pool.sumOf { maxOf(1, it.weight) })
                for (t in pool) { r -= maxOf(1, t.weight); if (r < 0) return t }
                return pool.last()
            }
            bag.removeAll { id -> act.none { it.id == id } }
            if (bag.isEmpty()) refill(act)
            var idx = bag.indexOfFirst { it != lastTrack }
            if (idx < 0) { refill(act); idx = bag.indexOfFirst { it != lastTrack } }
            if (idx < 0) idx = 0
            val id = bag.removeAt(idx)
            return act.first { it.id == id }
        }

        private fun refill(act: List<Track>) {
            val round = ArrayList<String>()
            for (t in act) repeat(maxOf(1, t.weight)) { round.add(t.id) }
            rng.shuffle(round)
            bag.addAll(round)
        }

        private fun nextItem(track: Track): Item? {
            val all = items(track)
            val cur = cursors[track.id] ?: Cursor()
            val sorted = when (track.order) {
                Order.NEWEST_FIRST -> all.sortedWith(compareByDescending<Item> { it.addedAtMs }.thenBy { it.key })
                Order.OLDEST_FIRST -> all.sortedWith(compareBy<Item> { it.addedAtMs }.thenBy { it.key })
                Order.RELEASE_NEWEST -> all.sortedWith(compareByDescending<Item> { it.released }.thenBy { it.key })
                Order.RELEASE_OLDEST -> all.sortedWith(compareBy<Item> { it.released.ifEmpty { "9999" } }.thenBy { it.key })
                Order.ALPHABETICAL -> all.sortedWith(compareBy<Item, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.key })
                Order.BEST_RATED -> all.sortedWith(compareByDescending<Item> { it.rating }.thenBy { it.key })
                Order.SHORTEST_FIRST -> all.sortedWith(compareBy<Item> { it.durationMs }.thenBy { it.key })
                Order.LATEST_SEASON_FIRST -> all.sortedWith(compareByDescending<Item> { it.season }.thenBy { it.episode }.thenBy { it.key })
                Order.SEASONS_SHUFFLED -> {
                    val seasons = all.map { it.season }.distinct().sorted().toMutableList()
                    Rng(channel.seed xor (track.id.hashCode().toLong() * -0x61c8864680b583ebL)).also { it.next() }.shuffle(seasons)
                    val rank = seasons.withIndex().associate { it.value to it.index }
                    all.sortedWith(compareBy<Item> { rank[it.season] ?: 0 }.thenBy { it.episode }.thenBy { it.key })
                }
                else -> all
            }
            when (track.order) {
                Order.RANDOM -> {
                    val pool = if (sorted.size > 1) sorted.filter { it.key != cur.lastKey } else sorted
                    val chosen = pool[rng.int(pool.size)]
                    cursors[track.id] = cur.copy(lastKey = chosen.key, index = sorted.indexOf(chosen))
                    return chosen
                }
                Order.SHUFFLE_BAG -> {
                    val valid = sorted.map { it.key }.toSet()
                    val bagKeys = cur.bag.filter { it in valid }.toMutableList()
                    if (bagKeys.isEmpty()) {
                        bagKeys.addAll(sorted.map { it.key })
                        rng.shuffle(bagKeys)
                        if (bagKeys.size > 1 && bagKeys[0] == cur.lastKey) { val t = bagKeys[0]; bagKeys[0] = bagKeys[1]; bagKeys[1] = t }
                    }
                    val key = bagKeys.removeAt(0)
                    val chosen = sorted.first { x -> x.key == key }
                    cursors[track.id] = cur.copy(lastKey = key, index = sorted.indexOf(chosen), bag = bagKeys)
                    return chosen
                }
                else -> Unit
            }
            val idx: Int = if (cur.lastKey == null) {
                when (track.order) {
                    Order.SEQ_RANDOM_START -> Rng(channel.seed xor (track.id.hashCode().toLong() * -0x61c8864680b583ebL)).also { it.next() }.int(sorted.size) // each show's own start, whatever else was drawn before
                    Order.SEQ_FROM_UNWATCHED -> sorted.indexOfFirst { !it.watched }.let { if (it < 0) 0 else it }
                    else -> 0
                }
            } else {
                val pos = sorted.indexOfFirst { it.key == cur.lastKey }
                val n = if (pos >= 0) pos + 1 else minOf(cur.index, sorted.size) // the title vanished: the one after it now sits in its place
                if (n >= sorted.size) {
                    if (track.atEnd == AtEnd.DROP) { cursors[track.id] = cur.copy(ended = true); return null }
                    0
                } else n
            }
            val chosen = sorted[idx]
            cursors[track.id] = cur.copy(lastKey = chosen.key, index = idx)
            return chosen
        }

        /** Trailers and extras, each fitting what is left, to fill [gapMs] as far as they can (what remains is under the shortest one). */
        fun fillGap(gapMs: Long): List<Item> {
            val pool = library.fillers(channel).filter { it.durationMs in 1..FILLER_MAX_ITEM_MS }
            if (pool.isEmpty()) return emptyList()
            val out = ArrayList<Item>()
            var left = gapMs
            while (out.size < 20) {
                val fit = pool.filter { it.durationMs <= left }
                if (fit.isEmpty()) break
                val last = out.lastOrNull()?.key
                val fresh = fit.filter { it.key !in recent && it.key != last }
                val cands = fresh.ifEmpty { fit.filter { it.key != last } }.ifEmpty { fit }
                val pick = cands[rng.int(cands.size)]
                out.add(pick); left -= pick.durationMs
                recent.add(pick.key)
                val keep = minOf(5, maxOf(0, pool.size - 1))
                while (recent.size > keep) recent.removeAt(0)
            }
            return out
        }

        /** A short run of trailers and extras, no repeat of a recent one, in the channel's break length. */
        fun breakAfter(): List<Item> {
            val pool = library.fillers(channel).filter { it.durationMs in 1..FILLER_MAX_ITEM_MS }
            if (pool.isEmpty()) return emptyList()
            val lo = channel.breakMinMs
            val target = lo + rng.long(maxOf(1L, channel.breakMaxMs - lo + 1))
            val out = ArrayList<Item>()
            var total = 0L
            while (total < target && out.size < 3) {
                val last = out.lastOrNull()?.key
                val fresh = pool.filter { it.key !in recent && it.key != last }
                val cands = fresh.ifEmpty { pool.filter { it.key != last } }.ifEmpty { pool }
                val pick = cands[rng.int(cands.size)]
                out.add(pick)
                total += pick.durationMs
                recent.add(pick.key)
                val keep = minOf(5, maxOf(0, pool.size - 1))
                while (recent.size > keep) recent.removeAt(0)
            }
            return out
        }
    }
}
