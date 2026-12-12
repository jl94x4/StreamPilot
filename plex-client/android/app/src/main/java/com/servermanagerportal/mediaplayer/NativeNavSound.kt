package com.servermanagerportal.mediaplayer

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/**
 * Settings > Appearance > Navigation sound: the page's remote sounds (`navSounds.ts`, Web Audio), synthesised here the same way:
 * short sine / triangle / square tones, played from the key presses. Samples are rendered once and kept.
 */
object NativeNavSound {
    private class Tone(val wave: Char, val from: Double, val to: Double, val ms: Int, val gain: Double, val delay: Double = 0.0)

    private fun t(wave: Char, from: Double, ms: Int, gain: Double, to: Double = 0.0, delay: Double = 0.0) = Tone(wave, from, to, ms, gain, delay)

    private val sounds: Map<String, Map<String, List<Tone>>> = mapOf(
        "soft" to mapOf("move" to listOf(t('s', 720.0, 38, 0.05)), "select" to listOf(t('s', 880.0, 70, 0.07, 990.0)), "back" to listOf(t('s', 600.0, 70, 0.06, 480.0))),
        "click" to mapOf("move" to listOf(t('t', 2400.0, 12, 0.07)), "select" to listOf(t('t', 1800.0, 22, 0.09)), "back" to listOf(t('t', 1200.0, 22, 0.08))),
        "pop" to mapOf("move" to listOf(t('s', 900.0, 45, 0.08, 320.0)), "select" to listOf(t('s', 1200.0, 70, 0.1, 420.0)), "back" to listOf(t('s', 520.0, 70, 0.09, 220.0))),
        "chime" to mapOf("move" to listOf(t('s', 1319.0, 90, 0.035)),
            "select" to listOf(t('s', 784.0, 180, 0.05), t('s', 1175.0, 220, 0.045, delay = 0.07)),
            "back" to listOf(t('s', 1175.0, 160, 0.045), t('s', 784.0, 200, 0.04, delay = 0.07))),
        "retro" to mapOf("move" to listOf(t('q', 660.0, 30, 0.025)),
            "select" to listOf(t('q', 523.0, 45, 0.03), t('q', 784.0, 60, 0.03, delay = 0.045)),
            "back" to listOf(t('q', 784.0, 45, 0.03), t('q', 392.0, 60, 0.03, delay = 0.045))),
    )

    private const val RATE = 22050
    @Volatile var style = "off"
    private val cache = HashMap<String, ShortArray>()
    @Volatile private var lastMoveAt = 0L

    private fun render(tones: List<Tone>): ShortArray {
        val total = tones.maxOf { ((it.delay * 1000).toInt() + it.ms) } + 20
        val out = DoubleArray(total * RATE / 1000)
        for (tone in tones) {
            val start = (tone.delay * RATE).toInt()
            val n = tone.ms * RATE / 1000
            var phase = 0.0
            for (i in 0 until n) {
                val p = i.toDouble() / n
                val f = if (tone.to > 0) tone.from * Math.pow(tone.to / tone.from, p) else tone.from
                phase += 2 * PI * f / RATE
                val w = when (tone.wave) {
                    't' -> 2 / PI * Math.asin(sin(phase))
                    'q' -> if (sin(phase) >= 0) 1.0 else -1.0
                    else -> sin(phase)
                }
                val fadeIn = Math.min(1.0, i / (0.004 * RATE))
                val env = fadeIn * exp(ln(0.0001) * p * 0.6)
                if (start + i < out.size) out[start + i] += w * tone.gain * env
            }
        }
        return ShortArray(out.size) { (out[it].coerceIn(-1.0, 1.0) * 32767 * 2.2).toInt().coerceIn(-32768, 32767).toShort() }
    }

    private fun play(choice: String, kind: String) {
        val tones = sounds[choice]?.get(kind) ?: return
        val pcm = synchronized(cache) { cache.getOrPut("$choice/$kind") { render(tones) } }
        Thread {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.size * 2).setTransferMode(AudioTrack.MODE_STATIC).build()
                track.write(pcm, 0, pcm.size)
                track.setNotificationMarkerPosition(pcm.size)
                track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
                    override fun onMarkerReached(t: AudioTrack) { t.release() }
                    override fun onPeriodicNotification(t: AudioTrack) {}
                })
                track.play()
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.start()
    }

    /** Settings previews a choice as it is picked. */
    fun preview(choice: String) { if (choice != "off") play(choice, "select") }

    /** A remote key on the native screens: arrows tick (one per 45 ms at most), OK clicks, Back drops. */
    fun key(code: Int) {
        val s = style
        if (s == "off") return
        when (code) {
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_LEFT, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val now = System.currentTimeMillis()
                if (now - lastMoveAt < 45) return
                lastMoveAt = now
                play(s, "move")
            }
            android.view.KeyEvent.KEYCODE_DPAD_CENTER, android.view.KeyEvent.KEYCODE_ENTER -> play(s, "select")
            android.view.KeyEvent.KEYCODE_BACK -> play(s, "back")
        }
    }
}
