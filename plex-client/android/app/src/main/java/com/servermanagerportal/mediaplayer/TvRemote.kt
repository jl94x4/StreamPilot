package com.servermanagerportal.mediaplayer

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.servermanagerportal.mediaplayer.sptv.SptvController
import com.servermanagerportal.mediaplayer.sptv.SptvEngine
import com.servermanagerportal.mediaplayer.sptv.SptvPeer
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * The TV end of the phone remote: runs a command from a paired phone (already checked and signed) and answers with what the TV is doing.
 * Commands: state, play, pause, toggle, seekBy, seekTo, next, prev, stop, audio, sub, volume, tune, open, playTitle, wake, channels.
 * A phone never changes what Plex is told: SPTV playback stays guarded in the player, and titles start the way pressing play on the TV does.
 */
object TvRemote {
    private val main = Handler(Looper.getMainLooper())

    /** Runs [f] on the main thread and waits for it (the player must be touched there). */
    private fun <T> onMain(f: () -> T): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return f()
        var out: T? = null
        val latch = CountDownLatch(1)
        main.post { try { out = f() } catch (e: Exception) { android.util.Log.w("TvRemote", "failed: ${e.message}") } finally { latch.countDown() } }
        latch.await(2500, TimeUnit.MILLISECONDS)
        return out
    }

    fun handle(c: Context, o: JSONObject, peer: SptvPeer): JSONObject {
        val cmd = o.optString("cmd")
        var ok = true
        val extra = JSONObject()
        when (cmd) {
            "state" -> {}
            "play", "pause", "toggle", "seekBy", "seekTo", "next", "prev", "stop", "audio", "sub", "sleep" -> {
                ok = onMain { PlayerActivity.remoteCurrent?.remoteDo(cmd, o.optLong("arg"), o.optString("id")) ?: false } ?: false
            }
            "volume" -> volume(c, o.optInt("arg"))
            "channels" -> extra.put("channels", channels(c))
            "tune" -> ok = tune(c, o.optString("id"))
            "open" -> ok = open(c, o.optString("key"), o.optString("serverId").ifEmpty { null }, false)
            "playTitle" -> ok = open(c, o.optString("key"), o.optString("serverId").ifEmpty { null }, true)
            "queueAdd" -> TvQueue.add(o.optString("key"), o.optString("serverId").ifEmpty { null }, o.optString("title"))
            "queueClear" -> TvQueue.clear()
            "settingsGet" -> extra.put("settings", CompanionSettings.export(c))
            "settingsPut" -> ok = o.optJSONObject("settings")?.let { s -> onMain { CompanionSettings.import(c, s) } ?: 0 }?.let { it > 0 } ?: false
            "text" -> ok = TvTyping.type(o.optString("id"))
            "key" -> ok = pressKey(c, o.optString("id"))
            "wake" -> { NativeScreensaver.wakeFromRemote(); ok = true }
            else -> ok = false
        }
        // a moment for the player to take it before it is read back
        if (cmd != "state" && cmd != "channels") try { Thread.sleep(250) } catch (_: InterruptedException) { }
        return state(c).put("ok", ok).also { r -> extra.keys().forEach { r.put(it, extra.get(it)) } }
    }

    private fun state(c: Context): JSONObject {
        val r = JSONObject().put("tv", true).put("queue", TvQueue.json())
        val s = onMain { PlayerActivity.remoteCurrent?.remoteState() }
        r.put("typing", TvTyping.state() ?: JSONObject.NULL)
        r.put("player", if (s == null) JSONObject.NULL else JSONObject(s))
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            r.put("vol", am.getStreamVolume(AudioManager.STREAM_MUSIC)).put("volMax", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
        } catch (_: Exception) { }
        return r
    }

    private fun volume(c: Context, delta: Int) {
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, if (delta > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0)
        } catch (_: Exception) { }
    }

    /** A remote key (the phone's pad): sent into this app as if pressed on the TV remote. */
    private fun pressKey(c: Context, name: String): Boolean {
        val code = when (name) {
            "up" -> android.view.KeyEvent.KEYCODE_DPAD_UP; "down" -> android.view.KeyEvent.KEYCODE_DPAD_DOWN
            "left" -> android.view.KeyEvent.KEYCODE_DPAD_LEFT; "right" -> android.view.KeyEvent.KEYCODE_DPAD_RIGHT
            "ok" -> android.view.KeyEvent.KEYCODE_DPAD_CENTER; "back" -> android.view.KeyEvent.KEYCODE_BACK
            "menu" -> android.view.KeyEvent.KEYCODE_MENU; else -> return false
        }
        NativeScreensaver.wakeFromRemote()
        try { android.app.Instrumentation().sendKeyDownUpSync(code); return true } catch (e: Exception) { android.util.Log.w("TvRemote", "key failed: ${e.message}"); return false }
    }

    /** SPTV channels as the guide lists them, with what is on now. */
    private fun channels(c: Context): JSONArray {
        val st = SptvController.store(c)
        val now = System.currentTimeMillis()
        val a = JSONArray()
        st.channels().filter { !it.hidden }.sortedWith(compareByDescending<com.servermanagerportal.mediaplayer.sptv.Channel> { it.favorite }.thenBy { it.number }).forEach { ch ->
            val p = SptvEngine.onNow(st.state(ch), now)?.first
            a.put(JSONObject().put("id", ch.id).put("number", ch.number).put("name", ch.name).put("fav", ch.favorite)
                .put("now", p?.let { if (it.showTitle.isNotEmpty()) it.showTitle + " · " + it.title else it.title } ?: ""))
        }
        return a
    }

    /** Closes the player in front (what Back does) and waits for it to go. */
    private fun closePlayer(): Boolean {
        val p = PlayerActivity.remoteCurrent ?: return true
        onMain { p.remoteDo("stop", 0, "") }
        val end = System.currentTimeMillis() + 3000
        while (PlayerActivity.remoteCurrent != null && System.currentTimeMillis() < end) try { Thread.sleep(100) } catch (_: InterruptedException) { }
        return PlayerActivity.remoteCurrent == null
    }

    private fun tune(c: Context, id: String): Boolean {
        if (id.isEmpty()) return false
        if (!closePlayer()) return false
        Thread { try { SptvController.playChannel(c, id) } catch (e: Exception) { android.util.Log.w("TvRemote", "tune failed: ${e.message}") } }.start()
        return true
    }

    /** A title: its page on the TV, or (when [play]) playing it. A player in front is closed first (as Back would). */
    private fun open(c: Context, key: String, serverId: String?, play: Boolean): Boolean {
        if (key.isEmpty() || !key.all { it.isDigit() }) return false
        if (!closePlayer()) return false
        NativeScreensaver.wakeFromRemote()
        Thread {
            try {
                if (play) NativeNavigator.playFromRemote(c, key, serverId) else NativeNavigator.open(c, key, serverId)
            } catch (e: Exception) { android.util.Log.w("TvRemote", "open failed: ${e.message}") }
        }.start()
        return true
    }
}
