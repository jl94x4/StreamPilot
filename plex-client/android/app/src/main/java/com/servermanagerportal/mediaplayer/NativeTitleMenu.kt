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

        fun build(strings: com.servermanagerportal.mediaplayer.data.Strings, extras: JSONObject, input: JSONObject, isAdmin: Boolean, allowDelete: Boolean, spoilerShows: JSONArray? = null, continueWatching: Boolean = false): NativeTitleMenu {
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
                if (input.optBoolean("watchTogether")) row(strings.t("mediaPlayerPage.watchTogether"), "watch-together", "users")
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
            // The web menu's scrape picks up its "Rate" caption as the server line under the logo; the native copy keeps that so the two read the same.
            val menu = JSONObject().put("title", extras.optString("title")).put("server", if (acts.contains("stars")) strings.t("mediaPlayerPage.rate") else "").put("logoUrl", extras.optString("logo")).put("logoData", "").put("items", items)
            return NativeTitleMenu(menu, acts)
        }
    }
}
