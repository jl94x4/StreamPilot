package com.servermanagerportal.mediaplayer

import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * One place for the app's "this failed but we carry on" logging.
 *
 * - [swallowed] names the real call site (class, method, line) from the stack instead of a label typed by hand,
 *   adds the exception's class and (redacted) message and where it was thrown, and keeps one noisy site from flooding logcat:
 *   at most [MAX_PER_WINDOW] lines per site per minute, then a single "suppressed" count.
 * - [msg] is an exception's message with Plex tokens, passwords and JWTs removed: a malformed-URL or HTTP error message can carry the
 *   whole request URL.
 */
object SpLog {
    private const val TAG = "SPSwallowed"
    private const val MAX_PER_WINDOW = 5
    private const val WINDOW_MS = 60_000L

    private class Site { var windowStart = 0L; var count = 0; var dropped = 0 }
    private val sites = ConcurrentHashMap<String, Site>()

    private val SECRET = Regex("""(?i)((?:x-plex-token|access_token|token|auth_token|authorization|password|pin|apikey|api_key)["']?\s*[=:]\s*"?)[^&\s",;)]+""")
    private val JWT = Regex("""eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]*""")

    @JvmStatic
    fun redact(s: String?): String = if (s.isNullOrEmpty()) "" else JWT.replace(SECRET.replace(s) { it.groupValues[1] + "REDACTED" }, "REDACTED")

    /** `e.message` that is safe to log (never null). */
    @JvmStatic
    fun msg(t: Throwable?): String = if (t == null) "" else redact(t.message ?: t.javaClass.simpleName).take(160)

    @JvmStatic
    fun swallowed(t: Throwable) {
        val frames = Throwable().stackTrace
        val at = frames.getOrNull(1)
        val site = if (at == null) "?" else at.className.substringAfterLast('.').substringBefore('$') + "." + at.methodName.removePrefix("lambda$").substringBefore('$') + ":" + at.lineNumber
        val s = sites.getOrPut(site) { Site() }
        val now = System.currentTimeMillis()
        synchronized(s) {
            if (now - s.windowStart > WINDOW_MS) {
                if (s.dropped > 0) Log.w(TAG, "$site: ${s.dropped} more in the last minute")
                s.windowStart = now; s.count = 0; s.dropped = 0
            }
            if (++s.count > MAX_PER_WINDOW) { s.dropped++; return }
        }
        val origin = t.stackTrace.firstOrNull()?.let { " (at " + it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber + ")" }.orEmpty()
        Log.w(TAG, "$site: ${t.javaClass.simpleName}: ${msg(t)}$origin")
    }
}
