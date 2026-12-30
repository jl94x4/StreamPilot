package com.servermanagerportal.mediaplayer.data

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A server's saved address goes stale (its public IP changed, the router moved, the relay took over). Nothing used to notice: the app kept asking the
 * address it "knew". This is the one place that notices and fixes it. [hook] re-reads the account's addresses from plex.tv and picks one that answers
 * (home network, another direct address, then the relay) and saves it; it returns true when it changed something.
 */
object ServerRepair {
    @Volatile var hook: (() -> Boolean)? = null
    private val lock = Any()
    private var lastAt = 0L
    @Volatile private var generation = 0

    /**
     * Repair now, unless one ran in the last [minGapMs] (a dead server must not start a repair per request). A caller that waited on the lock while
     * another repaired gets true without repeating it. True when addresses may have changed.
     */
    fun attempt(minGapMs: Long = 45_000, now: () -> Long = System::currentTimeMillis): Boolean {
        val run = hook ?: return false
        val seen = generation
        synchronized(lock) {
            if (generation != seen) return true
            val t = now()
            if (lastAt != 0L && t - lastAt < minGapMs) return false
            lastAt = t
            val changed = try { run() } catch (_: Exception) { false }
            if (changed) generation++
            return changed
        }
    }

    internal fun resetForTest() { synchronized(lock) { lastAt = 0L; generation = 0; hook = null } }

    /** Whether a failure is the server not being reached at all (a refusal, a timeout, no route), as opposed to it answering with an error status. */
    fun unreachable(e: Exception): Boolean = !(e is PlexHttpException && e.status > 0)

    /**
     * The start-up check: ask every enabled server's saved address together, briefly; any that does not answer starts a repair before Home asks it for
     * anything. Returns true when a repair changed an address. Healthy servers cost one quick round trip.
     */
    fun preflight(servers: List<PlexServer>, timeoutMs: Int = 2500, answers: (PlexServer, Int) -> Boolean): Boolean {
        if (servers.isEmpty()) return false
        val pool = Executors.newFixedThreadPool(servers.size)
        try {
            val results = servers.map { s -> pool.submit(Callable { try { answers(s, timeoutMs) } catch (_: Exception) { false } }) }
            val dead = results.any { !(try { it.get(timeoutMs + 1500L, TimeUnit.MILLISECONDS) } catch (_: Exception) { false }) }
            return dead && attempt(minGapMs = 0)
        } finally { pool.shutdownNow() }
    }
}
