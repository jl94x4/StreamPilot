package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The Settings page's edit state, held natively: the saved settings, the draft the person is changing, the Home poster choice that
 * is saved with the hero config rather than the player settings, and what Save / Discard do with them (`usePlayerSettings` plus
 * the `heroDirty` part of `MediaPlayerSettings`). A row press arrives as a [SettingsSchema.Patch] from [SettingsSchema.press].
 */
class SettingsDraft(
    saved: JSONObject,
    savedCwSeasonPoster: Boolean = false,
    savedHeroMode: String = "trending_week",
    savedHeroSeasonalOnly: Boolean = false,
    savedPortalUrl: String = "",
    savedWtRelayUrl: String = "",
) {
    var saved: JSONObject = PlayerSettingsModel.normalize(saved); private set
    var draft: JSONObject = copy(this.saved); private set
    var savedCwSeasonPoster = savedCwSeasonPoster; private set
    var cwSeasonPoster = savedCwSeasonPoster; private set

    // The Home billboard's mode and season switch (hero config), and the two address inputs: each has a saved value and a draft.
    var savedHeroMode = savedHeroMode; private set
    var heroMode = savedHeroMode; private set
    var savedHeroSeasonalOnly = savedHeroSeasonalOnly; private set
    var heroSeasonalOnly = savedHeroSeasonalOnly; private set
    var savedPortalUrl = savedPortalUrl; private set
    var portalUrl = savedPortalUrl
    var savedWtRelayUrl = savedWtRelayUrl; private set
    var wtRelayUrl = savedWtRelayUrl

    fun setHeroMode(mode: String) { heroMode = mode }
    /** Only the player settings differ from the saved ones (the page's `playerDirty`). */
    val dirtyPlayer: Boolean get() = canon(saved) != canon(draft)

    val heroDirty: Boolean get() = heroMode != savedHeroMode || heroSeasonalOnly != savedHeroSeasonalOnly || cwSeasonPoster != savedCwSeasonPoster
    val portalDirty: Boolean get() = same(portalUrl, savedPortalUrl).not()
    val wtRelayDirty: Boolean get() = same(wtRelayUrl, savedWtRelayUrl).not()

    /** `playerDirty || heroDirty || portalDirty || wtRelayDirty`: Save and Discard light up. */
    val dirty: Boolean get() = canon(saved) != canon(draft) || heroDirty || portalDirty || wtRelayDirty

    /** Take one press's result. A heart also lands in the saved settings at once (the page writes it and saves it on the spot). */
    fun apply(patch: SettingsSchema.Patch) {
        draft = copy(patch.settings)
        patch.cwSeasonPoster?.let { cwSeasonPoster = it }
        if (patch.immediate) {
            val picks = draft.optJSONObject("homeLibraries")
            saved = PlayerSettingsModel.normalize(copy(saved).put("homeLibraries", picks?.let { copy(it) } ?: JSONObject()))
        }
    }

    /** Another screen saved these settings while this page was open: take them, so Save here cannot put the old ones back. */
    fun savedElsewhere(now: JSONObject, vararg keys: String) {
        for (k in keys) {
            if (!now.has(k)) continue
            saved.put(k, copy(now).get(k))
            draft.put(k, copy(now).get(k))
        }
    }

    fun discard() {
        draft = copy(saved)
        cwSeasonPoster = savedCwSeasonPoster
        heroMode = savedHeroMode
        heroSeasonalOnly = savedHeroSeasonalOnly
        portalUrl = savedPortalUrl
        wtRelayUrl = savedWtRelayUrl
    }

    /** Hero config and addresses are now the saved ones; called by the writer once their writes went through. */
    fun heroSaved() { savedHeroMode = heroMode; savedHeroSeasonalOnly = heroSeasonalOnly; savedCwSeasonPoster = cwSeasonPoster }
    fun portalSaved(url: String) { savedPortalUrl = url; portalUrl = url }
    fun wtRelaySaved(url: String) { savedWtRelayUrl = url; wtRelayUrl = url }

    /** Save: the draft becomes the saved settings. The caller writes them (store and server) and the Home poster choice (hero config) when it changed. */
    fun save(): JSONObject {
        saved = PlayerSettingsModel.normalize(draft)
        draft = copy(saved)
        savedCwSeasonPoster = cwSeasonPoster
        return copy(saved)
    }

    private companion object {
        fun same(a: String, b: String) = a.trim().trimEnd('/') == b.trim().trimEnd('/')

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
