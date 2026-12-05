package com.servermanagerportal.mediaplayer.owp

import org.json.JSONObject

/** What the app supplies to find the files it can play for a room's media (SDK.md 9). */
interface OwpResolver {
    /** Calls [done] with the candidates, or an error. [signal] aborts when the answer is no longer wanted. */
    fun resolve(media: JSONObject, signal: OwpSignal, done: (List<Candidate>?, Throwable?) -> Unit)
}

/** The app's player as the party drives it (SDK.md 16.4). Commands report back through their callbacks, once each. */
interface OwpPlayerAdapter {
    val positionMs: Double
    val paused: Boolean
    val buffering: Boolean
    val durationMs: Double?
    val firstFrameShown: Boolean
    /** How closely a seek lands, in ms; anything that is not an integer of 0 or more counts as 0. */
    val seekAccuracyMs: Double get() = 0.0
    val canSetRate: Boolean get() = false
    fun play(done: (Throwable?) -> Unit)
    fun pause(done: (Throwable?) -> Unit)
    fun seek(positionMs: Double, done: (Throwable?) -> Unit)
    fun setRate(rate: Double, done: (Throwable?) -> Unit) { done(null) }
}

/** A candidate with its duration difference to the room's media, when known. */
class OwpCandidateEntry(val candidate: Candidate, val deltaMs: Long?)

/** A file that is not the room's media but close, offered to the user. */
class OwpMismatch(val candidate: Candidate, val deltaMs: Long)
