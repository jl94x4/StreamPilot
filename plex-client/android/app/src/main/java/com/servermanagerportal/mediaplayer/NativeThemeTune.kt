package com.servermanagerportal.mediaplayer

import android.media.AudioAttributes
import android.media.MediaPlayer
import org.json.JSONObject

/**
 * Settings > Title pages > Play theme tunes: a show's Plex theme song plays once at the Theme music volume (quiet, medium or loud) while its page is open, and stops when the
 * page closes, another title with no theme opens, or the app leaves the screen.
 */
object NativeThemeTune {
    private var player: MediaPlayer? = null
    private var playing = ""

    /** [item] is the open page's item JSON (null when no page is open). */
    @JvmStatic fun sync(item: JSONObject?, enabled: Boolean, volume: String) {
        val url = if (!enabled || item == null) "" else item.optString("themeUrl").let { if (it == "null") "" else it }
        if (url == playing) return
        stop()
        if (url.isEmpty()) return
        playing = url
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            mp.setDataSource(url)
            val level = when (volume) { "quiet" -> 0.15f; "loud" -> 0.8f; else -> 0.4f }
            mp.setVolume(level, level)
            mp.setOnPreparedListener { if (playing == url) it.start() }
            mp.setOnCompletionListener { it.release(); if (player === it) player = null }
            mp.setOnErrorListener { p, _, _ -> p.release(); if (player === p) player = null; true }
            player = mp
            mp.prepareAsync()
        } catch (_: Exception) { player = null }
    }

    @JvmStatic fun stop() {
        playing = ""
        try { player?.release() } catch (ex: Exception) { SpLog.swallowed(ex) }
        player = null
    }
}
