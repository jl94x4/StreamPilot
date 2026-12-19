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
    /** The rating key of the title this device last shared with the room as host (so the next episode is shared once). */
    @Volatile private var sharedKey = ""

    /** Makes a party for [name] over the real relays and the viewer's libraries; the previous one is closed. */
    @Synchronized fun start(context: Context, name: String, client: String = clientName(context)): OwpParty {
        end()
        val e = OwpOkEnv()
        env = e
        val library = RoutesOwpLibrary(playerRoutes(context.applicationContext))
        val p = OwpParty(OwpRelays.public(), client, name, e, resolver = OwpLibraryResolver(library))
        party = p
        return p
    }

    /** The relay wants `<app>/<version>` (SDK.md 5). */
    fun clientName(context: Context): String {
        val v = try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
        return "StreamPilot/" + v.ifEmpty { "0" }
    }

    @Synchronized fun end() {
        val p = party
        party = null
        declinedOffer = false
        playback?.detach(); playback = null; adapter = null; sharedKey = ""
        try { p?.close() } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
    }

    /** `PlayerActivity` opened [player] on [ratingKey] of [serverId]: follow the room with it (and, as host, share the title). */
    @Synchronized fun playerReady(context: Context, player: Player, ratingKey: String, serverId: String) {
        val p = party ?: return
        val pb = ExoOwpPlayback(player, Handler(Looper.getMainLooper()))
        val ad = OwpExoAdapter(pb) { android.os.SystemClock.elapsedRealtime() }
        playback?.detach()
        playback = pb; adapter = ad
        pb.attach()
        val st = p.state
        // The session payload has no server id: the room's chosen item is the one with this rating key.
        val chosen = st.choice?.ref
        val ref: Any = if (chosen != null && itemOfRef(chosen)?.optString("ratingKey") == ratingKey) chosen else "$serverId:$ratingKey"
        try { p.attachPlayer(ad, ref) } catch (_: Exception) { return }
        if (st.isHost && sharedKey != ratingKey) {
            val library = RoutesOwpLibrary(playerRoutes(context.applicationContext))
            Thread({
                try {
                    val item = library.page(ratingKey, serverId.ifEmpty { null }, true).let { it.optJSONObject("item") ?: it }
                    val media = OwpRoomGlue.describe(item, library) ?: return@Thread
                    sharedKey = ratingKey
                    p.setMedia(media, ref, 0)
                } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            }, "owp-share").apply { isDaemon = true }.start()
        }
    }

    /** The player is going away: the room stops waiting for this participant. */
    @Synchronized fun playerGone() {
        val ad = adapter ?: return
        try { party?.detachPlayer(ad) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
        playback?.detach(); playback = null; adapter = null
    }

    /** The lobby page data for [WatchTogetherScreen] from the party's state, as the page builds it. [labels] maps "connecting" / "busyTitle" text. */
    fun lobby(state: OwpPartyState?, labels: Map<String, String>, error: String? = null): JSONObject {
        val out = JSONObject().put("title", labels["title"].orEmpty()).put("subtitle", labels["subtitle"].orEmpty())
        if (!error.isNullOrEmpty()) out.put("error", error).put("canRetry", true)
        if (state == null) return out.put("join", JSONObject().put("code", ""))
        val room = state.room
        if (room == null || (state.connection != "connected" && state.connection != "reconnecting")) {
            return out.put("busy", true).put("busyTitle", labels["busyTitle"].orEmpty()).put("connecting", labels["connecting"].orEmpty())
        }
        val roster = JSONArray()
        for (p in room.participants) roster.put(JSONObject().put("name", p.name).put("thumb", "").put("host", p.host))
        state.mismatch?.let { out.put("offer", JSONObject().put("deltaMs", it.deltaMs)) }
        if (declinedOffer && state.mismatch == null && state.match?.state == "unavailable") out.put("declined", true)
        return out.put("room", JSONObject().put("code", RoomCode.format(room.code)).put("roster", roster))
    }

    /** Answers the offer of a file whose length differs from the host's: play it (`true`) or sit this one out. */
    fun answerOffer(accept: Boolean) {
        val p = party ?: return
        declinedOffer = !accept
        if (accept) p.acceptMismatch() else p.declineMismatch()
    }

    // ---- The lobby's actions (what the screen's keys call). Results and changes come back through [onChange]. ----

    @Volatile private var lastError: String? = null
    /** The viewer said no to the offered copy, so "unavailable" means "chose not to play", not "not in the library". */
    @Volatile private var declinedOffer = false
    private var unsubscribe: (() -> Unit)? = null
    private var unsubscribeEvents: (() -> Unit)? = null

    /** What the user sees for a failure: the SDK's code and message, without the stack. */
    fun describeError(e: Throwable): String {
        val c = if (e is java.util.concurrent.CompletionException && e.cause != null) e.cause!! else e
        return if (c is PartyException) (c.message ?: c.code) else (c.message ?: c.javaClass.simpleName)
    }

    /** Set by the player while it is open: gets "Alex paused" when someone else in the room pauses, resumes or skips. */
    @Volatile var peerAction: ((String) -> Unit)? = null

    private fun watch(p: OwpParty, onChange: () -> Unit) {
        unsubscribe?.invoke(); unsubscribeEvents?.invoke()
        unsubscribe = p.onState { onChange() }
        unsubscribeEvents = p.onEvent { ev ->
            if (ev is OwpEvent.Action && !ev.byMe) {
                val who = ev.by?.name?.takeIf { it.isNotEmpty() } ?: "Someone"
                val what = when (ev.kind) { "pause" -> "paused"; "play" -> "resumed"; "seek" -> "skipped"; else -> "" }
                if (what.isNotEmpty()) try { peerAction?.invoke("$who $what") } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            }
            if (ev is OwpEvent.Error) lastError = describeError(ev.error)
            if (ev is OwpEvent.Ended && ev.reason != "left") lastError = ev.error?.let { describeError(it) } ?: ("The room ended: " + ev.reason)
            onChange()
        }
    }

    /** Creates a room as host under [name] and, once it is up, shares [ratingKey] of [serverId] at [positionMs]. Contacts the relay. */
    fun createRoom(context: Context, name: String, ratingKey: String, serverId: String, positionMs: Long, onChange: () -> Unit) {
        lastError = null
        val p = try { start(context, name) } catch (e: Exception) { lastError = describeError(e); onChange(); return }
        watch(p, onChange)
        p.create().whenComplete { _, e ->
            if (e != null) { lastError = describeError(e); onChange() }
            else if (ratingKey.isNotEmpty()) { sharedKey = ratingKey; shareTitle(context, p, ratingKey, serverId, positionMs, onChange) } else onChange()
        }
        onChange()
    }

    private fun shareTitle(context: Context, p: OwpParty, ratingKey: String, serverId: String, positionMs: Long, onChange: () -> Unit) {
        Thread({
            try {
                val library = RoutesOwpLibrary(playerRoutes(context.applicationContext))
                val item = library.page(ratingKey, serverId.ifEmpty { null }, true).let { it.optJSONObject("item") ?: it }
                val media = OwpRoomGlue.describe(item, library) ?: throw IllegalStateException("This title cannot be shared: its length is unknown.")
                sharedKey = ratingKey
                p.setMedia(media, "$serverId:$ratingKey", Math.max(0L, positionMs))
            } catch (e: Exception) { lastError = describeError(e) }
            onChange()
        }, "owp-share").apply { isDaemon = true }.start()
    }

    /** Waits up to [timeoutMs] for the party to find this viewer's copy of the room's title: its item (`ratingKey`, `serverId`), or null. Blocking. */
    fun awaitChoice(timeoutMs: Long): JSONObject? {
        val p = party ?: return null
        val end = System.nanoTime() + timeoutMs * 1_000_000
        while (true) {
            val st = p.state
            itemOfRef(st.choice?.ref)?.let { return it }
            if (st.mismatch != null || st.match?.state == "unavailable" || System.nanoTime() > end) return null
            Thread.sleep(100)
        }
    }

    /** The item a candidate ref names: the library item itself (a guest's match), or the host's own `serverId:ratingKey`. */
    fun itemOfRef(ref: Any?): JSONObject? {
        if (ref is JSONObject) return ref
        val text = ref as? String ?: return null
        val at = text.lastIndexOf(':')
        if (at < 0 || at == text.length - 1) return null
        return JSONObject().put("serverId", text.substring(0, at)).put("ratingKey", text.substring(at + 1))
    }

    /** The room commands the lobby and the player's controls will use: play, pause, seek (ms), rate, control (`host` or `all`), lock (0 / 1), end. Throws what the party throws. */
    fun command(action: String, value: Double = 0.0) {
        val p = party ?: throw PartyException("not_in_room", "no room")
        when (action) {
            "play" -> p.play()
            "pause" -> p.pause()
            "seek" -> p.seek(value.toLong())
            "rate" -> p.setRate(value)
            "control" -> p.setControl(if (value >= 1.0) "all" else "host")
            "lock" -> p.lock(value >= 1.0)
            "end" -> p.end()
            else -> throw PartyException("invalid_message", "unknown command: $action")
        }
    }

    /** The room's position now, for opening the player at it. */
    fun roomPositionMs(): Long = try { party?.roomPositionMs() ?: 0L } catch (_: Exception) { 0L }

    /** Joins the room with [code] under [name]. Contacts the relay. */
    fun joinRoom(context: Context, name: String, code: String, onChange: () -> Unit) {
        lastError = null
        val p = try { start(context, name) } catch (e: Exception) { lastError = describeError(e); onChange(); return }
        watch(p, onChange)
        p.join(code).whenComplete { _, e -> if (e != null) lastError = describeError(e); onChange() }
        onChange()
    }

    fun leaveRoom() {
        try { party?.leave() } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
        unsubscribe?.invoke(); unsubscribeEvents?.invoke(); unsubscribe = null; unsubscribeEvents = null
        lastError = null
        end()
    }

    /** The lobby data now (the party's state plus the last failure). */
    fun lobbyNow(labels: Map<String, String>): JSONObject = lobby(party?.state, labels, lastError)
}
