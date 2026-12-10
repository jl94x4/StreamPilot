package com.servermanagerportal.mediaplayer.owp

import android.os.Handler
import android.os.SystemClock
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player

/**
 * [OwpPlayback] over an ExoPlayer. ExoPlayer is only touched on its own thread ([handler]); the snapshot the party reads is
 * rebuilt there on every player event and every [POLL_MS] while attached, so a read from another thread is cheap and safe.
 */
class ExoOwpPlayback(private val player: Player, private val handler: Handler) : OwpPlayback {
    @Volatile override var snapshot: PlayerSnapshot = read(firstFrame = false)
        private set
    private var firstFrame = false
    private var attached = false

    private val poll = object : Runnable {
        override fun run() { if (attached) { refresh(); handler.postDelayed(this, POLL_MS) } }
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() { firstFrame = true; refresh() }
        override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) { firstFrame = false; refresh() }
        override fun onPlaybackStateChanged(playbackState: Int) = refresh()
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) = refresh()
        override fun onIsPlayingChanged(isPlaying: Boolean) = refresh()
        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) = refresh()
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) = refresh()
    }

    private fun read(firstFrame: Boolean) = PlayerSnapshot(
        positionMs = player.currentPosition, atMs = SystemClock.elapsedRealtime(), playWhenReady = player.playWhenReady,
        buffering = player.playbackState == Player.STATE_BUFFERING, ended = player.playbackState == Player.STATE_ENDED,
        speed = player.playbackParameters.speed.toDouble(), durationMs = player.duration.takeIf { it > 0 } ?: 0L, firstFrame = firstFrame,
    )

    private fun refresh() { snapshot = read(firstFrame) }

    /** Starts following the player (call on the player's thread, or post it). */
    fun attach() { handler.post { if (!attached) { attached = true; firstFrame = player.playbackState == Player.STATE_READY; player.addListener(listener); refresh(); handler.postDelayed(poll, POLL_MS) } } }

    fun detach() { handler.post { if (attached) { attached = false; player.removeListener(listener); handler.removeCallbacks(poll) } } }

    private fun run(done: (Throwable?) -> Unit, work: () -> Unit) {
        handler.post { try { work(); refresh(); done(null) } catch (e: Exception) { done(e) } }
    }

    override fun setPlayWhenReady(play: Boolean, done: (Throwable?) -> Unit) = run(done) { player.playWhenReady = play }
    /**
     * The app's player snaps seeks to the nearest keyframe (`CLOSEST_SYNC`), which can land seconds from the room's position and make
     * the room seek again and again. A room seek is exact; the player's own setting comes back right after (the playback thread
     * handles the messages in order, so the seek uses the exact setting).
     */
    override fun seekTo(positionMs: Long, done: (Throwable?) -> Unit) = run(done) {
        val exo = player as? androidx.media3.exoplayer.ExoPlayer
        val before = exo?.seekParameters
        exo?.setSeekParameters(androidx.media3.exoplayer.SeekParameters.EXACT)
        player.seekTo(positionMs)
        if (exo != null && before != null) exo.setSeekParameters(before)
    }
    override fun setSpeed(speed: Double, done: (Throwable?) -> Unit) = run(done) { player.playbackParameters = PlaybackParameters(speed.toFloat()) }

    private companion object { const val POLL_MS = 500L }
}
