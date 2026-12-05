package com.servermanagerportal.mediaplayer.owp

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player
import com.servermanagerportal.mediaplayer.playerRoutes
import org.json.JSONArray
import org.json.JSONObject

/**
 * The app's one Open Watch Party session (experimental, off until [start] is called by a screen the user opened) and the
 * hook `PlayerActivity` uses to hand over its player. Nothing here contacts a relay until [start]'s party creates or joins a room.
 */
object WatchTogetherSession {
    @Volatile var party: OwpParty? = null
        private set
    private var playback: ExoOwpPlayback? = null
    private var adapter: OwpExoAdapter? = null
    private var env: OwpOkEnv? = null

    /** Makes a party for [name] over the real relays and the viewer's libraries; the previous one is closed. */
    @Synchronized fun start(context: Context, name: String, client: String = "StreamPilot"): OwpParty {
        end()
        val e = OwpOkEnv()
        env = e
        val library = RoutesOwpLibrary(playerRoutes(context.applicationContext))
        val p = OwpParty(OwpRelays.public(), client, name, e, resolver = OwpLibraryResolver(library))
        party = p
        return p
    }

    @Synchronized fun end() {
        val p = party
        party = null
        playback?.detach(); playback = null; adapter = null
        try { p?.close() } catch (_: Exception) { }
    }

    /** `PlayerActivity` opened [player] on [ratingKey] of [serverId]: follow the room with it (and, as host, share the title). */
    @Synchronized fun playerReady(context: Context, player: Player, ratingKey: String, serverId: String) {
        val p = party ?: return
        val pb = ExoOwpPlayback(player, Handler(Looper.getMainLooper()))
        val ad = OwpExoAdapter(pb) { android.os.SystemClock.elapsedRealtime() }
        playback?.detach()
        playback = pb; adapter = ad
        pb.attach()
        val id = "$serverId:$ratingKey"
        val st = p.state
        val ref: Any = st.choice?.takeIf { it.id == id }?.ref ?: id
        try { p.attachPlayer(ad, ref) } catch (_: Exception) { return }
        if (st.isHost && st.media == null) {
            val library = RoutesOwpLibrary(playerRoutes(context.applicationContext))
            Thread({
                try {
                    val item = library.page(ratingKey, serverId.ifEmpty { null }, true).let { it.optJSONObject("item") ?: it }
                    val media = OwpRoomGlue.describe(item, library) ?: return@Thread
                    p.setMedia(media, ref, 0)
                } catch (_: Exception) { }
            }, "owp-share").apply { isDaemon = true }.start()
        }
    }

    /** The player is going away: the room stops waiting for this participant. */
    @Synchronized fun playerGone() {
        val ad = adapter ?: return
        try { party?.detachPlayer(ad) } catch (_: Exception) { }
        playback?.detach(); playback = null; adapter = null
    }

    /** The lobby page data for [WatchTogetherScreen] from the party's state, as the page builds it. [labels] maps "connecting" / "busyTitle" text. */
    fun lobby(state: OwpPartyState?, labels: Map<String, String>, error: String? = null): JSONObject {
        val out = JSONObject().put("title", labels["title"].orEmpty()).put("subtitle", labels["subtitle"].orEmpty())
        if (!error.isNullOrEmpty()) out.put("error", error).put("canRetry", true)
        if (state == null) return out.put("join", JSONObject().put("code", ""))
        val room = state.room
        if (room == null || state.connection != "connected") {
            return out.put("busy", true).put("busyTitle", labels["busyTitle"].orEmpty()).put("connecting", labels["connecting"].orEmpty())
        }
        val roster = JSONArray()
        for (p in room.participants) roster.put(JSONObject().put("name", p.name).put("thumb", "").put("host", p.host))
        return out.put("room", JSONObject().put("code", RoomCode.format(room.code)).put("roster", roster))
    }
}
