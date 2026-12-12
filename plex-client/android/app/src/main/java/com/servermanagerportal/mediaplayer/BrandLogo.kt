package com.servermanagerportal.mediaplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.BitmapFactory
import com.caverock.androidsvg.SVG
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.StudioCatalog
import com.servermanagerportal.mediaplayer.data.StudioLogos
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * The studio / network / streaming mark that sits above a title's clear logo (Home billboard and title page).
 * Port of resolvePlayerBrandLogo (client/media-player/studioLogo.js): a movie takes its studio, anything else its
 * network, then the studio; the marks are the bundled files under assets/native-logos (png as is, svg drawn here).
 */
object BrandLogo {
    private val cache = ConcurrentHashMap<String, String>()
    private val networks get() = StudioCatalog.DISCOVER_NETWORKS + StudioCatalog.DISCOVER_NETWORKS_EXTRA
    private val studios get() = StudioCatalog.DISCOVER_STUDIOS + StudioCatalog.DISCOVER_STUDIOS_EXTRA

    private fun strings(v: Any?): List<String> = Js.list(v).map { Js.str(it).trim() }.filter { it.isNotEmpty() && it != "null" }

    private fun path(item: JSONObject): String? {
        val movie = Js.str(item.opt("type")).lowercase() == "movie"
        val studio = Js.str(item.opt("studio")).trim().let { if (it == "null") "" else it }
        val networkLabels = strings(item.opt("networkLabels")); val studioLabels = strings(item.opt("studioLabels"))
        fun hit(name: String, list: List<StudioCatalog.Company>) = StudioLogos.match(name, list)?.takeIf { it.logoPath.isNotEmpty() }?.logoPath
        if (movie) {
            for (n in listOf(studio) + studioLabels) { if (n.isEmpty()) continue; (hit(n, studios) ?: hit(n, networks))?.let { return it } }
            return null
        }
        for (n in networkLabels) (hit(n, networks) ?: if (StudioLogos.isStreamingBrandLabel(n)) (hit(n, studios)) else null)?.let { return it }
        if (studio.isNotEmpty()) hit(studio, networks)?.let { return it }
        for (n in studioLabels) { if (StudioLogos.isStreamingBrandLabel(n)) continue; hit(n, networks)?.let { return it } }
        for (n in listOf(studio) + studioLabels) { if (n.isEmpty() || StudioLogos.isStreamingBrandLabel(n)) continue; hit(n, studios)?.let { return it } }
        if (studio.isNotEmpty() && StudioLogos.isStreamingBrandLabel(studio)) hit(studio, networks)?.let { return it }
        return null
    }

    /** Base64 PNG of the mark for [item], or empty. Off the main thread is fine; results are kept. */
    fun data(context: Context, item: JSONObject): String {
        val p = path(item) ?: return ""
        return cache.getOrPut(p) { render(context, p) }
    }

    private fun render(context: Context, logoPath: String): String = try {
        val file = logoPath.substringAfterLast('/')
        val bmp: Bitmap? = context.assets.open("native-logos/$file").use { s ->
            if (file.endsWith(".svg")) {
                val svg = SVG.getFromInputStream(s)
                val w = 400; val h = (400f * (svg.documentHeight.takeIf { it > 0 } ?: 100f) / (svg.documentWidth.takeIf { it > 0 } ?: 400f)).toInt().coerceIn(40, 600)
                svg.setDocumentWidth(w.toFloat()); svg.setDocumentHeight(h.toFloat())
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
            } else BitmapFactory.decodeStream(s)
        }
        if (bmp == null) "" else ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
    } catch (e: Throwable) { android.util.Log.w("BrandLogo", "$logoPath: ${e.message}"); "" }
}
