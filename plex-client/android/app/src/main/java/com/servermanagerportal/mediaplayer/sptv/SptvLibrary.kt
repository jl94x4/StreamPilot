package com.servermanagerportal.mediaplayer.sptv

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Where read lists are kept between runs. Files, not preferences: a long show is a lot of text and preferences load at every start. */
interface SptvBlobs {
    fun read(name: String): String?
    fun write(name: String, text: String)
    fun delete(name: String)
}

class FileBlobs(private val dir: File) : SptvBlobs {
    private fun file(name: String) = File(dir, name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120) + "." + Integer.toHexString(name.hashCode()))
    override fun read(name: String): String? = try { file(name).takeIf { it.exists() }?.readText() } catch (_: Exception) { null }
    override fun write(name: String, text: String) {
        try {
            dir.mkdirs()
            val f = file(name)
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        } catch (_: Exception) { /* a cache that cannot be written is only a cache */ }
    }
    override fun delete(name: String) { try { file(name).delete() } catch (_: Exception) { } }
}

class MemBlobs : SptvBlobs {
    val m = HashMap<String, String>()
    override fun read(name: String) = m[name]
    override fun write(name: String, text: String) { m[name] = text }
    override fun delete(name: String) { m.remove(name) }
}

/**
 * The engine's view of the owner's Plex libraries ([SptvLibrary]), kept on the device.
 *
 * - [items] answers from the saved list, however old, so extending a guide is quick and never waits on the network; it only asks the server
 *   when there is no saved list at all. A list that is a day old is refreshed by [refresh], which runs before an extension on a background
 *   thread. When a refresh fails the old list stays (a guide must not empty because the server blinked).
 * - [fillers] answers from a saved pool of trailers and extras filled by [refreshFillers].
 */
class PlexSptvLibrary(
    private val reader: SptvReader,
    private val blobs: SptvBlobs,
    private val scope: String,
    private val clock: () -> Long = System::currentTimeMillis,
) : SptvLibrary {
    companion object {
        const val LIST_TTL_MS = 24L * 3600_000L
        const val FILLER_TTL_MS = 3L * 24 * 3600_000L
        const val FILLER_POOL_MAX = 150
        const val FILLER_SAMPLE = 10
        const val FILLER_MIN_MS = 15_000L
        const val FILLER_FILL_TARGET = 40
    }

    private fun name(ref: SourceRef) = "$scope:list:${ref.kind}:${ref.serverId}:${ref.key}:${ref.query}"
    private val fillerName = "$scope:fillers"

    private class Saved(val at: Long, val items: List<Item>)

    private fun load(name: String): Saved? = try {
        blobs.read(name)?.let { JSONObject(it) }?.let { o -> Saved(o.optLong("at"), (0 until o.getJSONArray("items").length()).map { SptvJson.item(o.getJSONArray("items").getJSONObject(it)) }) }
    } catch (_: Exception) { null }

    private fun save(name: String, items: List<Item>) = blobs.write(name, JSONObject().put("at", clock()).put("items", JSONArray(items.map { SptvJson.item(it) })).toString())

    private fun fetch(ref: SourceRef): List<Item>? = if (ref.kind == SourceKind.SHOW) reader.episodes(ref.serverId, ref.key) else reader.movies(ref)

    override fun items(track: Track): List<Item> {
        val ref = track.source ?: return emptyList()
        load(name(ref))?.let { return it.items }
        val fresh = fetch(ref) ?: return emptyList()
        save(name(ref), fresh)
        return fresh
    }

    /** Refreshes every track's list that is older than a day (or missing), one at a time. Returns how many could not be refreshed. */
    fun refresh(channel: Channel, force: Boolean = false): Int {
        var failed = 0
        for (t in channel.tracks) {
            val ref = t.source ?: continue
            val saved = load(name(ref))
            if (!force && saved != null && clock() - saved.at < LIST_TTL_MS) continue
            val fresh = fetch(ref)
            if (fresh != null) save(name(ref), fresh) else failed++
        }
        return failed
    }

    /** Forgets one track's saved list (a show removed from a channel, or a channel deleted). */
    fun forget(track: Track) { track.source?.let { blobs.delete(name(it)) } }

    override fun fillers(channel: Channel): List<Item> = load(fillerName)?.items.orEmpty()

    /**
     * Tops up the pool of trailers and extras: from each given server's movie libraries a few random films are asked for their extras. The
     * pool keeps what it has, adds what is new, and holds at most [FILLER_POOL_MAX]. Skipped when the pool is fresh and already well filled.
     * Returns the pool size.
     */
    fun refreshFillers(serverIds: List<String>, force: Boolean = false): Int {
        val saved = load(fillerName)
        if (!force && saved != null && clock() - saved.at < FILLER_TTL_MS && saved.items.size >= FILLER_FILL_TARGET) return saved.items.size
        val pool = LinkedHashMap<String, Item>()
        saved?.items?.forEach { pool[it.key] = it }
        for (server in serverIds) {
            val sections = reader.movieSections(server) ?: continue
            for (section in sections) {
                val keys = reader.randomMovies(server, section, FILLER_SAMPLE) ?: continue
                for (k in keys) {
                    val extras = reader.extras(server, k) ?: continue
                    extras.filter { it.durationMs in FILLER_MIN_MS..SptvEngine.FILLER_MAX_ITEM_MS }.forEach { pool[it.key] = it }
                }
            }
        }
        val all = pool.values.toList().let { if (it.size > FILLER_POOL_MAX) it.takeLast(FILLER_POOL_MAX) else it }
        if (all.isNotEmpty() || saved == null) save(fillerName, all)
        return all.size
    }
}
