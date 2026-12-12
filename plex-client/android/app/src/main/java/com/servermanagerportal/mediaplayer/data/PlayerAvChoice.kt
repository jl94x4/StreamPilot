package com.servermanagerportal.mediaplayer.data

import android.content.Context

/**
 * Saves an audio / subtitle pick made inside the native player, the way the web player's `onStreamChange` does
 * (`writeAvChoiceFromTracks`), so the title page chips and the next play start on it. With no page mounted nothing else
 * writes it.
 */
object PlayerAvChoice {
    /** Rows are `[id, language, label]`. */
    @JvmStatic
    fun remember(
        context: Context,
        showKey: String?,
        ratingKey: String?,
        audioStreamId: String,
        subtitleStreamId: String,
        audioRows: List<Array<String>>,
        subtitleRows: List<Array<String>>,
    ) {
        if (ratingKey.isNullOrEmpty()) return
        try {
            val memory = PlayerMemory(CapacitorPrefs(context), NativeUserData.dataPrefix())
            memory.writeAvChoiceFromTracks(showKey, ratingKey, audioStreamId, subtitleStreamId, toTracks(audioRows), toTracks(subtitleRows))
        } catch (e: Exception) {
            android.util.Log.w("PlayerAvChoice", "not saved: ${com.servermanagerportal.mediaplayer.SpLog.msg(e)}")
        }
    }

    private fun toTracks(rows: List<Array<String>>): List<PlayerMemory.Companion.AvTrack> = rows.map {
        PlayerMemory.Companion.AvTrack(it[0].ifEmpty { null }, it[1].ifEmpty { null }, it[1].ifEmpty { null }, it[2].ifEmpty { null }, it[2].ifEmpty { null })
    }
}
