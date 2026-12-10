package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the player remembers for the person (`playerMemory.ts`, `recentSearch.js`): the audio / subtitle choice per show, recent
 * searches and titles opened from search, titles just finished (so Continue Watching does not bring them back), the tab each
 * library was left on, and two seen-flags. The stored JSON is the same, so the native side reads what the JS wrote.
 *
 * [prefix] picks where it lives: [UserDataManifest.EXPORT_PREFIX] reads the copy the WebView exported (read only; the
 * JS owns the writes), [UserDataImporter.NATIVE_PREFIX] is the native copy once the WebView is gone.
 */
class PlayerMemory(
    private val store: KeyValueWriter,
    private val prefix: String = UserDataImporter.NATIVE_PREFIX,
    private val settings: () -> JSONObject = { PlayerSettingsModel.defaults() },
    private val now: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        const val AV_CHOICES = "portal-media-player-av-choices"
        const val MEDIA_INDEX = "portal-media-player-media-index-v1"
        const val RECENT_SEARCHES = "portal-media-player-recent-searches-v1"
        const val SEARCH_OPENED = "portal-media-player-search-opened-v1"
        const val FINISHED = "portal-media-player-finished"
        const val LIBRARY_PREFS = "portal-media-player-library-prefs-v1"
        const val LONG_PRESS_HINT = "portal-media-player-long-press-hint-v1"
        const val APK_WHATS_NEW = "portal-media-player-apk-whats-new-v1"
        const val FIRST_RUN_SETUP = "plexClient.firstRunSetup"
        const val HERO_CONFIG = "plexClient.homeHeroConfig"
        const val UI_LOCALE = "discoverUiLocale"
        const val LAST_SEEN_VERSION = "portal-last-seen-version"
        const val LAST_LIBRARY_PATH = "portal-media-player-last-library-path"
        const val LOCAL_PLAYBACK = "portal-media-player-local-playback"
        const val TMDB_API_KEY = "plexClient.tmdbApiKey"
        val HERO_MODES get() = heroModes
        private val heroModes = setOf(
            "off", "trending_week", "continue_watching", "seasonal_halloween", "seasonal_christmas", "seasonal_nye", "seasonal_easter",
            "seasonal_thanksgiving", "recently_added", "most_watched", "unwatched_picks", "new_releases", "random_spotlight",
        )
        private const val FINISHED_KEEP_MS = 24L * 60 * 60 * 1000
        private const val SEARCH_OPENED_LIMIT = 12
        private val libraryTabs = listOf("home", "browse", "collections", "studios")

        // ---- recentSearch.js ----
        private fun cleanQuery(v: Any?) = Js.str(v).trim().replace(Regex("\\s+"), " ")

        /** True when one query is the other still being typed ("spider" / "spiderman"). */
        fun sameTyping(a: String, b: String): Boolean {
            val l = a.lowercase(); val r = b.lowercase()
            if (l.isEmpty() || r.isEmpty() || l == r) return l == r
            return l.startsWith(r) || r.startsWith(l)
        }

        /** `pushRecentSearch`: newest first; a longer query replaces the shorter one it grew from. */
        fun pushRecentSearch(existing: List<Any?>, query: String, limit: Int = 20): List<String> {
            val next = cleanQuery(query)
            val prior = existing.map { cleanQuery(it) }.filter { it.length >= 2 }
            val incoming = if (next.length >= 2) listOf(next) + prior.filter { it.lowercase() != next.lowercase() } else prior
            val kept = ArrayList<String>()
            for (row in incoming) if (kept.none { sameTyping(it, row) }) kept.add(row)
            return kept.take(limit)
        }

        fun coversSearchQuery(existing: List<String>, query: String) = existing.any { sameTyping(it, query) }

        // ---- audio / subtitle language matching ----
        class AvTrack(val id: String?, val language: String?, val languageTag: String?, val label: String?, val displayTitle: String?) {
            val blob get() = Js.str(Js.first(languageTag, language, label, displayTitle)).trim()
        }

        fun tracks(a: JSONArray?): List<AvTrack> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }.map {
            AvTrack(Js.str(it.opt("id")).ifEmpty { null }, Js.str(it.opt("language")).ifEmpty { null }, Js.str(it.opt("languageTag")).ifEmpty { null },
                Js.str(it.opt("label")).ifEmpty { null }, Js.str(it.opt("displayTitle")).ifEmpty { null })
        }

        private fun normLang(v: String?) = Js.str(v).trim().lowercase().replace('_', '-')

        private val aliases = mapOf(
            "en" to listOf("en", "eng", "english"),
            "es" to listOf("es", "spa", "spanish", "español", "espanol"),
            "fr" to listOf("fr", "fra", "fre", "french", "français", "francais"),
            "de" to listOf("de", "deu", "ger", "german", "deutsch"),
            "ja" to listOf("ja", "jpn", "japanese"),
            "ko" to listOf("ko", "kor", "korean"),
            "zh" to listOf("zh", "chi", "zho", "chinese", "mandarin", "cantonese"),
            "pt" to listOf("pt", "por", "portuguese", "português", "portugues"),
            "it" to listOf("it", "ita", "italian", "italiano"),
            "ru" to listOf("ru", "rus", "russian"),
        )

        /** `playerAvLanguageMatches`: eng / en / English style tags across episodes. */
        fun languageMatches(trackLanguage: String?, preferred: String?): Boolean {
            val pref = normLang(preferred); val lang = normLang(trackLanguage)
            if (pref.isEmpty() || lang.isEmpty()) return false
            val prefBase = pref.split('-')[0]; val langBase = lang.split('-')[0]
            if (lang == pref || langBase == prefBase) return true
            val list = aliases[prefBase] ?: listOf(prefBase)
            return lang in list || langBase in list
        }

        private fun findByLanguage(tracks: List<AvTrack>, preferred: String?): AvTrack? {
            val want = normLang(preferred)
            if (want.isEmpty() || tracks.isEmpty()) return null
            return tracks.firstOrNull { languageMatches(it.languageTag, want) || languageMatches(it.language, want) || languageMatches(it.blob, want) }
        }

        private fun clampDelay(d: Double) = Math.max(0.0, Math.min(1000.0, Js.round(d))).toLong()
    }

    class AvChoice(val audioStreamId: String, val subtitleStreamId: String, val audioLanguage: String = "", val subtitleLanguage: String = "", val audioDelayMs: Long? = null) {
        fun toJson(): JSONObject = JSONObject().put("audioStreamId", audioStreamId).put("subtitleStreamId", subtitleStreamId)
            .put("audioLanguage", audioLanguage).put("subtitleLanguage", subtitleLanguage).also { if (audioDelayMs != null) it.put("audioDelayMs", audioDelayMs) }
    }

    private fun key(jsKey: String) = prefix + jsKey
    private fun readObject(jsKey: String): JSONObject? = try { store.get(key(jsKey))?.takeIf { it.isNotEmpty() }?.let { JSONObject(it) } } catch (_: Exception) { null }
    private fun readArray(jsKey: String): JSONArray? = try { store.get(key(jsKey))?.takeIf { it.isNotEmpty() }?.let { JSONArray(it) } } catch (_: Exception) { null }
    private fun put(jsKey: String, value: Any) = store.put(key(jsKey), value.toString())

    // ---- audio / subtitle choice per show ----
    private fun avKey(showKey: String?, ratingKey: String?) = Js.str(Js.first(showKey, ratingKey)).replace(Regex("\\D"), "")

    fun readAvChoice(showKey: String?, ratingKey: String?): AvChoice? {
        val k = avKey(showKey, ratingKey)
        if (k.isEmpty()) return null
        val row = readObject(AV_CHOICES)?.optJSONObject(k) ?: return null
        val delay = Js.number(row.opt("audioDelayMs"))
        return AvChoice(Js.str(row.opt("audioStreamId")), Js.str(row.opt("subtitleStreamId")), Js.str(row.opt("audioLanguage")), Js.str(row.opt("subtitleLanguage")),
            if (delay.isNaN() || delay.isInfinite()) null else clampDelay(delay))
    }

    fun writeAvChoice(showKey: String?, ratingKey: String?, choice: AvChoice) {
        val k = avKey(showKey, ratingKey)
        if (k.isEmpty()) return
        val all = readObject(AV_CHOICES) ?: JSONObject()
        all.put(k, choice.toJson())
        put(AV_CHOICES, all)
    }

    /** `writeAvDelayChoice`: the lip-sync delay for a show, keeping its saved stream choices. */
    fun writeAvDelayChoice(showKey: String?, ratingKey: String?, audioDelayMs: Double) {
        val existing = readAvChoice(showKey, ratingKey) ?: AvChoice("", "")
        writeAvChoice(showKey, ratingKey, AvChoice(existing.audioStreamId, existing.subtitleStreamId, existing.audioLanguage, existing.subtitleLanguage,
            clampDelay(Js.numOr0(audioDelayMs))))
    }

    /** `writeAvChoiceFromTracks`: stream ids plus language tags, so the next episode can rematch. */
    fun writeAvChoiceFromTracks(showKey: String?, ratingKey: String?, audioStreamId: String, subtitleStreamId: String, audioTracks: List<AvTrack>, subtitleTracks: List<AvTrack>) {
        val audio = audioTracks.firstOrNull { (it.id ?: "") == audioStreamId }
        val subId = subtitleStreamId
        val subOff = subId.isEmpty() || subId == "0"
        val sub = if (!subOff) subtitleTracks.firstOrNull { (it.id ?: "") == subId } else null
        writeAvChoice(showKey, ratingKey, AvChoice(audioStreamId, if (subOff) "0" else subId, audio?.blob.orEmpty(), if (subOff) "off" else sub?.blob.orEmpty()))
    }

    /** `resolveAvChoiceForTracks`: a saved choice mapped onto this episode's stream ids (language first, then the old ids). */
    fun resolve(saved: AvChoice?, audioTracks: List<AvTrack>, subtitleTracks: List<AvTrack>): Map<String, String> {
        if (saved == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val audioByLang = findByLanguage(audioTracks, saved.audioLanguage)
        val audioById = if (saved.audioStreamId.isNotEmpty()) audioTracks.firstOrNull { (it.id ?: "") == saved.audioStreamId } else null
        val subOff = saved.subtitleStreamId == "0" || saved.subtitleLanguage == "off"
        val subByLang = if (!subOff) findByLanguage(subtitleTracks, saved.subtitleLanguage) else null
        val subById = if (!subOff && saved.subtitleStreamId.isNotEmpty()) subtitleTracks.firstOrNull { (it.id ?: "") == saved.subtitleStreamId } else null
        val audioId = Js.str(Js.first(audioByLang?.id, audioById?.id))
        if (audioId.isNotEmpty()) out["audioStreamId"] = audioId
        if (subOff) out["subtitleStreamId"] = "0"
        else Js.str(Js.first(subByLang?.id, subById?.id)).let { if (it.isNotEmpty()) out["subtitleStreamId"] = it }
        return out
    }

    /** `readVersionChoice`: the version picked for this movie, or for this episode's show (episodes share one per show); null when none or out of range. */
    fun readVersionChoice(ratingKey: String?, type: String?, grandparentRatingKey: String?, versionCount: Int = 0): Int? {
        val owner = if (type == "episode" && Js.truthy(grandparentRatingKey)) grandparentRatingKey else ratingKey
        val k = Js.str(owner).filter { it.isDigit() }
        if (k.isEmpty()) return null
        val v = Js.number(readObject(MEDIA_INDEX)?.opt(k))
        if (v.isNaN() || v < 0) return null
        val i = Math.floor(v).toInt()
        return if (versionCount > 0 && i >= versionCount) null else i
    }

    /** `writeVersionChoice`: remember the version picked for a movie, or for an episode's whole show. */
    fun writeVersionChoice(ratingKey: String?, type: String?, grandparentRatingKey: String?, mediaIndex: Int) {
        val owner = if (type == "episode" && Js.truthy(grandparentRatingKey)) grandparentRatingKey else ratingKey
        val k = Js.str(owner).filter { it.isDigit() }
        if (k.isEmpty()) return
        val all = readObject(MEDIA_INDEX) ?: JSONObject()
        all.put(k, Math.max(0, mediaIndex))
        put(MEDIA_INDEX, all)
    }

    // ---- searches ----
    fun readRecentSearches(): List<String> = pushRecentSearch(readArray(RECENT_SEARCHES)?.let { a -> (0 until a.length()).map { a.opt(it) } } ?: emptyList(), "")

    fun rememberRecentSearch(query: String): List<String> = pushRecentSearch(readRecentSearches(), query).also { put(RECENT_SEARCHES, JSONArray(it)) }

    fun clearRecentSearches() { put(RECENT_SEARCHES, JSONArray()); put(SEARCH_OPENED, JSONArray()) }

    fun readSearchOpened(): List<JSONObject> = readArray(SEARCH_OPENED)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { Js.truthy(it.opt("ratingKey")) } } ?: emptyList()

    /** `rememberSearchOpened`: newest first, one per title and server, shallow values only. */
    fun rememberSearchOpened(item: JSONObject): List<JSONObject> {
        if (!Js.truthy(item.opt("ratingKey")) || Js.str(item.opt("type")) == "person") return readSearchOpened()
        val slim = JSONObject()
        for (k in item.keys()) {
            val v = item.opt(k)
            if (v == JSONObject.NULL || v is String || v is Number || v is Boolean) slim.put(k, v)
        }
        fun same(row: JSONObject) = Js.str(row.opt("ratingKey")) == Js.str(item.opt("ratingKey")) && Js.str(row.opt("serverId")) == Js.str(item.opt("serverId"))
        val next = (listOf(slim) + readSearchOpened().filter { !same(it) }).take(SEARCH_OPENED_LIMIT)
        put(SEARCH_OPENED, JSONArray(next))
        return next
    }

    // ---- titles just finished ----
    private fun cacheKey(ratingKey: String, serverId: String?) = ratingKey.trim().let { r -> Js.str(serverId).trim().let { s -> if (s.isNotEmpty()) "$s|$r" else r } }

    private fun finishedMap(): LinkedHashMap<String, Double> {
        val map = LinkedHashMap<String, Double>()
        val raw = readObject(FINISHED) ?: return map
        val t = now()
        for (k in raw.keys()) { val at = raw.opt(k); if (at is Number && t - at.toDouble() < FINISHED_KEEP_MS) map[k] = at.toDouble() }
        return map
    }

    /** A title was just watched to the end (or marked watched): a Home answer fetched before that must not bring it back. */
    fun noteFinishedPlayback(ratingKey: String?, serverId: String?) {
        val k = cacheKey(Js.str(ratingKey), serverId)
        if (k.isEmpty()) return
        val map = finishedMap()
        val t = now()
        map[k] = t.toDouble()
        map.entries.removeAll { t - it.value >= FINISHED_KEEP_MS }
        put(FINISHED, JSONObject().also { o -> map.forEach { (key, at) -> o.put(key, Js.json(at)) } })
    }

    /** Continue Watching cards minus titles just finished or removed. */
    fun keepCurrentContinueItems(list: List<JSONObject>): List<JSONObject> {
        val map = finishedMap()
        if (map.isEmpty()) return list
        return list.filter { row ->
            val key = Js.str(row.opt("ratingKey"))
            val at = map[cacheKey(key, Js.str(row.opt("serverId")).ifEmpty { null })]?.takeIf { it != 0.0 } ?: map[key]?.takeIf { it != 0.0 }
            if (at == null) true
            else {
                val viewed = Js.numOr0(row.opt("lastViewedAt"))
                (if (viewed > 1e12) viewed else viewed * 1000) > at + 60_000
            }
        }
    }

    // ---- library tab ----
    private fun libraryPrefs(): JSONObject = readObject(LIBRARY_PREFS) ?: JSONObject()

    fun readLibraryTab(sectionKey: String): String {
        when (settings().optString("libraryStartTab")) { "recommended" -> return "home"; "browse" -> return "browse" }
        val tab = Js.str(libraryPrefs().optJSONObject(sectionKey)?.opt("tab"))
        return if (tab in libraryTabs) tab else ""
    }

    fun rememberLibraryTab(sectionKey: String, tab: String) {
        if (tab !in libraryTabs || sectionKey.isEmpty()) return
        val all = libraryPrefs()
        val row = all.optJSONObject(sectionKey) ?: JSONObject()
        if (row.opt("tab") == tab) return
        all.put(sectionKey, JSONObject(row.toString()).put("tab", tab))
        put(LIBRARY_PREFS, all)
    }

    // ---- seen flags ----
    fun longPressHintSeen() = store.get(key(LONG_PRESS_HINT)) == "1"
    fun markLongPressHintSeen() = store.put(key(LONG_PRESS_HINT), "1")
    fun apkWhatsNewSeen(): String = store.get(key(APK_WHATS_NEW)).orEmpty()
    fun markApkWhatsNewSeen(version: String) { if (version.isNotEmpty()) store.put(key(APK_WHATS_NEW), version) }

    // ---- small app flags ----
    /** First run setup still to show (`firstRunSetupPending`). */
    fun firstRunSetupPending() = store.get(key(FIRST_RUN_SETUP)) == "pending"
    fun setFirstRunSetupPending(pending: Boolean) { if (pending) store.put(key(FIRST_RUN_SETUP), "pending") else store.remove(key(FIRST_RUN_SETUP)) }

    /** `readHeroConfig`: the Home billboard's source and two switches (unreadable or unknown values read as the defaults). */
    fun heroConfig(): JSONObject {
        val parsed = try { JSONObject(store.get(key(HERO_CONFIG)).orEmpty()) } catch (_: Exception) { null }
        val mode = Js.str(parsed?.opt("mode")).let { if (it in heroModes) it else "trending_week" }
        return JSONObject().put("mode", mode).put("seasonalInWindowOnly", parsed?.opt("seasonalInWindowOnly") == true)
            .put("continueWatchingSeasonPoster", parsed?.opt("continueWatchingSeasonPoster") == true)
    }

    fun uiLocale(): String = store.get(key(UI_LOCALE)).orEmpty()
    fun lastSeenVersion(): String = store.get(key(LAST_SEEN_VERSION)).orEmpty()
    fun lastLibraryPath(): String = store.get(key(LAST_LIBRARY_PATH)).orEmpty()

    /** `readLocalPlaybackPrefs`: volume 0..1 (default 1), muted, speed 0.25..3 (default 1); unreadable values read as the defaults. */
    class LocalPlayback(val volume: Double, val muted: Boolean, val speed: Double)

    fun localPlayback(): LocalPlayback {
        val raw = readObject(LOCAL_PLAYBACK)
        val volume = Js.number(raw?.opt("volume"))
        val speed = Js.number(raw?.opt("speed"))
        return LocalPlayback(
            if (volume.isFinite()) Math.min(1.0, Math.max(0.0, volume)) else 1.0,
            raw?.opt("muted") == true,
            if (speed.isFinite() && speed > 0) Math.min(3.0, Math.max(0.25, speed)) else 1.0,
        )
    }

    /** `readTmdbApiKey` (the stored part): the person's own TMDB key; empty when unset or only the masked placeholder. */
    fun tmdbApiKey(): String = store.get(key(TMDB_API_KEY)).orEmpty().trim().let { if (it == "********") "" else it }
}
