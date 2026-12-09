package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * What the Settings page's Save writes, done natively (`handleSave` of MediaPlayerSettings): the draft goes to the player settings
 * store (`writePlayerSettings`) and to the direct store (`PUT /settings` in plexDirect: the whole normalised settings overlaid on what is
 * there), and the Home poster choice goes to the hero config (the billboard mode and its season switch are kept as they are).
 * Same keys as the page, under [prefix]. Unused while the WebView owns the settings; it is the native replacement for the day it goes.
 */
class SettingsSave(private val store: KeyValueWriter, private val prefix: String = UserDataImporter.NATIVE_PREFIX) {
    private val players = PlayerSettingsStore(store, prefix)
    private val direct = DirectSettingsStore(store, prefix)

    /** Save [draft]: the normalised settings that were written. The hero config is only rewritten when the poster choice [cwSeasonPoster] changed. */
    fun save(draft: SettingsDraft): JSONObject {
        val wasPoster = draft.savedCwSeasonPoster
        val poster = draft.cwSeasonPoster
        val settings = draft.save()
        players.write(settings)
        direct.update(settings)
        if (poster != wasPoster) writeHero(poster)
        return settings
    }

    /** Write one heart (or any press the page saves at once): the settings go out whole, as `saveLibraryPicks` does. */
    fun saveNow(settings: JSONObject): JSONObject {
        val next = PlayerSettingsModel.normalize(settings)
        players.write(next)
        direct.update(next)
        return next
    }

    private fun writeHero(seasonPoster: Boolean) {
        val key = prefix + PlayerMemory.HERO_CONFIG
        val current = PlayerMemory(store, prefix).heroConfig()
        store.put(key, current.put("continueWatchingSeasonPoster", seasonPoster).toString())
    }
}
