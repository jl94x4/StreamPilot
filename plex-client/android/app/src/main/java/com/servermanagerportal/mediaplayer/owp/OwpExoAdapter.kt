package com.servermanagerportal.mediaplayer.owp

/** What the app's player looked like at one moment; [atMs] is the monotonic clock when it was read. */
class PlayerSnapshot(
    val positionMs: Long, val atMs: Long, val playWhenReady: Boolean, val buffering: Boolean, val ended: Boolean,
    val speed: Double, val durationMs: Long, val firstFrame: Boolean,
)

/** The few things the party needs from the real player, from any thread. The snapshot is kept fresh by the player's own thread. */
interface OwpPlayback {
    val snapshot: PlayerSnapshot
    fun setPlayWhenReady(play: Boolean, done: (Throwable?) -> Unit)
    fun seekTo(positionMs: Long, done: (Throwable?) -> Unit)
    fun setSpeed(speed: Double, done: (Throwable?) -> Unit)
}

/**
 * The party's view of the native player (what `MediaPlayerVideo.tsx` hands the SDK for the web player): position, paused,
 * buffering, first frame, a 700 ms seek accuracy, and the four commands. A command also marks the player as being driven
 * by the room for 600 ms ([applyingRemote]), so the player's own pause / seek reports are not sent back as the user's.
 */
class OwpExoAdapter(private val playback: OwpPlayback, private val nowMs: () -> Long) : OwpPlayerAdapter {
    @Volatile private var remoteUntil = Long.MIN_VALUE

    /** True while the room's last command is still settling. */
    val applyingRemote: Boolean get() = nowMs() < remoteUntil

    private fun marked(done: (Throwable?) -> Unit): (Throwable?) -> Unit {
        remoteUntil = nowMs() + REMOTE_WINDOW_MS
        return { e -> remoteUntil = nowMs() + REMOTE_WINDOW_MS; done(e) }
    }

    override val positionMs: Double get() {
        val s = playback.snapshot
        val moving = s.playWhenReady && !s.buffering && !s.ended
        val at = if (moving) s.positionMs + Math.max(0L, nowMs() - s.atMs) * s.speed else s.positionMs.toDouble()
        return Math.max(0.0, Math.floor(at))
    }
    override val paused: Boolean get() = !playback.snapshot.playWhenReady
    override val buffering: Boolean get() = playback.snapshot.let { it.playWhenReady && it.buffering }
    override val durationMs: Double? get() = playback.snapshot.durationMs.takeIf { it > 0 }?.toDouble()
    override val firstFrameShown: Boolean get() = playback.snapshot.firstFrame
    override val seekAccuracyMs: Double get() = 700.0
    override val canSetRate: Boolean get() = true

    override fun play(done: (Throwable?) -> Unit) = playback.setPlayWhenReady(true, marked(done))
    override fun pause(done: (Throwable?) -> Unit) = playback.setPlayWhenReady(false, marked(done))
    override fun seek(positionMs: Double, done: (Throwable?) -> Unit) = playback.seekTo(Math.max(0L, positionMs.toLong()), marked(done))
    override fun setRate(rate: Double, done: (Throwable?) -> Unit) = playback.setSpeed(rate, marked(done))

    private companion object { const val REMOTE_WINDOW_MS = 600L }
}
