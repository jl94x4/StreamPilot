package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Page-model stage 4a: the plain-data part of what the title page hands the native page as `extras` (see `ItemPage`),
 * derived here from the item and its related hubs instead of in `DetailsNativePage`. Movie / show pages only (the episode
 * hub, season tabs and episode cards come in a later slice). Image URLs, chips, rating pills and tech pills are not here yet.
 *
 * Fields: title, tagline, summary, castSub, rails [{title, kind, seasons?, cards [{key, title, sub, watched?}]}].
 * Shadow mode: the page sends its own extras and `diff` names every field that differs.
 */
object ItemExtras {
    /** `directedBy` is the page's localised "Directed by {names}" template (`{names}` is replaced). */
    fun derive(item: JSONObject, related: JSONArray, castTitle: String, directedBy: String, hubSummary: String? = null): JSONObject {
        val out = JSONObject()
        out.put("title", Js.str(item.opt("title")))
        out.put("tagline", Js.str(item.opt("tagline")))
        out.put("summary", hubSummary ?: Js.str(item.opt("summary")))
        val dirs = item.optJSONArray("directors")
        val directors = (0 until (dirs?.length() ?: 0)).map { Js.str(dirs!!.opt(it)) }.filter { it.isNotEmpty() }
        out.put("castSub", if (directors.isEmpty()) "" else directedBy.replace("{names}", directors.take(2).joinToString(", ")))
        val rails = JSONArray()
        val hubs = (0 until related.length()).mapNotNull { related.optJSONObject(it) }
        fun addHub(hub: JSONObject) {
            val items = hub.optJSONArray("items") ?: return
            if (items.length() == 0) return
            val cards = JSONArray()
            for (i in 0 until items.length()) {
                val row = items.optJSONObject(i) ?: continue
                cards.put(
                    JSONObject().put("key", Js.str(row.opt("ratingKey"))).put("title", Js.str(row.opt("title")))
                        .put("sub", if (Js.truthy(row.opt("year"))) Js.str(row.opt("year")) else "")
                        .put("watched", row.opt("watched") == true),
                )
            }
            rails.put(JSONObject().put("title", Js.str(hub.opt("title"))).put("seasons", hub.optString("identifier") == "seasons").put("kind", "poster").put("cards", cards))
        }
        // a show's seasons come first, then its cast, then the other shelves
        hubs.filter { it.optString("identifier") == "seasons" }.forEach { addHub(it) }
        val guests = Js.list(item.opt("guestStars")).map { Js.str(it.opt("name")).lowercase() }.toSet()
        val cast = JSONArray()
        Js.list(item.opt("cast")).filter { Js.str(it.opt("name")).lowercase() !in guests }.take(15).forEach { actor ->
            cast.put(
                JSONObject().put("key", Js.str(if (Js.truthy(actor.opt("id"))) actor.opt("id") else actor.opt("name")))
                    .put("title", Js.str(actor.opt("name"))).put("sub", Js.str(actor.opt("role"))),
            )
        }
        if (cast.length() > 0) rails.put(JSONObject().put("title", castTitle).put("kind", "cast").put("cards", cast))
        hubs.filter { it.optString("identifier") != "seasons" }.forEach { addHub(it) }
        out.put("rails", rails)
        return out
    }

    /** Every difference between this derivation and the page's extras, one short line each; empty when they agree. */
    fun diff(kotlin: JSONObject, page: JSONObject): List<String> {
        val out = ArrayList<String>()
        for (f in listOf("title", "tagline", "summary", "castSub")) {
            val a = kotlin.optString(f)
            val b = page.optString(f)
            if (a != b) out.add("$f kotlin='${a.take(60)}' page='${b.take(60)}'")
        }
        val ra = kotlin.optJSONArray("rails") ?: JSONArray()
        val rb = page.optJSONArray("rails") ?: JSONArray()
        // rails of kind 'extra' (trailers) are built by the page from the extras route and are not derived here yet
        val pageRails = (0 until rb.length()).mapNotNull { rb.optJSONObject(it) }.filter { it.optString("kind") != "extra" }
        if (ra.length() != pageRails.size) out.add("rails count kotlin=${ra.length()} page=${pageRails.size}")
        for (i in 0 until minOf(ra.length(), pageRails.size)) {
            val a = ra.getJSONObject(i)
            val b = pageRails[i]
            if (a.optString("title") != b.optString("title")) out.add("rail $i title kotlin='${a.optString("title")}' page='${b.optString("title")}'")
            if (a.optString("kind") != b.optString("kind")) out.add("rail $i kind")
            if (a.optBoolean("seasons") != b.optBoolean("seasons")) out.add("rail $i seasons")
            val ca = a.optJSONArray("cards") ?: JSONArray()
            val cb = b.optJSONArray("cards") ?: JSONArray()
            if (ca.length() != cb.length()) { out.add("rail $i cards kotlin=${ca.length()} page=${cb.length()}"); continue }
            for (j in 0 until ca.length()) {
                val x = ca.getJSONObject(j)
                val y = cb.getJSONObject(j)
                for (f in listOf("key", "title", "sub")) if (x.optString(f) != y.optString(f)) out.add("rail $i card $j $f kotlin='${x.optString(f)}' page='${y.optString(f)}'")
                if (a.optString("kind") == "poster" && x.optBoolean("watched") != y.optBoolean("watched")) out.add("rail $i card $j watched")
            }
        }
        return out
    }
}
