package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * `GET /api/media-player/home`: every enabled server's Home merged into one payload, ported from plexDirect.ts.
 * Your own server (first) is waited for; the others get a short grace after it, and a late, failed or pin-less
 * server keeps its last good rows (marked partial so the app asks again).
 */
class HomeService(
    private val client: PlexClient,
    private val servers: List<PlexServer>,
    private val settings: HomeSettings = HomeSettings(),
    private val heroCache: HeroRowCache = HeroRowCache(),
    private val enrichmentFor: (PlexServer) -> HomeEnrichment = { HomeEnrichment.None },
    private val now: () -> Long = System::currentTimeMillis,
    private val shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
    /** `applyLibraryNavOrderToHubs`: rows follow the Settings library order. */
    private val navOrder: (hubs: List<JSONObject>, libraries: List<JSONObject>) -> List<JSONObject> =
        { hubs, libraries -> LibraryNavOrder.applyToHubs(hubs, libraries, settings.libraryNavOrder) },
    private val loadServer: (PlexServer, Boolean, Boolean) -> HomeResult? = { server, many, full ->
        HomeLoader(client, server, many, settings, heroCache, enrichmentFor(server), now, shuffler).load(full)
    },
) {
    companion object {
        private val lastServerHome = ConcurrentHashMap<String, HomeResult>()
        fun clearCaches() = lastServerHome.clear()
    }

    private fun emptyPayload() = JSONObject()
        .put("libraries", JSONArray()).put("continueWatching", JSONArray()).put("recentByLibrary", JSONArray())
        .put("playlists", JSONArray()).put("hubs", JSONArray()).put("partial", true)

    fun load(full: Boolean = false, graceMs: Long = if (full) 4000 else 1500): JSONObject {
        val many = servers.size > 1
        val pool = Executors.newFixedThreadPool(maxOf(1, servers.size))
        try {
            val started: List<Future<HomeResult?>> = servers.map { server ->
                pool.submit<HomeResult?> {
                    val row = try { loadServer(server, many, full) } catch (_: Exception) { null }
                    // Answers that arrive after Home went out still become the server's last good rows.
                    if (row != null && row.hubs.any { HomeHubs.contentHomeHub(it) }) lastServerHome[server.id] = row
                    row
                }
            }
            val loaded = mutableListOf<Pair<HomeResult?, Boolean>>() // (row, late)
            if (!many) {
                loaded.add(started[0].get() to false)
            } else {
                loaded.add(started[0].get() to false)
                val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMs)
                for (pending in started.drop(1)) {
                    val left = maxOf(0L, deadline - System.nanoTime())
                    val row = try { pending.get(left, TimeUnit.NANOSECONDS) to false } catch (_: java.util.concurrent.TimeoutException) { null to true }
                    loaded.add(row)
                }
            }
            var anyLate = false
            val rows = loaded.mapIndexedNotNull { index, (answer, late) ->
                val server = servers[index]
                val last = lastServerHome[server.id]
                if (late) anyLate = true
                val row = if (late) null else answer
                if (row != null && row.hubs.any { HomeHubs.contentHomeHub(it) }) {
                    lastServerHome[server.id] = row
                    return@mapIndexedNotNull row
                }
                if (!many || last == null) return@mapIndexedNotNull row
                val keptPins = last.hubs.filter { !HomeHubs.continueHub(it) }
                if (row == null) HomeResult(last.server, keptPins, last.onDeck, last.sections, true)
                else HomeResult(row.server, HomeHubs.uniquifyHubs(row.hubs + keptPins), row.onDeck, row.sections, true)
            }
            if (rows.isEmpty()) return emptyPayload()
            val libraries = rows.flatMap { it.sections }
            val prefixed = rows.flatMap { row ->
                row.hubs.map { hub ->
                    if (many) JSONObject(hub.toString()).put("identifier", "${row.server.id}:${Js.str(hub.opt("identifier"))}") else hub
                }
            }
            val order = servers.map { it.id }
            val merged = HomeHubs.mergeSameTitleHubs(HomeHubs.mergeSameLabelHubs(prefixed, shuffler), shuffler).map { HomeHubs.dropRepeatTitles(it, order) }
            val split = if (settings.mixLibraries) merged else merged.flatMap { splitRecentByLibrary(it, libraries, many, full) }
            val hubs = navOrder(split, libraries)
            return JSONObject()
                .put("libraries", JSONArray(libraries))
                .put("continueWatching", JSONArray(rows.flatMap { it.onDeck }))
                .put("recentByLibrary", JSONArray())
                .put("playlists", JSONArray())
                .put("hubs", JSONArray(hubs))
                .put("partial", anyLate || rows.any { it.partial })
                .put("becauseAttached", true)
        } finally {
            pool.shutdown()
        }
    }

    /**
     * Mix libraries off: Plex's Recently Added row for a type (every movie library, or every TV library, in one row)
     * becomes one row per library, titled "Recently Added in <library>". Rows that are not Recently Added, that
     * already hold a single library, or whose cards carry no library id stay as they are.
     */
    internal fun splitRecentByLibrary(hub: JSONObject, libraries: List<JSONObject>, many: Boolean, full: Boolean): List<JSONObject> {
        val blob = listOf("identifier", "hubKey", "title").joinToString(" ") { Js.str(hub.opt(it)) }
        if (!Regex("recent", RegexOption.IGNORE_CASE).containsMatchIn(blob) ||
            Regex("continue|ondeck|on[.\\s_-]?deck", RegexOption.IGNORE_CASE).containsMatchIn(blob) ||
            // "Recently Released Episodes" (and other recent-but-not-added rows) is not Recently Added: splitting it renamed it
            // "Recently Added in <library>" and showed it as a second copy of that library's row (reported 16 Dec)
            Regex("released|airing|played|viewed|watched", RegexOption.IGNORE_CASE).containsMatchIn(blob)) return listOf(hub)
        val groups = LinkedHashMap<String, MutableList<JSONObject>>()
        for (item in Js.list(hub.opt("items"))) {
            val id = Js.str(item.opt("librarySectionID")).replace(Regex("\\D"), "")
            if (id.isEmpty()) return listOf(hub)
            groups.getOrPut(id) { mutableListOf() }.add(item)
        }
        if (groups.size < 2) return listOf(hub)
        // A quick pass that could not fill a library's group (nothing read yet) keeps the merged row until the full read, rather than showing a one-card row.
        if (!full && groups.values.any { it.size < 8 }) return listOf(hub)
        val serverId = Js.str(hub.opt("serverId"))
        val scoped = many && serverId.isNotEmpty()
        fun bare(key: String) = key.substringAfterLast("::")
        val known = libraries.map { bare(Js.str(it.opt("key"))) }
        val order = known.filter { groups.containsKey(it) }.distinct() + groups.keys.filter { it !in known }
        return order.map { id ->
            val lib = libraries.firstOrNull { bare(Js.str(it.opt("key"))) == id && (!scoped || Js.str(it.opt("key")).startsWith("$serverId::")) }
                ?: libraries.firstOrNull { bare(Js.str(it.opt("key"))) == id }
            val title = if (lib != null) "Recently Added in ${Js.str(lib.opt("title"))}" else Js.str(hub.opt("title"))
            JSONObject(hub.toString())
                .put("title", title)
                .put("identifier", (if (scoped) "$serverId:" else "") + "recentlyAdded.$id")
                .put("hubKey", (if (scoped) "$serverId::" else "") + "/library/sections/$id/recentlyAdded")
                .put("librarySectionID", id)
                .put("items", JSONArray(groups[id]))
        }
    }
}
