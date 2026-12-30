package com.servermanagerportal.mediaplayer.sptv

import android.content.Context
import android.content.Intent
import com.servermanagerportal.mediaplayer.MainActivity
import com.servermanagerportal.mediaplayer.PlayerBridge
import com.servermanagerportal.mediaplayer.PlayerLauncher
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexImages
import com.servermanagerportal.mediaplayer.data.PlexServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * SPTV on the device: loads a profile's channels, keeps their guides topped up, hands the Live TV screen its rows, and starts, advances and
 * zaps channels through the player. All the scheduling itself is [SptvEngine]; this only wires it to Plex, storage and the player.
 *
 * A channel session never tells Plex anything (see `PlayerActivity.EXTRA_SPTV_CHANNEL`).
 */
object SptvController {
    const val SOURCE_ID = "sptv"
    /** The id of the last row in the SPTV tab, which is not a channel: OK on it makes one. */
    const val NEW_ID = "__new"
    private const val TAG = "Sptv"
    private val lock = Any()

    private fun scope() = NativeUserData.dataPrefix()
    fun store(context: Context) = SptvStore(AppPrefs(context.applicationContext), scope())
    private fun state(context: Context) = MirroredPlexState(AppPrefs(context.applicationContext))

    private fun library(context: Context): PlexSptvLibrary {
        val st = state(context)
        val api = PlexSptvApi(PlexClient(st, HttpUrlTransport())) { st.enabledServers() }
        return PlexSptvLibrary(SptvReader(api), FileBlobs(File(context.applicationContext.filesDir, "sptv")), scope())
    }

    /** What the editor's pickers read from Plex. */
    fun browser(context: Context): SptvBrowser {
        val st = state(context)
        val api = PlexSptvApi(PlexClient(st, HttpUrlTransport())) { st.enabledServers() }
        return SptvBrowser(api, SptvReader(api))
    }

    /** A show's poster as a picture address the pickers can load, or empty. */
    fun poster(context: Context, ref: SourceRef): String {
        if (ref.thumb.isEmpty()) return ""
        return image(state(context).enabledServers().firstOrNull { it.id == ref.serverId }, ref.thumb, 240, 360)
    }

    /** The enabled servers as (id, name). */
    fun servers(context: Context): List<Pair<String, String>> = state(context).enabledServers().map { it.id to it.name }

    /**
     * Saves a new or edited channel. [rebuild] throws the guide away so it starts again from the new settings; otherwise the guide made so far
     * stays and only grows. Then the guide is filled (blocking, network): call from a worker.
     */
    fun saveChannel(context: Context, channel: Channel, rebuild: Boolean) {
        val st = store(context)
        synchronized(lock) {
            val saved = if (rebuild) channel.copy(seed = System.nanoTime()) else channel // a new seed: every show picks a new random start
            st.save(saved)
            if (rebuild) st.reset(saved)
        }
        topUp(context, force = true)
    }

    fun deleteChannel(context: Context, id: String) = synchronized(lock) {
        val st = store(context)
        st.channels().firstOrNull { it.id == id }?.let { library(context).let { lib -> it.tracks.forEach { t -> lib.forget(t) } } }
        st.delete(id)
    }

    /** What a channel made from [d] would play first: [count] lines "title, episode, time", nothing saved. Blocking (reads the library). */
    fun preview(context: Context, d: Draft, count: Int = 8): List<String> {
        val ch = SptvEditor.channel(d, "preview", System.nanoTime())
        val now = System.currentTimeMillis()
        val r = SptvEngine.extend(ch, library(context), ChannelState.fresh(ch), now)
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
        return r.added.filter { it.kind == Kind.PROGRAMME }.take(count).map { p ->
            val what = if (p.season > 0) "${p.showTitle}  S${p.season} E${p.episode}  ${p.title}" else p.title.ifEmpty { p.showTitle }
            fmt.format(java.util.Date(p.startMs)) + "  " + what
        }
    }

    // ---- keeping channels the same on two devices (see SptvSync) ----

    fun syncSnapshot(context: Context): SptvSnapshot = synchronized(lock) { val st = store(context); SptvSnapshot(st.channels(), st.gone()) }

    /** Another device's channels arrived: takes what is newer there, and returns what is newer here for it to take. */
    fun syncMerge(context: Context, theirs: SptvSnapshot): SptvSync.Plan = synchronized(lock) {
        val plan = SptvSync.merge(SptvSnapshot(store(context).channels(), store(context).gone()), theirs)
        syncApply(context, plan.saveHere, plan.deleteHere)
        plan
    }

    /** Saves [channels] and deletes [gone] as they came from another device (they keep their own times). A changed recipe starts its guide again. True when anything changed. */
    fun syncApply(context: Context, channels: List<Channel>, gone: Map<String, Long>): Boolean = synchronized(lock) {
        val st = store(context)
        var changed = false
        for ((id, ms) in gone) { if (st.channels().any { it.id == id }) changed = true; st.delete(id, ms); library(context).let { } }
        for (ch in channels) {
            val old = st.channels().firstOrNull { it.id == ch.id }
            var incoming = ch
            val taken = st.channels().any { it.number == ch.number && it.id != ch.id }
            if (taken) incoming = ch.copy(number = SptvEditor.nextNumber(st.channels()), updatedMs = System.currentTimeMillis()) // two channels with one number: this one moves up
            st.save(incoming, stamp = false)
            if (old == null || SptvSync.needsFreshGuide(old, incoming)) st.reset(incoming)
            changed = true
        }
        if (changed) Thread { try { topUp(context, force = true) } catch (_: Exception) { } }.start()
        changed
    }

    /** "Shuffle again": a new random run from what is on air, keeping the guide before it. Falls back to a full reset when nothing is on air. */
    fun shuffleChannel(context: Context, id: String) {
        val st = store(context)
        val ch = st.channels().firstOrNull { it.id == id } ?: return
        if (ch.repeatDay) { resetChannel(context, id); return } // a repeating day is one fixed lineup: a new shuffle means a new first day
        val done = synchronized(lock) {
            val r = SptvEngine.shuffleAgain(ch, st.state(ch), System.currentTimeMillis(), System.nanoTime())
            if (r != null) { st.save(r.first); st.saveState(r.first, r.second); true } else false
        }
        if (done) topUp(context, force = true) else resetChannel(context, id)
    }

    /** Moves a channel up or down the number order (swapping numbers with its neighbour). */
    fun moveChannel(context: Context, id: String, by: Int) = synchronized(lock) {
        val st = store(context)
        val before = st.channels()
        SptvEditor.moved(before, id, by).forEach { c -> if (before.first { it.id == c.id }.number != c.number) st.save(c) }
    }

    fun setFlags(context: Context, id: String, favorite: Boolean? = null, hidden: Boolean? = null) = synchronized(lock) {
        val st = store(context)
        st.channels().firstOrNull { it.id == id }?.let { st.save(it.copy(favorite = favorite ?: it.favorite, hidden = hidden ?: it.hidden)) }
    }

    /** A copy of a channel with its own random start. Blocking (builds the guide). */
    fun duplicateChannel(context: Context, id: String) {
        val st = store(context)
        val ch = st.channels().firstOrNull { it.id == id } ?: return
        val copy = SptvEditor.duplicate(ch, "c" + System.currentTimeMillis().toString(36), SptvEditor.nextNumber(st.channels()), System.nanoTime())
        saveChannel(context, copy, true)
    }

    /** "Reset where I am": every show goes back to the start of its order and the guide is made again. Blocking. */
    fun resetChannel(context: Context, id: String) {
        val st = store(context)
        val ch = st.channels().firstOrNull { it.id == id } ?: return
        synchronized(lock) { val again = ch.copy(seed = System.nanoTime()); st.save(again); st.reset(again) } // a new seed: a different random start and show order
        topUp(context, force = true)
    }

    fun hasChannels(context: Context): Boolean = try { store(context).channels().isNotEmpty() } catch (_: Exception) { false }

    /**
     * Keeps every channel's guide at least [SptvEngine.HORIZON_MS] ahead: renews stale show lists and the filler pool, then adds the next
     * hours. Blocking (network), so call it from a worker. A failed top-up leaves the guide that exists. Returns true when something was added.
     */
    fun topUp(context: Context, force: Boolean = false): Boolean = synchronized(lock) {
        var added = false
        try {
            val st = store(context)
            val lib = library(context)
            val now = System.currentTimeMillis()
            val serverIds = state(context).enabledServers().map { it.id }
            for (ch0 in st.channels()) {
                var ch = ch0
                try {
                    var saved = st.state(ch)
                    if (ch.fillers || ch.slots || saved.programmes.any { it.kind == Kind.FILLER }) {
                        // SPTV plays programmes back to back: a guide made with trailers or half-hour slots starts again without them
                        ch = ch.copy(fillers = false, slots = false, seed = System.nanoTime())
                        st.save(ch); st.reset(ch); saved = st.state(ch)
                    }
                    if (!force && !SptvEngine.needsExtension(saved, now)) continue
                    lib.refresh(ch)
                    if (ch.fillers) lib.refreshFillers(serverIds)
                    val r = SptvEngine.extend(ch, lib, saved, now)
                    st.saveState(ch, r.state)
                    if (r.added.isNotEmpty()) added = true
                } catch (e: Exception) { android.util.Log.w(TAG, "top-up of ${ch.name} failed: ${e.message}") }
            }
        } catch (e: Exception) { android.util.Log.w(TAG, "top-up failed: ${e.message}") }
        added
    }

    private fun image(server: PlexServer?, path: String, w: Int, h: Int) = PlexImages.imageUrl(server, path, w, h).orEmpty()

    private fun label(ch: Channel, p: Programme): String {
        val what = if (p.season > 0) "${p.showTitle} · S${p.season} E${p.episode}" else p.title
        return "${ch.number} · ${ch.name} — $what"
    }

    private fun details(context: Context): SptvDetails {
        val st = state(context)
        return SptvDetails(PlexSptvApi(PlexClient(st, HttpUrlTransport())) { st.enabledServers() }, FileBlobs(File(context.applicationContext.filesDir, "sptv")), scope())
    }

    /** Looks up the synopsis, rating, genres and cast of what is on and next in each channel (network, a few at a time). Blocking. */
    fun enrich(context: Context, startSec: Long, endSec: Long) {
        try {
            val now = System.currentTimeMillis() / 1000
            val wanted = store(context).let { st -> st.channels().flatMap { ch -> st.state(ch).programmes.filter { it.kind == Kind.PROGRAMME && it.endMs / 1000 > maxOf(startSec, now - 60) && it.startMs / 1000 < endSec }.sortedBy { it.startMs }.take(6).map { it.serverId to it.key } } }
            details(context).fill(wanted)
        } catch (e: Exception) { android.util.Log.w(TAG, "details failed: ${e.message}") }
    }

    /** One guide row per channel for the Live TV screen, in the shape the Plex and free-TV rows have (seconds, `liveDvrId` = [SOURCE_ID]). */
    fun rows(context: Context, startSec: Long, endSec: Long): List<JSONObject> {
        val servers = state(context).enabledServers()
        val st = store(context)
        val det = details(context)
        return st.channels().filter { !it.hidden }.sortedWith(compareByDescending<Channel> { it.favorite }.thenBy { it.number }).mapNotNull { ch ->
            val s = st.state(ch)
            val list = s.programmes.filter { it.kind == Kind.PROGRAMME && it.endMs / 1000 > startSec && it.startMs / 1000 < endSec }
            val airings = JSONArray()
            if (s.programmes.isEmpty()) {
                // no guide yet (the server did not answer): say so, and OK tries again
                airings.put(JSONObject().put("title", "Guide not ready").put("showTitle", "").put("episodeTitle", "").put("summary", "SPTV could not reach your library to make this channel's guide. Press OK to try again.")
                    .put("thumb", "").put("art", "").put("liveStartsAt", 0L).put("liveEndsAt", 0L).put("liveChannelId", ch.id).put("liveChannelNumber", ch.number.toString()).put("liveChannelTitle", ch.name)
                    .put("liveDvrId", SOURCE_ID).put("serverId", "").put("genres", JSONArray()).put("liveIsNew", false))
                return@mapNotNull JSONObject().put("channel", JSONObject().put("id", ch.id).put("number", ch.number.toString()).put("title", ch.name).put("callSign", "").put("thumb", "").put("dvrId", SOURCE_ID).put("favorite", ch.favorite)).put("airings", airings)
            }
            var prev: Programme? = null
            for (p in list) {
                val srv = servers.firstOrNull { it.id == p.serverId }
                val show = p.season > 0
                val d = det.cached(p.serverId, p.key)
                // on the half hour, the trailers before a programme show as a "Next" cell, so the guide has no hole
                val before = prev
                if (ch.slots && before != null && p.startMs - before.endMs >= 60_000L) {
                    val name = if (show) p.showTitle else p.title
                    airings.put(JSONObject().put("title", "Next: $name").put("showTitle", "").put("episodeTitle", "").put("summary", "Trailers, then $name.").put("thumb", image(srv, p.thumb, 300, 450)).put("art", image(srv, p.art, 1280, 720))
                        .put("liveStartsAt", before.endMs / 1000).put("liveEndsAt", p.startMs / 1000).put("liveChannelId", ch.id).put("liveChannelNumber", ch.number.toString()).put("liveChannelTitle", ch.name).put("liveDvrId", SOURCE_ID)
                        .put("serverId", p.serverId).put("genres", JSONArray()).put("liveIsNew", false))
                }
                prev = p
                airings.put(JSONObject().put("title", if (show) p.showTitle else p.title).put("showTitle", if (show) p.showTitle else "").put("episodeTitle", if (show) p.title else "")
                    .put("parentIndex", if (show) p.season else JSONObject.NULL).put("index", if (show) p.episode else JSONObject.NULL).put("summary", d?.summary.orEmpty()).put("contentRating", d?.rating.orEmpty())
                    .put("cast", JSONArray((d?.cast ?: emptyList()).map { JSONObject().put("name", it) }))
                    .put("thumb", image(srv, p.thumb, 300, 450)).put("art", image(srv, p.art, 1280, 720))
                    .put("liveStartsAt", p.startMs / 1000).put("liveEndsAt", p.endMs / 1000)
                    .put("liveChannelId", ch.id).put("liveChannelNumber", ch.number.toString()).put("liveChannelTitle", ch.name).put("liveDvrId", SOURCE_ID)
                    .put("serverId", p.serverId).put("sptvKey", p.key).put("genres", JSONArray(d?.genres ?: emptyList<String>())).put("liveIsNew", false))
            }
            val first = s.programmes.firstOrNull { it.thumb.isNotEmpty() }
            JSONObject().put("channel", JSONObject().put("id", ch.id).put("number", ch.number.toString()).put("title", ch.name).put("callSign", "")
                .put("thumb", first?.let { image(servers.firstOrNull { sv -> sv.id == it.serverId }, it.thumb, 200, 300) }.orEmpty())
                .put("dvrId", SOURCE_ID).put("favorite", ch.favorite)).put("airings", airings)
        }
    }

    /** The row that makes a new channel: one wide cell for the whole window. */
    fun newChannelRow(startSec: Long, endSec: Long): JSONObject = JSONObject()
        .put("channel", JSONObject().put("id", NEW_ID).put("number", "+").put("title", "New channel").put("callSign", "").put("thumb", "").put("dvrId", SOURCE_ID).put("favorite", false))
        .put("airings", JSONArray().put(JSONObject().put("title", "Make a channel").put("showTitle", "").put("episodeTitle", "").put("summary", "Pick shows or films from your library. SPTV plays them like TV, all day.")
            .put("thumb", "").put("art", "").put("liveStartsAt", 0L).put("liveEndsAt", 0L).put("liveChannelId", NEW_ID).put("liveChannelNumber", "+").put("liveChannelTitle", "New channel")
            .put("liveDvrId", SOURCE_ID).put("serverId", "").put("genres", JSONArray()).put("liveIsNew", false)))

    /** The synthetic "source" the Live TV screen lists as a tab. */
    fun tabSource(rowCount: Int): JSONObject = JSONObject().put("id", SOURCE_ID).put("serverName", "SPTV").put("channelCount", rowCount).put("numberFrom", 1)

    // ---- playing ----

    private var currentChannel = ""
    private var previousChannel = ""

    /** What the player's strip shows for a channel: number, name, what is on, next and after (times in epoch seconds). */
    @JvmStatic
    fun bannerJson(context: Context, channelId: String): String {
        val st = store(context)
        val ch = st.channels().firstOrNull { it.id == channelId } ?: return "{}"
        val s = st.state(ch)
        val now = System.currentTimeMillis()
        val list = s.programmes.filter { it.kind == Kind.PROGRAMME && it.endMs > now }
        fun main(p: Programme) = p.showTitle.ifEmpty { p.title }
        fun sub(p: Programme) = if (p.season > 0) "S${p.season} E${p.episode} · ${p.title}" else ""
        val o = JSONObject().put("number", ch.number.toString()).put("name", ch.name)
        list.getOrNull(0)?.let { o.put("nowTitle", main(it)).put("nowSub", sub(it)).put("nowFrom", it.startMs / 1000).put("nowTo", it.endMs / 1000) }
        list.getOrNull(1)?.let { o.put("nextTitle", main(it)).put("nextFrom", it.startMs / 1000).put("nextTo", it.endMs / 1000) }
        list.getOrNull(2)?.let { o.put("laterTitle", main(it)).put("laterFrom", it.startMs / 1000) }
        return o.toString()
    }

    private fun launch(context: Context, p: Programme, ch: Channel, offsetMs: Long): Boolean {
        if (ch.id != currentChannel) { previousChannel = currentChannel; currentChannel = ch.id }
        android.util.Log.i(TAG, "launch ${p.kind} key=${p.key} title=${p.title} show=${p.showTitle} offset=${offsetMs / 1000}s")
        val intent = try { PlayerLauncher.sptvIntent(context, p.key, p.serverId, offsetMs, ch.id, label(ch, p), p.showTitle) } catch (e: Exception) { android.util.Log.w(TAG, "intent failed: ${e.message}"); null }
        if (intent == null) return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        PlayerBridge.get().setPlayerForeground(true)
        context.startActivity(intent)
        return true
    }

    /** Plays what is on air on a channel, from where it is. Blocking until the player is started; call from a worker. */
    fun playChannel(context: Context, channelId: String): Boolean {
        val c = context.applicationContext
        val st = store(c)
        val ch = st.channels().firstOrNull { it.id == channelId } ?: return false
        var s = st.state(ch)
        var now = System.currentTimeMillis()
        if (SptvEngine.onNow(s, now) == null) { topUp(c, force = true); s = st.state(ch); now = System.currentTimeMillis() }
        // between a slot's trailers and the next programme there can be a few seconds of nothing: join the next programme from its start
        val (p, offset) = SptvEngine.onNow(s, now) ?: SptvEngine.nextAfter(s, null, now) ?: return false
        Thread { topUp(c) }.start() // the guide keeps its twelve hours while it is watched
        return launch(c, p, ch, offset)
    }

    /** The player closed: carry on (the same channel's next programme, or the channel above / below). */
    @JvmStatic
    @JvmOverloads
    fun afterPlayer(context: Context, channelId: String, action: Int, endedKey: String?, target: String = "") {
        val c = context.applicationContext
        Thread {
            var ok = false
            try {
                val st = store(c)
                val channels = st.channels().sortedBy { it.number }
                val here = channels.firstOrNull { it.id == channelId }
                if (here != null) {
                    ok = when (action) {
                        1 -> advance(c, st, here, endedKey)
                        2, 3 -> {
                            val i = channels.indexOf(here)
                            val other = if (channels.size < 2) here else channels[Math.floorMod(i + (if (action == 2) 1 else -1), channels.size)]
                            playChannel(c, other.id)
                        }
                        4 -> channels.firstOrNull { it.id == previousChannel && it.id != here.id }?.let { playChannel(c, it.id) } ?: playChannel(c, here.id) // none before this one: stay
                        5 -> channels.firstOrNull { it.number.toString() == target.trim().trimStart('0') && it.id != here.id }?.let { playChannel(c, it.id) } ?: playChannel(c, here.id) // no such channel: stay on this one
                        else -> false
                    }
                }
            } catch (e: Exception) { android.util.Log.w(TAG, "after player failed: ${e.message}") }
            if (!ok) com.servermanagerportal.mediaplayer.PlaybackCover.hide() // nothing to carry on to: take the cover down
            if (!ok) try { c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
        }.start()
    }

    private fun advance(c: Context, st: SptvStore, ch: Channel, endedKey: String?): Boolean {
        var s = st.state(ch)
        var now = System.currentTimeMillis()
        if (SptvEngine.needsExtension(s, now)) { topUp(c); s = st.state(ch); now = System.currentTimeMillis() }
        val (p, offset) = SptvEngine.nextAfter(s, endedKey, now) ?: return false
        android.util.Log.i(TAG, "advance after $endedKey")
        return launch(c, p, ch, offset)
    }
}
