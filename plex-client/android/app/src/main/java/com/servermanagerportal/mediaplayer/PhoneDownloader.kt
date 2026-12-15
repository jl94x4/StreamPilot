package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.Js
import org.json.JSONObject

/**
 * Starts an offline copy from the phone: asks the Kotlin `download-source` route where the file is, takes the title's details for the
 * Downloads page's grouping, and hands both to [MediaDownloader]. Runs off the main thread; [onDone] gets a short message to show.
 */
object PhoneDownloader {
    /** The sizes a copy can be made at (the ids `download-source` takes); a smaller one is a transcode PMS makes for the download. */
    val QUALITIES = listOf("original" to "Original (as stored)", "1080-20" to "1080p · 20 Mbps", "1080-12" to "1080p · 12 Mbps", "1080-8" to "1080p · 8 Mbps", "720-4" to "720p · 4 Mbps", "720-2" to "720p · 2 Mbps", "480-1.5" to "480p · 1.5 Mbps", "360-0.7" to "360p · 0.7 Mbps")

    fun saved(context: Context, key: String): JSONObject? = try { MediaDownloader.get(context).find(key) } catch (_: Exception) { null }

    /** [resumeId] is a failed row to carry on from (Retry). */
    fun start(context: Context, key: String, serverId: String?, resumeId: String = "", quality: String = "", onDone: (String) -> Unit) {
        Thread {
            val c = context.applicationContext
            val msg = try {
                val routes = NativeItemExtras.routes(c)
                val q = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")
                val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
                // A retry keeps the size the copy was started at.
                val want = quality.ifEmpty { saved(c, key)?.optJSONObject("meta")?.optString("quality").orEmpty() }.ifEmpty { "original" }
                val srcQ = if (want == "original") q else (if (q.isEmpty()) "" else "$q&") + "quality=" + java.net.URLEncoder.encode(want, "UTF-8")
                val src = routes.handle("/api/media-player/download-source/$enc", "GET", srcQ, JSONObject(), setOf("all")) ?: throw IllegalStateException("This title cannot be downloaded.")
                val item = routes.handle("/api/media-player/item/$enc", "GET", q, JSONObject(), setOf("all"))?.let { it.optJSONObject("item") ?: it } ?: JSONObject()
                val type = item.optString("type", "movie")
                val showTitle = Js.str(item.opt("showTitle")).takeIf { it != "null" }.orEmpty()
                val meta = JSONObject().put("year", item.optInt("year", 0)).put("summary", Js.str(item.opt("summary")).takeIf { it != "null" }.orEmpty())
                    .put("durationMs", item.optDouble("durationMs", 0.0).let { if (it.isNaN()) 0.0 else it })
                if (type == "episode") {
                    meta.put("showTitle", showTitle).put("seasonTitle", Js.str(item.opt("seasonTitle")).takeIf { it != "null" }.orEmpty())
                        .put("seasonIndex", item.optInt("parentIndex", 0)).put("episodeIndex", item.optInt("index", 0)).put("episodeTitle", item.optString("title"))
                }
                if (want != "original") meta.put("quality", want)
                val thumb = com.servermanagerportal.mediaplayer.data.BrowseCards.cardImage(item, false)
                val title = src.optString("title").ifEmpty { item.optString("title") }.let { if (type == "episode" && showTitle.isNotEmpty()) showTitle else it }
                val row = MediaDownloader.get(c).start(src, key, title.ifEmpty { "Download" }, type, serverId.orEmpty(), thumb, meta, resumeId)
                if (row.optString("status") == "complete") "Already downloaded" else "Downloading"
            } catch (e: Exception) { e.message?.takeIf { it.isNotEmpty() } ?: "Could not start the download." }
            onDone(msg)
        }.start()
    }

    /** Copies saved by the old page kept a bare episode title and no poster or grouping: fill them in from the item once (needs the server). */
    fun repair(context: Context) {
        Thread {
            try {
                val c = context.applicationContext
                val store = MediaDownloadsStore(c)
                val routes = NativeItemExtras.routes(c)
                for (row in store.list()) {
                    val meta = row.optJSONObject("meta")
                    val needs = row.optString("img").isEmpty() && row.optString("thumbUrl").isEmpty() || (row.optString("type") == "episode" && (meta == null || meta.optString("showTitle").isEmpty()))
                    if (!needs) continue
                    val key = row.optString("ratingKey"); if (key.isEmpty()) continue
                    val sid = row.optString("serverId")
                    val q = if (sid.isEmpty()) "" else "server=" + java.net.URLEncoder.encode(sid, "UTF-8")
                    val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
                    val item = routes.handle("/api/media-player/item/$enc", "GET", q, JSONObject(), setOf("all"))?.let { it.optJSONObject("item") ?: it } ?: continue
                    val type = item.optString("type", row.optString("type"))
                    val showTitle = Js.str(item.opt("showTitle")).takeIf { it != "null" }.orEmpty()
                    val m = meta ?: JSONObject()
                    m.put("year", item.optInt("year", 0)).put("summary", Js.str(item.opt("summary")).takeIf { it != "null" }.orEmpty())
                    if (type == "episode") m.put("showTitle", showTitle).put("seasonTitle", Js.str(item.opt("seasonTitle")).takeIf { it != "null" }.orEmpty()).put("seasonIndex", item.optInt("parentIndex", 0)).put("episodeIndex", item.optInt("index", 0)).put("episodeTitle", item.optString("title"))
                    row.put("meta", m)
                    com.servermanagerportal.mediaplayer.data.BrowseCards.cardImage(item, false).takeIf { it.isNotEmpty() }?.let { row.put("img", it); row.put("thumbUrl", it) }
                    store.put(row)
                }
                PhoneDownloads.refresh()
            } catch (e: Exception) { android.util.Log.w("PhoneDownloader", "repair failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** A season's episodes, queued one after another (the downloader runs one at a time). [onDone] gets a message. */
    fun startSeason(context: Context, seasonKey: String, serverId: String?, quality: String = "", onDone: (String) -> Unit) {
        Thread {
            val c = context.applicationContext
            try {
                val q = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")
                val page = NativeItemExtras.routes(c).handle("/api/media-player/item/" + java.net.URLEncoder.encode(seasonKey, "UTF-8"), "GET", q, JSONObject(), setOf("all"))
                val eps = page?.optJSONArray("episodes") ?: page?.optJSONObject("item")?.optJSONArray("episodes")
                val keys = (0 until (eps?.length() ?: 0)).mapNotNull { eps?.optJSONObject(it)?.optString("key")?.takeIf { k -> k.isNotEmpty() } }
                if (keys.isEmpty()) { onDone("No episodes to download."); return@Thread }
                var n = 0
                for (k in keys) { if (saved(c, k) == null) { start(c, k, serverId, "", quality) { }; n++; Thread.sleep(700) } }
                onDone(if (n == 0) "Already downloaded" else "Downloading $n episodes")
            } catch (e: Exception) { onDone(e.message?.takeIf { it.isNotEmpty() } ?: "Could not start the download.") }
        }.start()
    }

    fun remove(context: Context, key: String): Boolean {
        val row = saved(context, key) ?: return false
        val ok = MediaDownloader.get(context).delete(row.optString("id"))
        PhoneDownloads.refresh()
        return ok
    }
}
