package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.Js
import org.json.JSONObject

/**
 * Starts an offline copy from the phone: asks the Kotlin `download-source` route where the file is, takes the title's details for the
 * Downloads page's grouping, and hands both to [MediaDownloader]. Runs off the main thread; [onDone] gets a short message to show.
 */
object PhoneDownloader {
    fun saved(context: Context, key: String): JSONObject? = try { MediaDownloader.get(context).find(key) } catch (_: Exception) { null }

    /** [resumeId] is a failed row to carry on from (Retry). */
    fun start(context: Context, key: String, serverId: String?, resumeId: String = "", onDone: (String) -> Unit) {
        Thread {
            val c = context.applicationContext
            val msg = try {
                val routes = NativeItemExtras.routes(c)
                val q = if (serverId.isNullOrEmpty()) "" else "server=" + java.net.URLEncoder.encode(serverId, "UTF-8")
                val enc = java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")
                val src = routes.handle("/api/media-player/download-source/$enc", "GET", q, JSONObject(), setOf("all")) ?: throw IllegalStateException("This title cannot be downloaded.")
                val item = routes.handle("/api/media-player/item/$enc", "GET", q, JSONObject(), setOf("all"))?.let { it.optJSONObject("item") ?: it } ?: JSONObject()
                val type = item.optString("type", "movie")
                val showTitle = Js.str(item.opt("showTitle")).takeIf { it != "null" }.orEmpty()
                val meta = JSONObject().put("year", item.optInt("year", 0)).put("summary", Js.str(item.opt("summary")).takeIf { it != "null" }.orEmpty())
                    .put("durationMs", item.optDouble("durationMs", 0.0).let { if (it.isNaN()) 0.0 else it })
                if (type == "episode") {
                    meta.put("showTitle", showTitle).put("seasonTitle", Js.str(item.opt("seasonTitle")).takeIf { it != "null" }.orEmpty())
                        .put("seasonIndex", item.optInt("parentIndex", 0)).put("episodeIndex", item.optInt("index", 0)).put("episodeTitle", item.optString("title"))
                }
                val thumb = com.servermanagerportal.mediaplayer.data.BrowseCards.cardImage(item, false)
                val title = src.optString("title").ifEmpty { item.optString("title") }.let { if (type == "episode" && showTitle.isNotEmpty()) showTitle else it }
                val row = MediaDownloader.get(c).start(src, key, title.ifEmpty { "Download" }, type, serverId.orEmpty(), thumb, meta, resumeId)
                if (row.optString("status") == "complete") "Already downloaded" else "Downloading"
            } catch (e: Exception) { e.message?.takeIf { it.isNotEmpty() } ?: "Could not start the download." }
            onDone(msg)
        }.start()
    }

    fun remove(context: Context, key: String): Boolean {
        val row = saved(context, key) ?: return false
        val ok = MediaDownloader.get(context).delete(row.optString("id"))
        PhoneDownloads.refresh()
        return ok
    }
}
