package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.SubtitleAutoSync
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Subtitle auto-sync for the native player with no page: the sidecar SRT's cue starts against the server's speech onsets. */
object NativeSubtitleSync {
    /** [available, offsetMs] for the title, or null when the lookup failed. Blocking: call off the main thread. */
    @JvmStatic
    fun run(context: Context, ratingKey: String, sidecarUrl: String): IntArray? {
        return try {
            var cues: List<Long> = emptyList()
            if (sidecarUrl.isNotBlank()) {
                try {
                    val c = URL(sidecarUrl).openConnection() as HttpURLConnection
                    c.connectTimeout = 8000; c.readTimeout = 8000
                    if (c.responseCode in 200..299) cues = SubtitleAutoSync.parseSrtCueStartsMs(c.inputStream.bufferedReader().readText())
                    c.disconnect()
                } catch (ex: Exception) { SpLog.swallowed(ex) }
            }
            val voice = NativeItemExtras.routes(context).handle("/api/media-player/item/" + URLEncoder.encode(ratingKey, "UTF-8") + "/voice-activity", "GET", "", JSONObject(), setOf("all"))
                ?: return null
            val speech = ArrayList<Long>()
            val arr = voice.optJSONArray("speechMs")
            for (i in 0 until (arr?.length() ?: 0)) speech.add(arr!!.optLong(i))
            intArrayOf(if (voice.optBoolean("available")) 1 else 0, SubtitleAutoSync.computeOffsetMs(cues, speech))
        } catch (e: Exception) {
            android.util.Log.w("SubtitleSync", "auto-sync failed: ${SpLog.msg(e)}")
            null
        }
    }
}
