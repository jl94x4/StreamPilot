package com.servermanagerportal.mediaplayer.owp

/** Keeping the local player on the room's timeline (a port of `reconcile.js`, SDK.md 11.2). Pure: the caller runs the actions and keeps `nudging`. */
object OwpReconcile {
    private const val DEADBAND_MS = 350
    private const val NUDGE_EXIT_MS = 150
    private const val SEEK_MS = 2000
    private const val SEEK_ONLY_MS = 1000
    private const val NUDGE = 0.04
    private const val SEEK_LEAD_MS = 250
    private const val SEEK_COOLDOWN_MS = 2000
    private const val HELD_SEEK_MS = 500
    private const val END_MARGIN_MS = 1000
    private const val RATE_EPSILON = 0.001

    class Player(
        val positionMs: Double, val paused: Boolean, val buffering: Boolean, val durationMs: Double?,
        val canSetRate: Boolean, val rate: Double, val seekAccuracyMs: Double,
    )

    class Input(
        val room: RoomState, val durationMs: Double, val serverNowMs: Double, val offsetMs: Double,
        val player: Player, val nudging: Boolean, val sinceSeekMs: Double?,
    )

    /** One player action: "pause", "play", "setRate" (with [rate]) or "seek" (with [positionMs]). */
    class Action(val kind: String, val rate: Double? = null, val positionMs: Double? = null)
    class Result(val actions: List<Action>, val nudging: Boolean, val playInMs: Double?)
    class Hold(val holdAtMs: Double, val playInMs: Double?)

    fun seekThreshold(ms: Double, seekAccuracyMs: Double) = Math.max(ms, seekAccuracyMs)

    private fun endLimit(durationMs: Double?): Double? = if (durationMs != null && durationMs > 0) Math.max(0.0, durationMs - END_MARGIN_MS) else null
    private fun clampLocal(x: Double, durationMs: Double?): Double {
        val end = endLimit(durationMs)
        return if (end == null) Math.max(0.0, x) else Math.min(Math.max(0.0, x), end)
    }

    /** Where a held player waits, and when it may start; null when the player is not held (it follows the running room). */
    fun holdPoint(room: RoomState, offsetMs: Double, serverNowMs: Double, playerDurationMs: Double?): Hold? {
        val anchor = room.positionMs + offsetMs
        var playIn: Double? = null
        if (room.phase == "playing") {
            val startAt = room.atMs + (if (anchor < 0) -anchor / room.rate else 0.0)
            if (serverNowMs >= startAt) return null
            playIn = Math.ceil(startAt - serverNowMs)
        }
        return Hold(clampLocal(anchor, playerDurationMs), playIn)
    }

    private fun roomPosition(room: RoomState, durationMs: Double, t: Double): Double {
        if (room.phase != "playing") return room.positionMs.toDouble()
        val moved = Math.max(0.0, t - room.atMs) * room.rate
        return Math.min(Math.floor(room.positionMs + moved), durationMs)
    }

    fun step(input: Input): Result {
        val actions = ArrayList<Action>()
        val room = input.room; val player = input.player
        if (room.phase == "idle") return Result(actions, false, null)
        val rate = room.rate
        val accuracy = player.seekAccuracyMs
        val cooled = input.sinceSeekMs == null || input.sinceSeekMs >= SEEK_COOLDOWN_MS
        fun setRate(want: Double) {
            if (player.canSetRate && Math.abs(player.rate - want) > RATE_EPSILON) actions.add(Action("setRate", rate = Math.round(want * 1e6) / 1e6))
        }
        val hold = holdPoint(room, input.offsetMs, input.serverNowMs, player.durationMs)
        if (hold != null) {
            if (!player.paused) actions.add(Action("pause"))
            setRate(rate)
            if (Math.abs(player.positionMs - hold.holdAtMs) > seekThreshold(HELD_SEEK_MS.toDouble(), accuracy) && cooled) actions.add(Action("seek", positionMs = hold.holdAtMs))
            return Result(actions, false, hold.playInMs)
        }
        val end = endLimit(player.durationMs)
        val target = Math.max(0.0, roomPosition(room, input.durationMs, input.serverNowMs) + input.offsetMs)
        var nudging = input.nudging && player.canSetRate
        if (end != null && target >= end && player.positionMs >= end) { setRate(rate); return Result(actions, false, null) }
        if (player.buffering) return Result(actions, nudging, null)
        val drift = player.positionMs - target
        val size = Math.abs(drift)
        var seek = false
        if (player.canSetRate) {
            if (size > seekThreshold(SEEK_MS.toDouble(), accuracy)) { nudging = false; seek = cooled }
            else if (nudging) nudging = size >= NUDGE_EXIT_MS
            else if (size > DEADBAND_MS) nudging = true
        } else if (size > seekThreshold(SEEK_ONLY_MS.toDouble(), accuracy)) seek = cooled
        setRate(if (nudging) rate * (if (drift > 0) 1 - NUDGE else 1 + NUDGE) else rate)
        if (seek) actions.add(Action("seek", positionMs = clampLocal(target + SEEK_LEAD_MS, player.durationMs)))
        if (player.paused) actions.add(Action("play"))
        return Result(actions, nudging, null)
    }
}
