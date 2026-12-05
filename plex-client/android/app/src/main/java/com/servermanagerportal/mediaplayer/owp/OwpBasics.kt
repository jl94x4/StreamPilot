package com.servermanagerportal.mediaplayer.owp

/**
 * Open Watch Party, the small pure parts (a Kotlin port of the `openwatchparty` SDK 1.1.0: code.js, clock.js, timeline.js,
 * pick.js, text.js). The relay protocol, the party state machine and media matching follow in their own files.
 */
class PartyException(val code: String, message: String) : Exception(message)

object RoomCode {
    /** The 31 room-code symbols (SPEC.md 5.1). */
    const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"
    // Spaces, line breaks, tabs, no-break spaces, hyphens, dashes and the minus sign (SDK.md 4.1).
    private const val SEPARATORS = " \t\n\r   -‐‑‒–—−"

    /** Strips separators, upper-cases ASCII letters and checks for 6 symbols. Throws `invalid_code`. */
    fun normalize(input: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < input.length) {
            val cp = input.codePointAt(i)
            i += Character.charCount(cp)
            val ch = String(Character.toChars(cp))
            if (SEPARATORS.contains(ch)) continue
            val up = if (cp in 'a'.code..'z'.code) ch.uppercase() else ch
            if (up.length != 1 || !ALPHABET.contains(up)) throw PartyException("invalid_code", "not a room code: $input")
            out.append(up)
        }
        if (out.length != 6) throw PartyException("invalid_code", "not a room code: $input")
        return out.toString()
    }

    /** `K7M-Q2X`: two groups of three. */
    fun format(code: String): String {
        val c = normalize(code)
        return "${c.substring(0, 3)}-${c.substring(3)}"
    }

    /** The relay whose prefixes hold the normalized code's first symbol, or null. */
    fun <R> route(code: String, relays: List<R>, prefixes: (R) -> String): R? {
        val first = code.firstOrNull() ?: return null
        return relays.firstOrNull { prefixes(it).contains(first) }
    }
}

/** One connection's estimate of the relay's clock from ping/pong pairs (SDK.md 5). */
class OwpClock {
    class Sample(val offsetMs: Long, val rttMs: Long)

    private val pending = LinkedHashMap<String, Long>()
    private val samples = ArrayList<Sample>()

    /** Records a ping sent at local time [atMs], and forgets pings unanswered for 10 s. */
    fun ping(id: String, atMs: Long) {
        val it = pending.entries.iterator()
        while (it.hasNext()) if (atMs - it.next().value > FORGET_MS) it.remove()
        pending[id] = atMs
    }

    /** Feeds a pong received at local time [atMs]: "accepted", "stepped" or "ignored". */
    fun pong(id: String, serverTime: Long, atMs: Long): String {
        val sentAt = pending.remove(id) ?: return "ignored"
        val rtt = atMs - sentAt
        if (rtt < 0 || rtt > MAX_RTT_MS) return "ignored"
        val offset = serverTime - (sentAt + rtt / 2)
        var result = "accepted"
        val best = best()
        if (best != null && Math.abs(offset - best.offsetMs) > (rtt + best.rttMs) / 2 + STEP_SLACK_MS) {
            samples.clear()
            result = "stepped"
        }
        samples.add(Sample(offset, rtt))
        if (samples.size > WINDOW) samples.removeAt(0)
        return result
    }

    /** The sample with the lowest round trip (the oldest on a tie), or null before the first. */
    fun best(): Sample? {
        var best: Sample? = null
        for (s in samples) if (best == null || s.rttMs < best.rttMs) best = s
        return best
    }

    private companion object {
        const val WINDOW = 8
        const val MAX_RTT_MS = 1000L
        const val STEP_SLACK_MS = 100L
        const val FORGET_MS = 10_000L
    }
}

/** The room's play state as the timeline reads it. */
class RoomState(val phase: String, val positionMs: Long, val atMs: Long, val rate: Double)

object Timeline {
    /** The room position at relay time [t] (SPEC.md 12.2), capped at [durationMs]. */
    fun roomPosition(room: RoomState, durationMs: Long, t: Long): Long {
        if (room.phase != "playing") return room.positionMs
        val moved = Math.max(0L, t - room.atMs) * room.rate
        return Math.min(Math.floor(room.positionMs + moved).toLong(), durationMs)
    }

    /** Whether the room's position moves at relay time [t]. */
    fun isRunning(room: RoomState, t: Long) = room.phase == "playing" && t >= room.atMs
}

/** Choosing which relays a `create` may keep (SDK.md 6). */
object RelayPick {
    const val TIMEOUT_MS = 2000L
    const val BURST = 3
    private const val TIE_MS = 20L
    private const val MAX_RTT_MS = 1000L

    class Answer(val atMs: Long, val rttMs: Long)
    class Relay(val id: String, val answers: List<Answer>, val failedAtMs: Long? = null)
    class Rtt(val id: String, val rttMs: Long?)
    class Pick(val decidedAtMs: Long, val rtts: List<Rtt>, val picks: List<String>, val order: List<String>, val error: String?)

    /** The moment the pick decides: every relay answered its burst or failed, or t0 + 2000 ms. */
    fun deadline(relays: List<Relay>): Long {
        var done = 0.0
        for (r in relays) {
            val at = if (r.answers.size >= BURST) r.answers[BURST - 1].atMs.toDouble() else (r.failedAtMs?.toDouble() ?: Double.POSITIVE_INFINITY)
            done = Math.max(done, at)
        }
        return Math.min(done, TIMEOUT_MS.toDouble()).toLong()
    }

    fun decide(relays: List<Relay>): Pick {
        if (relays.size == 1) {
            val id = relays[0].id
            return Pick(0, emptyList(), listOf(id), listOf(id), null)
        }
        val decidedAt = deadline(relays)
        val rtts = relays.map { r ->
            var rtt: Long? = null
            for (a in r.answers) if (a.atMs <= decidedAt && a.rttMs in 0..MAX_RTT_MS && (rtt == null || a.rttMs < rtt)) rtt = a.rttMs
            Rtt(r.id, rtt)
        }
        val answered = rtts.filter { it.rttMs != null }
        val best = answered.minOfOrNull { it.rttMs!! }
        val picks = if (best == null) emptyList() else answered.filter { it.rttMs!! <= best + TIE_MS }.map { it.id }
        // sortedBy is stable: equal round trips keep list order.
        val order = answered.sortedBy { it.rttMs!! }.map { it.id }
        return Pick(decidedAt, rtts, picks, order, if (picks.isEmpty()) "unreachable" else null)
    }
}

object OwpText {
    /** A character of general category Cc or a Bidi_Control character (SPEC.md 2). */
    private fun forbidden(cp: Int) = cp <= 0x1f || (cp in 0x7f..0x9f) || cp == 0x061c || cp == 0x200e || cp == 0x200f || (cp in 0x202a..0x202e) || (cp in 0x2066..0x2069)

    fun hasForbidden(s: String): Boolean = s.codePoints().anyMatch { forbidden(it) }

    private fun wellFormedUtf16(s: String): Boolean {
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (Character.isHighSurrogate(c)) { if (i + 1 >= s.length || !Character.isLowSurrogate(s[i + 1])) return false; i += 2; continue }
            if (Character.isLowSurrogate(c)) return false
            i++
        }
        return true
    }

    /** Null when [s] is 1 to [max] code points without forbidden characters or unpaired surrogates; else what is wrong with it. */
    fun check(s: String, max: Int): String? {
        if (!wellFormedUtf16(s)) return "must not hold unpaired surrogates"
        var n = 0
        for (cp in s.codePoints().toArray()) { if (forbidden(cp)) return "must not hold control or bidi control characters"; n++ }
        return if (n in 1..max) null else "must be 1–$max characters"
    }

    /** Null when [client] is `<app>/<version>` by SPEC.md 6.3; else what is wrong with it. */
    fun checkClient(client: String): String? {
        check(client, 64)?.let { return it }
        val slash = client.indexOf('/')
        return if (slash >= 1 && slash < client.length - 1) null else "must be <app>/<version>"
    }
}
