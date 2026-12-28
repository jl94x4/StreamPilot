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

    /**
     * DEV ONLY (removed when the channel editor lands in Phase 3): when the file /data/local/tmp/smp_sptv_seed exists on a test device and there
     * are no channels, makes one from four random shows of the first TV library, so the guide and player can be tried.
     */
    fun debugSeed(context: Context) {
        try {
            if (!File("/data/local/tmp/smp_sptv_seed").exists() || hasChannels(context)) return
            val st = state(context)
            val servers = st.enabledServers()
            val sv = servers.firstOrNull() ?: return
            val api = PlexSptvApi(PlexClient(st, HttpUrlTransport())) { servers }
            val dirs = api.get(sv.id, "/library/sections")?.optJSONObject("MediaContainer")?.optJSONArray("Directory") ?: return
            val tv = (0 until dirs.length()).map { dirs.getJSONObject(it) }.firstOrNull { it.optString("type") == "show" }?.optString("key") ?: return
            val shows = SptvParse.shows(api.get(sv.id, "/library/sections/$tv/all?type=2&sort=random&X-Plex-Container-Start=0&X-Plex-Container-Size=4"), sv.id)
            if (shows.isEmpty()) return
            store(context).save(Channel("debug1", "SPTV Test", 5, shows.map { Track("${sv.id}:${it.key}", Order.SEQ_RANDOM_START, source = it) }, seed = System.currentTimeMillis()))
            android.util.Log.i(TAG, "debug channel made from " + shows.joinToString { it.title })
        } catch (e: Exception) { android.util.Log.w(TAG, "debug seed failed: ${e.message}") }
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
            for (ch in st.channels()) {
                try {
                    val saved = st.state(ch)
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

    /** One guide row per channel for the Live TV screen, in the shape the Plex and free-TV rows have (seconds, `liveDvrId` = [SOURCE_ID]). */
    fun rows(context: Context, startSec: Long, endSec: Long): List<JSONObject> {
        val servers = state(context).enabledServers()
        val st = store(context)
        return st.channels().sortedBy { it.number }.mapNotNull { ch ->
            val s = st.state(ch)
            val list = s.programmes.filter { it.kind == Kind.PROGRAMME && it.endMs / 1000 > startSec && it.startMs / 1000 < endSec }
            if (s.programmes.isEmpty()) return@mapNotNull null
            val airings = JSONArray()
            for (p in list) {
                val srv = servers.firstOrNull { it.id == p.serverId }
                val show = p.season > 0
                airings.put(JSONObject().put("title", if (show) p.showTitle else p.title).put("showTitle", if (show) p.showTitle else "").put("episodeTitle", if (show) p.title else "")
                    .put("parentIndex", if (show) p.season else JSONObject.NULL).put("index", if (show) p.episode else JSONObject.NULL).put("summary", "")
                    .put("thumb", image(srv, p.thumb, 300, 450)).put("art", image(srv, p.art, 1280, 720))
                    .put("liveStartsAt", p.startMs / 1000).put("liveEndsAt", p.endMs / 1000)
                    .put("liveChannelId", ch.id).put("liveChannelNumber", ch.number.toString()).put("liveChannelTitle", ch.name).put("liveDvrId", SOURCE_ID)
                    .put("serverId", p.serverId).put("sptvKey", p.key).put("genres", JSONArray()).put("liveIsNew", false))
            }
            val first = s.programmes.firstOrNull { it.thumb.isNotEmpty() }
            JSONObject().put("channel", JSONObject().put("id", ch.id).put("number", ch.number.toString()).put("title", ch.name).put("callSign", "")
                .put("thumb", first?.let { image(servers.firstOrNull { sv -> sv.id == it.serverId }, it.thumb, 200, 300) }.orEmpty())
                .put("dvrId", SOURCE_ID).put("favorite", false)).put("airings", airings)
        }
    }

    /** The synthetic "source" the Live TV screen lists as a tab. */
    fun tabSource(rowCount: Int): JSONObject = JSONObject().put("id", SOURCE_ID).put("serverName", "SPTV").put("channelCount", rowCount).put("numberFrom", 1)

    // ---- playing ----

    private fun launch(context: Context, p: Programme, ch: Channel, offsetMs: Long): Boolean {
        val intent = try { PlayerLauncher.sptvIntent(context, p.key, p.serverId, offsetMs, ch.id, label(ch, p)) } catch (e: Exception) { android.util.Log.w(TAG, "intent failed: ${e.message}"); null }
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
        val (p, offset) = SptvEngine.onNow(s, now) ?: return false
        Thread { topUp(c) }.start() // the guide keeps its twelve hours while it is watched
        return launch(c, p, ch, offset)
    }

    /** The player closed: carry on (the same channel's next programme, or the channel above / below). */
    @JvmStatic
    fun afterPlayer(context: Context, channelId: String, action: Int, endedKey: String?) {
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
                        else -> false
                    }
                }
            } catch (e: Exception) { android.util.Log.w(TAG, "after player failed: ${e.message}") }
            if (!ok) try { c.startActivity(Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) { }
        }.start()
    }

    private fun advance(c: Context, st: SptvStore, ch: Channel, endedKey: String?): Boolean {
        var s = st.state(ch)
        var now = System.currentTimeMillis()
        if (SptvEngine.needsExtension(s, now)) { topUp(c); s = st.state(ch); now = System.currentTimeMillis() }
        val (p, offset) = SptvEngine.nextAfter(s, endedKey, now) ?: return false
        return launch(c, p, ch, offset)
    }
}
