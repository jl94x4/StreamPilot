package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The Settings page's edit state, held natively: the saved settings, the draft the person is changing, the Home poster choice that
 * is saved with the hero config rather than the player settings, and what Save / Discard do with them (`usePlayerSettings` plus
 * the `heroDirty` part of `MediaPlayerSettings`). A row press arrives as a [SettingsSchema.Patch] from [SettingsSchema.press].
 */
class SettingsDraft(saved: JSONObject, savedCwSeasonPoster: Boolean = false) {
    var saved: JSONObject = PlayerSettingsModel.normalize(saved); private set
    var draft: JSONObject = copy(this.saved); private set
    var savedCwSeasonPoster = savedCwSeasonPoster; private set
    var cwSeasonPoster = savedCwSeasonPoster; private set

    /** `playerDirty || heroDirty`: Save and Discard light up. */
    val dirty: Boolean get() = canon(saved) != canon(draft) || savedCwSeasonPoster != cwSeasonPoster

    /** Take one press's result. A heart also lands in the saved settings at once (the page writes it and saves it on the spot). */
    fun apply(patch: SettingsSchema.Patch) {
        draft = copy(patch.settings)
        patch.cwSeasonPoster?.let { cwSeasonPoster = it }
        if (patch.immediate) {
            val picks = draft.optJSONObject("homeLibraries")
            saved = PlayerSettingsModel.normalize(copy(saved).put("homeLibraries", picks?.let { copy(it) } ?: JSONObject()))
        }
    }

    fun discard() {
        draft = copy(saved)
        cwSeasonPoster = savedCwSeasonPoster
    }

    /** Save: the draft becomes the saved settings. The caller writes them (store and server) and the Home poster choice (hero config) when it changed. */
    fun save(): JSONObject {
        saved = PlayerSettingsModel.normalize(draft)
        draft = copy(saved)
        savedCwSeasonPoster = cwSeasonPoster
        return copy(saved)
    }

    private companion object {
        fun copy(o: JSONObject) = JSONObject(o.toString())

        /** The same JSON whatever order the keys were added in. */
        fun canon(v: Any?): String = when (v) {
            is JSONObject -> v.keys().asSequence().sorted().joinToString(",", "{", "}") { "\"$it\":" + canon(v.opt(it)) }
            is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canon(v.opt(it)) }
            is Number -> v.toDouble().let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }
            else -> JSONObject.quote(v.toString())
        }
    }
}
