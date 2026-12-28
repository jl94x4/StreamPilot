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
        val ended = state.programmes.indexOfLast { it.key == endedKey && it.startMs <= nowMs }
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

    fun extend(channel: Channel, library: SptvLibrary, state: ChannelState, nowMs: Long): Result {
        val kept = state.programmes.filter { it.endMs > nowMs - KEEP_PAST_MS }
        if (state.endMs >= nowMs + HORIZON_MS) return Result(state.copy(programmes = kept), emptyList())
        val gen = Gen(channel, library, state)
        var end = if (state.endMs < nowMs) floorSlot(nowMs) else state.endMs // a stale or empty guide starts at the current half hour
        var goal = end + CHUNK_MS
        while (goal < nowMs + HORIZON_MS) goal += CHUNK_MS
        val added = ArrayList<Programme>()
        var steps = 0
        while (end < goal && steps++ < MAX_STEPS) {
            val (track, item) = gen.next() ?: break
            added.add(entry(channel, Kind.PROGRAMME, item, track.id, end))
            end += item.durationMs
            if (channel.fillers) for (f in gen.breakAfter()) {
                added.add(entry(channel, Kind.FILLER, f, "", end))
                end += f.durationMs
            }
        }
        val newEnd = if (added.isEmpty()) state.endMs else end
        return Result(gen.finish(state, kept + added, newEnd), added)
    }

    private fun entry(channel: Channel, kind: Kind, item: Item, trackId: String, start: Long) = Programme(
        channelId = channel.id, startMs = start, endMs = start + item.durationMs, kind = kind, key = item.key, serverId = item.serverId,
        trackId = trackId, title = item.title, showTitle = item.showTitle, season = item.season, episode = item.episode, thumb = item.thumb, art = item.art,
    )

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

        fun items(t: Track): List<Item> = cache.getOrPut(t.id) { library.items(t).filter { it.durationMs > 0 } }

        fun active(): List<Track> = channel.tracks.filter { cursors[it.id]?.ended != true && items(it).isNotEmpty() }

        fun finish(old: ChannelState, programmes: List<Programme>, endMs: Long) = ChannelState(
            rng = rng.s, endMs = endMs, programmes = programmes, cursors = cursors.toMap(), rotationBag = bag.toList(),
            lastTrack = lastTrack, recentFillers = recent.toList(),
        )

        /** The next programme: which track, then that track's next title. Null when nothing can be scheduled. */
        fun next(): Pair<Track, Item>? {
            var guard = channel.tracks.size + 1
            while (guard-- > 0) {
                val act = active()
                if (act.isEmpty()) return null
                val track = pickTrack(act)
                val item = nextItem(track)
                if (item != null) { lastTrack = track.id; return track to item }
                // the track just ended (DROP): choose again among those left
            }
            return null
        }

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
                    Order.SEQ_RANDOM_START -> rng.int(sorted.size)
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
