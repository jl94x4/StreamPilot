package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.ItemChips
import com.servermanagerportal.mediaplayer.data.ItemHub
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.PlayerMemory
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * Page-model stage 7, first form: a TV episode / season page's derived parts built from Kotlin's own loads (the episode or
 * season, its season's episodes, the show's seasons, the focused episode's detail), settings, locale and memory. Nothing from the page
 * except which episode is in focus (`spotlightKey`; empty = the page's starting choice). Shadow only for now.
 */
object NativeHubExtras {
    private fun rows(a: JSONArray?): List<JSONObject> = (0 until (a?.length() ?: 0)).mapNotNull { a!!.optJSONObject(it) }
    private fun isAllEpisodes(r: JSONObject) = Js.number(r.opt("index")) == -1.0 || Regex("""^all\s+episodes$""", RegexOption.IGNORE_CASE).matches(r.optString("title").trim())

    fun build(context: Context, key: String, serverId: String?, spotlightKey: String, quick: Boolean = false, light: Boolean = false): JSONObject? {
        fun load(k: String): JSONObject? = NativeItemExtras.fetchItem(context, k, serverId, quick)
        val answer = load(key) ?: return null
        val item = answer.optJSONObject("item") ?: return null
        val type = item.optString("type")
        if (type != "episode" && type != "season") return null
        val showKey = Js.str(if (type == "season") item.opt("parentRatingKey") else item.opt("grandparentRatingKey"))
        // the show's and the season's lists do not depend on each other: asked together
        val showAsk = if (showKey.isEmpty()) null else java.util.concurrent.CompletableFuture.supplyAsync { load(showKey) }
        // Plex leaves parentRatingKey off some episodes (daily / by-date shows such as late-night and game shows): those find their season from the show's list by number below
        val ownSeason = item.optString("parentRatingKey").takeIf { it.isNotEmpty() && it != "null" }
        val seasonAsk = if (type == "episode" && ownSeason != null) java.util.concurrent.CompletableFuture.supplyAsync { load(ownSeason) } else null
        val seasons = if (showAsk == null) emptyList() else rows(showAsk.get()?.optJSONArray("children")).filter { it.optString("type") == "season" && Js.truthy(it.opt("ratingKey")) && !isAllEpisodes(it) }
        val parentKey = if (type != "episode") "" else ownSeason ?: seasons.firstOrNull { Js.number(it.opt("index")) == Js.number(item.opt("parentIndex")) }?.optString("ratingKey").orEmpty()
        val seasonAnswer = if (type != "episode") null else seasonAsk?.get() ?: parentKey.takeIf { it.isNotEmpty() }?.let { load(it) }
        val episodes = if (type == "episode") rows(seasonAnswer?.optJSONArray("children")).filter { it.optString("type") == "episode" }
            else rows(answer.optJSONArray("children")).filter { it.optString("type") == "episode" }
        val spot = when {
            spotlightKey.isNotEmpty() && episodes.any { Js.str(it.opt("ratingKey")) == spotlightKey } -> spotlightKey
            type == "episode" -> item.optString("ratingKey")
            else -> Js.str((episodes.firstOrNull { !Js.truthy(it.opt("watched")) } ?: episodes.firstOrNull())?.opt("ratingKey"))
        }
        // [light]: the episode's own answer is not here yet, so it is drawn at once from its row in the season's list (title, synopsis,
        // date, length); cast, scores and the file's details arrive with the full answer a moment later
        val row = if (light && spot.isNotEmpty() && !NativeItemExtras.held(spot)) episodes.firstOrNull { Js.str(it.opt("ratingKey")) == spot }
            ?.let { r -> JSONObject(r.toString()).also { if (!it.has("cast")) it.put("cast", item.opt("cast")) } } else null
        val focus = if (spot == item.optString("ratingKey")) item else row ?: (if (spot.isNotEmpty()) load(spot)?.optJSONObject("item") else null) ?: item
        val prefs = AppPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val t = { k: String, v: Map<String, Any?> -> strings.t(k, v) }
        val env = ItemChips.Env(t, Strings.match(locale), settings.optString("dateFormat", "long"))
        val spoilers = settings.optJSONArray("spoilerShows")
        val H = ItemHub
        val activeKey = if (type == "season") item.optString("ratingKey") else parentKey
        val rows = JSONObject()
            .put("itemJson", item)
            .put("focusJson", focus)
            .put("heading", focus.optString("title"))
            .put("summary", H.summary(focus, H.hideSpoilers(spoilers, focus), t("mediaPlayerPage.spoilerSummaryHidden", emptyMap())))
            .put("chips", H.chips(item, focus, env))
            .put("pills", ItemChips.ratingPills(focus.optJSONObject("ratings") ?: item.optJSONObject("ratings"), settings.optJSONObject("ratingSources"), focus.optJSONObject("ratings")))
            .put("tabs", H.tabs(showKey, seasons, activeKey, t))
            .put("episodes", H.episodes(if (settings.optString("episodeOrder", "oldest") == "newest") episodes.reversed() else episodes, spoilers, settings.optBoolean("showEpisodeFilePills", false)))
            .put("cast", H.cast(focus))
            .put("techSpec", H.techSpec(focus, settings, PlayerMemory(prefs, NativeUserData.dataPrefix())))
        com.servermanagerportal.mediaplayer.data.PlexRows.arrange(rows, showAsk?.get()?.optJSONObject("item")?.takeIf { com.servermanagerportal.mediaplayer.data.PlexRows.genres(item).isEmpty() } ?: item, focus)
        return rows
            .put("spotlight", spot)
    }
}

/**
 * What the shared native page container draws for an episode / season page: [NativeHubExtras.build]'s derived parts on top of the
 * base a movie page has (backdrop, logo, title, accent), plus the action row inputs for the episode in focus.
 */
object NativeHubPage {
    fun build(context: Context, key: String, serverId: String?, spotlightKey: String = "", quick: Boolean = false, light: Boolean = false): JSONObject? {
        val hub = NativeHubExtras.build(context, key, serverId, spotlightKey, quick, light) ?: return null
        val item = hub.getJSONObject("itemJson")
        val focus = hub.getJSONObject("focusJson")
        val prefs = AppPrefs(context)
        val settings = NativeSettings(prefs).player()
        val locale = prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en"
        val strings = Strings.forLocale(context, locale)
        val dev = NativeItemExtras.device(context, settings.optBoolean("liteBillboard"))
        val out = com.servermanagerportal.mediaplayer.data.ItemExtras.derive(item, JSONArray(), strings.t("mediaPlayerPage.castAndCrew"), "", device = dev)
        out.put("itemJson", item)
        out.put("season", item.optString("type") == "season").put("premiere", "").put("tagline", "")
        for (f in listOf("heading", "summary", "chips", "pills", "tabs", "episodes", "techSpec", "spotlight")) hub.opt(f)?.let { out.put(f, it) }
        // the focused episode's director, shown under its synopsis
        focus.optJSONArray("directors")?.let { d -> val names = (0 until d.length()).map { Js.str(d.opt(it)) }.filter { it.isNotEmpty() }; if (names.isNotEmpty()) out.put("castSub", strings.t("mediaPlayerPage.directedByNames", mapOf("names" to names.take(2).joinToString(", ")))) }
        val cast = hub.optJSONArray("cast")
        out.put("rails", JSONArray().also { r -> if (cast != null && cast.length() > 0) r.put(JSONObject().put("title", strings.t("mediaPlayerPage.castAndCrew")).put("kind", "cast").put("cards", cast)) })
        val input = NativeItemExtras.actionInput(item, null, false, settings, locale)
        input.put("canPlay", true).put("watched", Js.truthy(focus.opt("watched"))).put("itemWatched", Js.truthy(item.opt("watched")))
        out.put("actionsInput", input)
        return out
    }
}
