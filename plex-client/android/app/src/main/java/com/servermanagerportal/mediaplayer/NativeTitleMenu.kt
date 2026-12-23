package com.servermanagerportal.mediaplayer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject

/**
 * The title page's ⋯ menu as the data [NativeMenuView] draws (the web `player-context-sheet`, TV): the rows in the web's order with the
 * web's conditions (`PlayerItemMenu.tsx`), and a parallel list of what each row does. [items] and [acts] have the same length.
 */
class NativeTitleMenu(val json: JSONObject, val acts: List<String>) {
    companion object {
        private val icons = HashMap<String, String>()

        /** A Lucide icon as a white 64 px PNG (base64), the form the menu rows take. */
        fun icon(name: String): String = icons.getOrPut(name) {
            val ds = NativeActionIcons.paths(name) ?: return@getOrPut ""
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.scale(64f / 24f, 64f / 24f)
            val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = android.graphics.Color.WHITE; strokeWidth = 2f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = android.graphics.Color.WHITE }
            for (d in ds) {
                val path = androidx.core.graphics.PathParser.createPathFromPathData(d) ?: continue
                if (NativeActionIcons.filled(name)) canvas.drawPath(path, fill)
                canvas.drawPath(path, stroke)
            }
            val out = java.io.ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }

        fun build(strings: com.servermanagerportal.mediaplayer.data.Strings, extras: JSONObject, input: JSONObject, isAdmin: Boolean, allowDelete: Boolean, spoilerShows: JSONArray? = null, continueWatching: Boolean = false, plex: Boolean = false, versionLabel: String = ""): NativeTitleMenu {
            val item = extras.optJSONObject("itemJson") ?: JSONObject()
            val type = input.optString("type")
            val items = JSONArray()
            val acts = ArrayList<String>()
            fun row(label: String, act: String, icon: String, chev: Boolean = false) {
                items.put(JSONObject().put("k", "row").put("label", label).put("icon", icon(icon)).put("chev", chev).put("dis", false).put("sub", false).put("cur", false))
                acts.add(act)
            }
            val canPlay = input.optBoolean("canPlay") && (type == "movie" || type == "episode")
            val resume = input.optBoolean("resumeOffered")
            if (canPlay) {
                items.put(JSONObject().put("k", "pill").put("label", strings.t(if (resume) "mediaPlayerPage.resume" else "mediaPlayerPage.watch")).put("primary", true).put("icon", icon("play")).put("chev", false).put("dis", false).put("sub", false).put("cur", false))
                acts.add("play")
            }
            if (type == "movie" || type == "show" || type == "episode" || type == "season") {
                val stars = Math.max(0, Math.min(5, Math.round(item.optDouble("userRating", 0.0) / 2.0).toInt()))
                items.put(JSONObject().put("k", "stars").put("label", strings.t("mediaPlayerPage.rate")).put("filled", stars).put("clear", stars > 0)
                    .apply { if (stars > 0) put("clearLabel", strings.t("mediaPlayerPage.clearRating")) })
                acts.add("stars")
            }
            fun key(v: Any?) = com.servermanagerportal.mediaplayer.data.Js.str(v).takeIf { it != "null" }.orEmpty()
            val showKey = key(if (type == "season") item.opt("parentRatingKey") else if (type == "episode") item.opt("grandparentRatingKey") else null)
            val seasonKey = if (type == "episode") key(item.opt("parentRatingKey")) else ""
            val watchlisted = input.optBoolean("watchlisted")
            // a Continue Watching poster's menu: take it off that row (first of the list rows, above the watchlist)
            if (continueWatching) row(strings.t("mediaPlayerPage.removeFromContinueWatching"), "cw-remove", "x-circle")
            // ...and any other library title can be put on it (one already part way is there already)
            else if (!resume && (type == "movie" || type == "episode" || type == "show" || type == "season") && key(item.opt("ratingKey")).let { it.isNotEmpty() && it.all(Char::isDigit) })
                row(strings.t("mediaPlayerPage.addToContinueWatching"), "cw-add", "plus-circle")
            if (type == "movie" || type == "show" || ((type == "episode" || type == "season") && showKey.isNotEmpty()))
                row(strings.t(if (watchlisted) "mediaPlayerPage.removeFromWatchlist" else "mediaPlayerPage.addToWatchlist"), "watchlist", if (watchlisted) "bookmark-check" else "bookmark")
            val spoilerKey = com.servermanagerportal.mediaplayer.data.Js.str(when (type) { "show" -> item.opt("ratingKey"); "season" -> item.opt("parentRatingKey"); "episode" -> item.opt("grandparentRatingKey"); else -> null }).takeIf { it != "null" }.orEmpty()
            if (spoilerKey.isNotEmpty()) {
                val hidden = (0 until (spoilerShows?.length() ?: 0)).any { com.servermanagerportal.mediaplayer.data.Js.str(spoilerShows!!.opt(it)) == spoilerKey }
                row(strings.t(if (hidden) "mediaPlayerPage.spoilersShow" else "mediaPlayerPage.spoilersHide"), "spoiler:$spoilerKey", if (hidden) "shield-check" else "shield")
            }
            if (canPlay && resume) row(strings.t("mediaPlayerPage.startOver"), "start-over", "rotate-ccw")
            if (canPlay) {
                row(strings.t("mediaPlayerPage.playNext"), "play-next", "list-video")
                if (input.optBoolean("watchTogether") || (plex && input.optBoolean("watchTogetherAvailable"))) row(strings.t("mediaPlayerPage.watchTogether"), "watch-together", "users")
                // only a title with two or more files has a version to choose
                if ((item.optJSONArray("versions")?.length() ?: 0) > 1) row(strings.t("mediaPlayerPage.playVersion"), "play-version", "layers")
            }
            if (type == "episode" || type == "season") {
                if (showKey.isNotEmpty()) row(strings.t("mediaPlayerPage.goToShow"), "open:$showKey", "tv")
                if (seasonKey.isNotEmpty()) {
                    val name = item.optString("seasonTitle").ifEmpty { if (item.has("parentIndex") && !item.isNull("parentIndex")) "Season ${item.optString("parentIndex")}" else "" }
                    row(if (name.isNotEmpty()) strings.t("mediaPlayerPage.goToNamed").replace("{title}", name) else strings.t("mediaPlayerPage.goToSeason"), "open:$seasonKey", "layers")
                }
                if (type == "episode" && seasonKey.isNotEmpty()) row(strings.t("mediaPlayerPage.markSeasonWatched"), "season-watched", "circle-check")
            }
            if (isAdmin && (type == "movie" || type == "show")) row(strings.t("mediaPlayerPage.addToCollection"), "collection", "folder-plus", true)
            if (type == "movie" || type == "episode" || type == "show" || type == "season") {
                row(strings.t("mediaPlayerPage.markWatched"), "watched:1", "circle-check")
                row(strings.t("mediaPlayerPage.markUnwatched"), "watched:0", "circle")
            }
            if ((type == "movie" || type == "episode") && extras.optBoolean("hasAudio")) row(strings.t("mediaPlayerPage.selectAudio"), "audio", "volume-2")
            if (type == "movie" || type == "episode") row(strings.t("mediaPlayerPage.selectSubtitles"), "subtitles", "captions")
            if (type == "movie" || type == "episode" || type == "show" || type == "season") row(strings.t("mediaPlayerPage.moreDetails"), "details", "align-left")
            row(strings.t("mediaPlayerPage.refreshMetadata"), "refresh", "refresh-cw")
            if (isAdmin && (type == "movie" || type == "show" || type == "season" || type == "episode")) row(strings.t("mediaPlayerPage.manage"), "manage", "settings-2", true)
            if (isAdmin && allowDelete) row(strings.t("mediaPlayerPage.delete"), "delete", "trash-2")
            if (type == "movie" || type == "episode") row(strings.t("mediaPlayerPage.fileInfo"), "file-info", "info")
            if (plex) return plexLayout(strings, extras, items, acts, type, versionLabel, isAdmin)
            val menu = JSONObject().put("title", extras.optString("title")).put("server", "").put("logoUrl", extras.optString("logo")).put("logoData", "").put("items", items)
            return NativeTitleMenu(menu, acts)
        }

        /**
         * Settings → Plex More Context Menu: the official Plex app's list. The same rows in Plex's order with its glyphs and current values,
         * without what the page already has as a button (Watch, Start over, watched, a film's or show's watchlist). The star row becomes
         * "Rate ›", Refresh and Delete move under Manage ›.
         */
        private fun plexLayout(strings: com.servermanagerportal.mediaplayer.data.Strings, extras: JSONObject, items: JSONArray, acts: List<String>, type: String, versionLabel: String, isAdmin: Boolean): NativeTitleMenu {
            val rows = LinkedHashMap<String, JSONObject>()
            for (i in acts.indices) rows[acts[i]] = items.getJSONObject(i)
            listOf("play", "start-over", "watched:1", "watched:0", "details").forEach { rows.remove(it) }
            if (type == "movie" || type == "show") rows.remove("watchlist")
            val managed = isAdmin && rows.containsKey("manage")
            if (managed) { rows.remove("refresh"); rows.remove("delete") }
            val tech = extras.optJSONObject("techSpec")
            fun dress(act: String, glyph: String? = null, label: String? = null, value: String = "", chev: Boolean = false) {
                val r = rows[act] ?: return
                if (glyph != null) r.put("icon", icon(glyph))
                if (label != null) r.put("label", label)
                if (value.isNotEmpty() && value != "null") r.put("val", value)
                if (chev) r.put("chev", true)
            }
            dress("watch-together", "plex-together")
            dress("audio", label = strings.t("mediaPlayerPage.audio"), value = tech?.optString("audio").orEmpty(), chev = true)
            dress("subtitles", "plex-subtitles", strings.t("mediaPlayerPage.subtitles"), tech?.optString("subs").orEmpty(), true)
            dress("play-version", "plex-wrench", value = versionLabel, chev = true)
            dress("collection", "plex-playlist")
            dress("manage", "pencil")
            rows["stars"]?.let { s ->
                val filled = s.optInt("filled")
                rows["rate"] = JSONObject().put("k", "row").put("label", strings.t("mediaPlayerPage.rate")).put("icon", icon("star")).put("chev", true).put("dis", false).put("sub", false).put("cur", false)
                    .apply { if (filled > 0) put("val", "\u2605".repeat(filled)) }
                rows.remove("stars")
            }
            val order = listOf("watch-together", "audio", "subtitles", "play-version", "play-next", "cw-remove", "cw-add", "watchlist", "rate", "collection", "manage", "file-info")
            // anything not named (spoilers, Go to show, mark the season watched…) keeps its place just above Add to collection
            val rest = rows.keys.filter { it !in order }
            val sorted = order.subList(0, order.indexOf("collection")) + rest + order.subList(order.indexOf("collection"), order.size)
            val out = JSONArray(); val outActs = ArrayList<String>()
            for (act in sorted) { out.put(rows[act] ?: continue); outActs.add(act) }
            return NativeTitleMenu(JSONObject().put("title", "").put("server", "").put("logoUrl", "").put("logoData", "").put("plex", true).put("items", out), outActs)
        }

        /** The Plex list's "Rate ›" sub-list: Back and the star row. */
        fun rateList(strings: com.servermanagerportal.mediaplayer.data.Strings, userRating: Double): NativeTitleMenu {
            val stars = Math.max(0, Math.min(5, Math.round(userRating / 2.0).toInt()))
            val items = JSONArray()
                .put(JSONObject().put("k", "row").put("label", strings.t("mediaPlayerPage.back")).put("icon", icon("chevron-left")).put("chev", false).put("dis", false).put("sub", false).put("cur", false))
                .put(JSONObject().put("k", "stars").put("label", strings.t("mediaPlayerPage.rate")).put("filled", stars).put("clear", stars > 0)
                    .apply { if (stars > 0) put("clearLabel", strings.t("mediaPlayerPage.clearRating")) })
            return NativeTitleMenu(JSONObject().put("title", "").put("server", "").put("logoUrl", "").put("logoData", "").put("items", items), listOf("main", "stars"))
        }
    }
}
