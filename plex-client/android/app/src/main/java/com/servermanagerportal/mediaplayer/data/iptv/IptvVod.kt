package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueStore
import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.json.JSONObject

/** One film or series in the IPTV Movies / Series grids. */
data class VodItem(val id: Long, val title: String, val image: String, val rating: String, val categoryId: String, val ext: String, val plot: String)

/** What a film's page shows beyond the list entry (from `get_vod_info`; empty when the panel has none). */
data class VodInfo(val plot: String, val year: String, val genre: String, val cast: String, val durationSec: Int)

enum class VodKind { LIVE, MOVIES, SERIES }

/**
 * The account's films and series (developer mode). The lists are fetched once and kept an hour, then the user's sorter rules run on
 * them (the rules work on names and categories, so they apply here exactly as they do to channels). Nothing here opens a stream.
 */
class IptvVod(
    private val account: XtreamAccount,
    private val transport: PlexTransport,
    private val rules: () -> String = { "" },
    private val now: () -> Long = System::currentTimeMillis,
    /** The user's own channel lists (name to channel ids), shown as star categories in the Live grid. */
    private val lists: () -> Map<String, Set<Long>> = { emptyMap() },
) {
    companion object {
        const val LIST_PREFIX = "list:"
        private const val TTL_MS = 60 * 60_000L
        private class Raw(val at: Long, val accountId: String, val categories: List<LiveCategory>, val items: List<VodItem>) { var raw: String? = null; var view: Pair<List<LiveCategory>, List<VodItem>>? = null }
        private val cache = HashMap<VodKind, Raw>()
        fun clearCaches() { synchronized(cache) { cache.clear() } }
    }

    private val client = XtreamClient(account, transport, now)

    private fun absolute(url: String): String {
        val u = url.trim()
        if (u.isEmpty() || u.startsWith("http://", true) || u.startsWith("https://", true)) return u
        val base = account.servers.firstOrNull().orEmpty().trimEnd('/')
        return if (base.isEmpty()) "" else base + "/" + u.trimStart('/')
    }

    private fun load(kind: VodKind): Raw {
        synchronized(cache) {
            val hit = cache[kind]
            if (hit != null && hit.accountId == account.id && now() - hit.at < TTL_MS) return hit
        }
        val loaded = if (kind == VodKind.LIVE) Raw(now(), account.id, client.liveCategories(), client.liveChannels().map { VodItem(it.streamId, it.name, absolute(it.icon), "", it.categoryId, if (it.archive && it.archiveDays > 0) it.archiveDays.toString() else "", it.epgId) })
        else if (kind == VodKind.MOVIES) Raw(now(), account.id, client.movieCategories(), client.movies().map { VodItem(it.streamId, it.name, absolute(it.icon), it.rating, it.categoryId, it.ext, "") })
        else Raw(now(), account.id, client.seriesCategories(), client.series().map { VodItem(it.seriesId, it.name, absolute(it.cover), it.rating, it.categoryId, "", it.plot) })
        synchronized(cache) { cache[kind] = loaded }
        return loaded
    }

    /** The lists after the rules; same-name categories merge, empty ones go, the biggest first unless a rule sorts them. */
    private fun view(kind: VodKind): Pair<List<LiveCategory>, List<VodItem>> {
        val l = load(kind)
        val text = rules()
        l.view?.let { if (l.raw == text) return it }
        val user = IptvRule.listFromJson(text)
        val all = if (user.any { it.enabled && it.type == IptvRule.SORT_CATEGORIES }) user else listOf(IptvRule(IptvRule.SORT_CATEGORIES, JSONObject().put("by", "count"))) + user
        // the rules work on channel-shaped rows: pass the id and name through and read them back
        val rows = l.items.map { LiveChannel(it.id, 0, it.title, "", if (kind == VodKind.LIVE) it.plot else "x", it.categoryId, false, 0) }
        val sorted = IptvRules.apply(l.categories, rows, all, kind.name.lowercase())
        val byId = l.items.associateBy { it.id }
        val items = sorted.channels.mapNotNull { r -> byId[r.streamId]?.copy(title = r.name, categoryId = r.categoryId) }
        return (sorted.categories to items).also { l.view = it; l.raw = text }
    }

    private fun listCategories(kind: VodKind): List<LiveCategory> {
        if (kind != VodKind.LIVE) return emptyList()
        val present = view(kind).second.map { it.id }.toSet()
        return lists().filter { (_, ids) -> ids.any { it in present } }.keys.sortedBy { it.lowercase() }.map { LiveCategory(LIST_PREFIX + it, "\u2605 " + it) }
    }

    fun categories(kind: VodKind): List<LiveCategory> = listCategories(kind) + view(kind).first
    fun items(kind: VodKind, categoryId: String): List<VodItem> =
        if (categoryId.startsWith(LIST_PREFIX)) { val ids = lists()[categoryId.removePrefix(LIST_PREFIX)].orEmpty(); view(kind).second.filter { it.id in ids } }
        else view(kind).second.filter { it.categoryId == categoryId }

    /** Past programmes of a live channel that can be played again (empty when the channel has no catch-up). */
    fun archive(item: VodItem): List<EpgEntry> = client.archiveEpg(item.id, item.ext.toIntOrNull() ?: 0, now() / 1000)
    fun archiveUrl(item: VodItem, e: EpgEntry): String = client.timeshiftUrl(item.id, e)

    /** The channel's stream address (live). */
    fun liveUrl(item: VodItem): String = client.liveUrl(LiveChannel(item.id, 0, item.title, "", item.plot, item.categoryId, false, 0))
    fun count(kind: VodKind, categoryId: String): Int = view(kind).second.count { it.categoryId == categoryId }

    fun movieInfo(id: Long): VodInfo {
        val j = try { JSONObject(client.vodInfoRaw(id)).optJSONObject("info") } catch (_: Exception) { null } ?: return VodInfo("", "", "", "", 0)
        fun s(k: String) = j.opt(k)?.toString()?.takeIf { it != "null" }.orEmpty()
        val year = s("releasedate").take(4).ifEmpty { s("releaseDate").take(4) }
        return VodInfo(s("plot").ifEmpty { s("description") }, year, s("genre"), s("cast").ifEmpty { s("actors") }, s("duration_secs").toIntOrNull() ?: 0)
    }

    /** The season number to its episodes, in order. */
    fun seasons(seriesId: Long): Map<Int, List<Episode>> = client.episodes(seriesId).groupBy { it.season }.toSortedMap()

    fun movieUrl(item: VodItem): String = client.movieUrl(Movie(item.id, item.title, item.image, item.rating, item.categoryId, item.ext))
    fun episodeUrl(e: Episode): String = client.episodeUrl(e)
}

/** Where each film or episode was left, kept on this device per account (nothing is sent to the provider): milliseconds, or [WATCHED]. */
class IptvProgress(private val store: KeyValueWriter, private val accountId: String) {
    companion object { const val WATCHED = -1L }
    private fun key(kind: String, id: Long) = "iptv.pos.$accountId.$kind.$id"
    fun get(kind: String, id: Long): Long = store.get(key(kind, id))?.toLongOrNull() ?: 0L
    fun set(kind: String, id: Long, ms: Long) { if (ms == 0L) store.remove(key(kind, id)) else store.put(key(kind, id), ms.toString()) }
    /** Records how a play ended: watched when it ran to the end, else where it stopped (ignored within the first half minute). */
    fun record(kind: String, id: Long, positionMs: Long, ended: Boolean) { when { ended -> set(kind, id, WATCHED); positionMs > 30_000 -> set(kind, id, positionMs) } }
}
