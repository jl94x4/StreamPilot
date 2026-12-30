package com.servermanagerportal.mediaplayer

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The Settings > Logs lines with no web page (the page's appLogs.ts has the same three groups): what this launch's Home
 * loads did, which server requests failed, and other events. Kept in memory for the launch, newest last, an identical
 * line twice in a row is counted instead of repeated.
 */
object NativeAppLog {
    class Entry(var at: Long, val kind: String, val text: String, var count: Int)

    private const val MAX = 200
    private val entries = ArrayList<Entry>()

    @Synchronized fun add(kind: String, text: String) {
        val line = SpLog.redact(text).replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim().take(240)
        if (line.isEmpty()) return
        val last = entries.lastOrNull()
        if (last != null && last.kind == kind && last.text == line) { last.count++; last.at = System.currentTimeMillis() }
        else { entries.add(Entry(System.currentTimeMillis(), kind, line, 1)); if (entries.size > MAX) entries.removeAt(0) }
    }

    @Synchronized fun clear() { entries.clear() }

    /** The newest [limit] lines of a group, newest first, as "HH:mm:ss text (xN)". */
    @Synchronized fun lines(limit: Int, test: (Entry) -> Boolean): List<String> {
        val f = SimpleDateFormat("HH:mm:ss", Locale.US)
        return entries.filter(test).takeLast(limit).reversed().map { "${f.format(Date(it.at))} ${it.text}${if (it.count > 1) " (x${it.count})" else ""}" }
    }
}
