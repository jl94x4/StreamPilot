package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import com.servermanagerportal.mediaplayer.data.AppPrefs
import org.json.JSONObject

/**
 * Settings > Title pages > Trailer preview: four seconds after a movie / show page opens, its trailer (a Plex extra) plays quietly behind the page,
 * fades in over the backdrop, and fades out when it ends. It ends for good on that title once the page is left or Play is pressed; a transcoded
 * trailer's server session is stopped with it. The web page's TrailerPreview, native.
 */
object NativeTrailerPreview {
    private const val DELAY_MS = 4000L
    private const val VOLUME = 0.6f
    private val main = Handler(Looper.getMainLooper())

    private var target = ""          // "<pageKey>:<trailerKey>" being shown / waited for
    private val done = HashSet<String>()
    private var player: ExoPlayer? = null
    private var layer: View? = null
    private var session: Pair<String, JSONObject>? = null   // transcode session to stop: (sessionId, body)
    private var start: Runnable? = null
    private var scrimView: View? = null
    private var hint: View? = null
    private var visible = false      // the first frame is on screen
    private var expanded = false     // full screen: the page's UI is hidden, same player carries on
    private var manual = false       // "Trailer on Up": only the arrow is shown; nothing plays until Up is pressed
    private var loading = false
    private var armedCtx: android.content.Context? = null
    private var armedTrailer = ""
    private var armedServer: String? = null

    /** The open page's item and its trailer's ratingKey (null when the page has none / it is not a movie or show). */
    @JvmStatic fun sync(context: android.content.Context, item: JSONObject?, trailerKey: String?, serverId: String?, mode: Int) {
        main.post { syncNow(context, item, trailerKey, serverId, mode) }
    }

    private fun syncNow(context: android.content.Context, item: JSONObject?, trailerKey: String?, serverId: String?, mode: Int) {
        val type = item?.optString("type").orEmpty()
        val want = if (mode == 0 || item == null || trailerKey.isNullOrEmpty() || (type != "movie" && type != "show")) "" else item.optString("ratingKey") + ":" + trailerKey
        if (want == target) return
        stopNow()
        if (want.isEmpty() || done.contains(want)) return
        target = want
        if (mode == 2) {
            manual = true
            armedCtx = context.applicationContext; armedTrailer = trailerKey!!; armedServer = serverId
            arm()
            return
        }
        manual = false
        val mine = want
        val run = Runnable { begin(context.applicationContext, mine, trailerKey!!, serverId) }
        start = run
        main.postDelayed(run, DELAY_MS)
    }

    /** The page was left, Play was pressed, or the app paused: the preview ends for good on this title. */
    @JvmStatic fun stop() { main.post { stopNow() } }

    private fun stopNow() {
        main.removeCallbacks(start ?: Runnable { })
        start = null
        if (target.isNotEmpty() && !manual) done.add(target)
        target = ""
        manual = false
        loading = false
        teardown(fade = false)
    }

    private fun begin(context: android.content.Context, mine: String, trailerKey: String, serverId: String?) {
        Thread {
            try {
                val routes = NativeItemExtras.routes(context)
                val play = routes.handle("/api/media-player/play/$trailerKey", "GET", PlayerLauncher.playQuery(serverId, 0L, null), JSONObject(), setOf("all")) ?: run { main.post { loading = false }; return@Thread }
                val src = play.optString("src", "")
                if (src.isEmpty() || src.contains("/api/media-player/")) { main.post { loading = false }; return@Thread }
                val clientId = AppPrefs(context).get("plexClient.plexClientId")?.takeIf { it.isNotEmpty() } ?: "streampilot-android"
                val headers = PlayerLauncher.headers(src, clientId)
                val sid = play.optString("sessionId", "")
                val stopBody = if (sid.isNotEmpty() && src.contains("transcode")) JSONObject().put("sessionId", sid).put("serverId", serverId ?: "").put("ratingKey", trailerKey) else null
                main.post { if (target == mine) show(context, mine, src, headers, sid, stopBody) else stopRemote(context, sid, stopBody) }
            } catch (e: Exception) { android.util.Log.w("NativeTrailer", "no preview: ${SpLog.msg(e)}"); main.post { loading = false } }
        }.start()
    }

    private fun stopRemote(context: android.content.Context, sid: String, body: JSONObject?) {
        if (body == null || sid.isEmpty()) return
        Thread { try { NativeItemExtras.routes(context).handle("/api/media-player/stop", "POST", "", body, setOf("all")) } catch (ex: Exception) { SpLog.swallowed(ex) } }.start()
    }

    private fun show(context: android.content.Context, mine: String, src: String, headers: JSONObject, sid: String, stopBody: JSONObject?) {
        val activity: Activity = NativeHomePlugin.instance?.activity ?: return
        try {
            layer?.let { old -> hint?.animate()?.cancel(); NativeHomePlugin.instance?.removeLayer(old) }
            val props = HashMap<String, String>()
            headers.keys().forEach { props[it] = headers.optString(it) }
            val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(props).setAllowCrossProtocolRedirects(true)
            val exo = ExoPlayer.Builder(activity).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
            val frame = AspectRatioFrameLayout(activity).apply { setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_ZOOM) }
            val tv = TextureView(activity)
            frame.addView(tv, FrameLayout.LayoutParams(-1, -1))
            val root = FrameLayout(activity)
            root.addView(frame, FrameLayout.LayoutParams(-1, -1, android.view.Gravity.CENTER))
            // dark from the left and the bottom, so the page's text stays readable over moving pictures
            val scrim = View(activity)
            scrim.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.argb(235, 6, 11, 20), Color.argb(150, 6, 11, 20), Color.argb(40, 6, 11, 20)))
            root.addView(scrim, FrameLayout.LayoutParams(-1, -1))
            val arrow = makeArrow(activity, root)
            hint = arrow
            root.alpha = 0f
            exo.setVideoTextureView(tv)
            exo.volume = VOLUME
            exo.addListener(object : Player.Listener {
                override fun onVideoSizeChanged(size: VideoSize) { if (size.height > 0) frame.setAspectRatio(size.width * size.pixelWidthHeightRatio / size.height) }
                override fun onRenderedFirstFrame() { if (player === exo) { visible = true; loading = false; root.animate().alpha(1f).setDuration(if (manual) 200 else 600).start(); if (manual) setExpanded(true) else pulse() } }
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED && player === exo) finish() }
                override fun onPlayerError(error: PlaybackException) { android.util.Log.w("NativeTrailer", "playback failed: ${error.errorCodeName}"); if (player === exo) finish() }
            })
            player = exo
            layer = root
            scrimView = scrim
            session = if (stopBody != null) Pair(sid, stopBody) else null
            NativeHomePlugin.instance?.addUnderPage(root)
            exo.setMediaItem(MediaItem.fromUri(src))
            exo.prepare()
            exo.playWhenReady = true
        } catch (e: Exception) { android.util.Log.w("NativeTrailer", "show failed: ${SpLog.msg(e)}"); teardown(false) }
    }

    /** The slow pulsing arrow at the top middle: Up watches the trailer full screen. */
    private fun makeArrow(activity: Activity, root: FrameLayout): View {
        run {
            val k = activity.resources.displayMetrics.widthPixels / 1920f
            val d = (48 * k).toInt()
            val arrow = object : View(activity) {
                private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    style = android.graphics.Paint.Style.STROKE; color = Color.WHITE; strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND; strokeWidth = 3.2f * k
                }
                override fun onDraw(c: android.graphics.Canvas) {
                    val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0) }
                    c.drawCircle(width / 2f, height / 2f, width / 2f, bg)
                    val u = width / 24f
                    val path = android.graphics.Path()
                    path.moveTo(6f * u, 14.5f * u); path.lineTo(12f * u, 8.5f * u); path.lineTo(18f * u, 14.5f * u)
                    c.drawPath(path, paint)
                }
            }
            arrow.alpha = 0f
            root.addView(arrow, FrameLayout.LayoutParams(d, d, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL).apply { topMargin = (22 * k).toInt() })
            return arrow
        }
    }

    /** "Trailer on Up": a layer holding only the arrow; the trailer is fetched and played when Up is pressed. */
    private fun arm() {
        val activity = NativeHomePlugin.instance?.activity ?: return
        try {
            val root = FrameLayout(activity)
            val arrow = makeArrow(activity, root)
            hint = arrow
            layer = root
            visible = true
            NativeHomePlugin.instance?.addUnderPage(root)
            pulse()
        } catch (e: Exception) { android.util.Log.w("NativeTrailer", "arm failed: ${SpLog.msg(e)}") }
    }

    /** The trailer ended (or broke): fade out, release, and do not start it again on this title. */
    private fun finish() {
        if (manual) { teardown(fade = false); arm(); return }
        if (target.isNotEmpty()) done.add(target)
        target = ""
        teardown(fade = true)
    }

    private fun teardown(fade: Boolean) {
        if (expanded) setExpanded(false)
        visible = false
        hint?.animate()?.cancel()
        hint = null
        scrimView = null
        val exo = player
        val root = layer
        val s = session
        player = null
        layer = null
        session = null
        if (s != null) NativeHomePlugin.instance?.activity?.applicationContext?.let { stopRemote(it, s.first, s.second) }
        val release = {
            try { exo?.release() } catch (ex: Exception) { SpLog.swallowed(ex) }
            if (root != null) NativeHomePlugin.instance?.removeLayer(root)
        }
        if (fade && root != null) root.animate().alpha(0f).setDuration(500).withEndAction { release() }.start() else release()
    }

    /**
     * The remote while a trailer plays behind a title page: Up from the Watch row opens it full screen (the same player, nothing restarts);
     * full screen, OK pauses / resumes, Down or Back shrinks it back. Returns true when the key was used.
     */
    @JvmStatic fun onKey(event: android.view.KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == android.view.KeyEvent.ACTION_DOWN
        if (expanded) {
            if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN || code == android.view.KeyEvent.KEYCODE_VOLUME_MUTE) return false
            val exo = player ?: return true
            if (code == android.view.KeyEvent.KEYCODE_BACK) { if (!down) leaveFull(); return true }
            if (!down || event.repeatCount > 0) return true
            when (code) {
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> leaveFull()
                android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    exo.playWhenReady = !exo.playWhenReady
            }
            return true
        }
        val focusedKey = NativeHomePlugin.instance?.pageFocusedKey().orEmpty()
        // the description block sits above the buttons: Up goes there first, and Up again from it starts the trailer
        val trailerUp = focusedKey == "syn~" || (focusedKey.startsWith("act~") && NativeHomePlugin.instance?.pageHasDescription() != true)
        // music playing behind the pages: Up is for its widget, not a trailer over the song
        val song = PlayerBridge.get().activity()?.nowPlayingChip() != null
        if (code == android.view.KeyEvent.KEYCODE_DPAD_UP && visible && trailerUp && !song) {
            if (!down) return true
            if (event.repeatCount > 0) return true
            // still scrolled down (the title and logo are off the top): this Up goes back to the top, the next one plays the trailer
            val plugin = NativeHomePlugin.instance
            if (plugin != null && plugin.pageScrolledDown()) { plugin.pageScrollToTop(); return true }
            if (player != null) { setExpanded(true); return true }
            if (manual && !loading) {
                loading = true
                val ctx = armedCtx
                if (ctx != null) begin(ctx, target, armedTrailer, armedServer)
                return true
            }
            return true
        }
        return false
    }

    /** Down / Back from full screen: back to the page; "Trailer on Up" stops the trailer and keeps the arrow. */
    private fun leaveFull() {
        if (manual) { teardown(fade = false); arm() } else setExpanded(false)
    }

    /** The arrow's slow rise and fall (2.4 s, as the web's pulse); not while full screen or after the preview is gone. */
    private fun pulse() {
        val h = hint ?: return
        if (expanded || !visible) return
        h.translationY = 4f
        h.animate().alpha(0.9f).translationY(-3f).setDuration(1200).withEndAction {
            if (hint === h && !expanded && visible) h.animate().alpha(0.25f).translationY(4f).setDuration(1200).withEndAction { if (hint === h) pulse() }.start()
        }.start()
    }

    private fun setExpanded(on: Boolean) {
        expanded = on
        scrimView?.animate()?.alpha(if (on) 0f else 1f)?.setDuration(300)?.start()
        if (on) { hint?.animate()?.cancel(); hint?.alpha = 0f } else pulse()
        NativeHomePlugin.instance?.setTitleUiHidden(on)
    }
}
