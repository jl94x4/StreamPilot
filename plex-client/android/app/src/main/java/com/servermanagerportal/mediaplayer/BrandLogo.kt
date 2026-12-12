package com.servermanagerportal.mediaplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import com.caverock.androidsvg.SVG
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.StudioCatalog
import com.servermanagerportal.mediaplayer.data.StudioLogos
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * The mark that sits above a title's clear logo (Home billboard and title page). It goes Streaming, then Studio, then
 * Network: the service the title is on (TMDB watch providers, subscription, the viewer's region), else the production
 * company, else the broadcaster. Plex's own studio / network tags count alongside TMDB's. Marks come from the bundled
 * files (assets/native-logos: png as is, svg drawn here) or, for a company the catalogue lacks, TMDB's own logo.
 */
object BrandLogo {
    private class Cand(val name: String, val tmdbLogo: String = "")
    private class Facts(val streaming: List<Cand>, val studios: List<Cand>, val networks: List<Cand>)

    private val cache = ConcurrentHashMap<String, String>()
    private val facts = ConcurrentHashMap<String, Facts>()
    private val asked = java.util.Collections.synchronizedSet(HashSet<String>())
    private val catalog get() = StudioCatalog.DISCOVER_NETWORKS + StudioCatalog.DISCOVER_NETWORKS_EXTRA + StudioCatalog.DISCOVER_STUDIOS + StudioCatalog.DISCOVER_STUDIOS_EXTRA

    private fun labels(v: Any?): List<Cand> = Js.list(v).map { Js.str(it).trim() }.filter { it.isNotEmpty() && it != "null" }.map { Cand(it) }

    private fun tmdbKey(item: JSONObject): Pair<String, String>? {
        val type = Js.str(item.opt("type")).lowercase()
        val movie = type == "movie"
        // an episode / season carries its own ids (TVDB numbers): only the show's TMDB id will do
        val id = Js.str(if (movie || type == "show") item.opt("tmdbId") else item.opt("showTmdbId"))
            .takeIf { it.isNotEmpty() && it != "null" && it.all { c -> c.isDigit() } } ?: return null
        return (if (movie) "movie" else "tv") to id
    }

    /** What TMDB says (through the Portal route the web page uses). Blocks on the network: worker threads only. */
    private fun fetch(context: Context, kind: String, id: String): Facts? {
        facts["$kind/$id"]?.let { return it }
        return try {
            val r = NativeItemExtras.routes(context).handle("/api/discovery/proxy/$kind/$id", "GET", "", JSONObject(), setOf("all")) ?: return null
            fun named(v: Any?) = Js.list(v).map { Cand(Js.str(it.opt("name")), Js.str(it.opt("logoPath")).takeIf { p -> p != "null" }.orEmpty()) }.filter { it.name.isNotEmpty() && it.name != "null" }
            val region = java.util.Locale.getDefault().country.ifEmpty { "GB" }
            val watch = Js.list(r.opt("watchProviders"))
            val here = watch.firstOrNull { Js.str(it.opt("iso_3166_1")).equals(region, true) } ?: watch.firstOrNull { Js.str(it.opt("iso_3166_1")).equals("GB", true) }
            val streaming = Js.list(here?.opt("flatrate")).map { Cand(Js.str(it.opt("name")).ifEmpty { Js.str(it.opt("provider_name")) }, Js.str(it.opt("logoPath")).takeIf { p -> p != "null" }.orEmpty()) }.filter { it.name.isNotEmpty() }
            Facts(streaming, named(r.opt("productionCompanies")), named(r.opt("networks"))).also { facts["$kind/$id"] = it }
        } catch (e: Throwable) { android.util.Log.w("BrandLogo", "tmdb $kind/$id: ${e.message}"); null }
    }

    /** First candidate with a mark: the bundled / catalogue one, else TMDB's own logo for it. */
    private fun pick(list: List<Cand>): String? {
        for (c in list) StudioLogos.match(c.name, catalog)?.logoPath?.takeIf { it.isNotEmpty() }?.let { return it }
        return list.firstOrNull { it.tmdbLogo.isNotEmpty() }?.tmdbLogo
    }

    private fun path(item: JSONObject, f: Facts?): String? {
        val plexStudio = (listOf(Js.str(item.opt("studio")).trim().let { if (it == "null") "" else it }).filter { it.isNotEmpty() }.map { Cand(it) }) + labels(item.opt("studioLabels"))
        val plexNetworks = labels(item.opt("networkLabels"))
        val movie = Js.str(item.opt("type")).lowercase() == "movie"
        // a streaming brand that Plex itself lists as the studio / network counts as streaming too
        val plexStreaming = (plexNetworks + plexStudio).filter { StudioLogos.isStreamingBrandLabel(it.name) }
        pick((f?.streaming ?: emptyList()) + plexStreaming)?.let { return it }
        val studios = (f?.studios ?: emptyList()) + plexStudio.filter { !StudioLogos.isStreamingBrandLabel(it.name) }
        val networks = (f?.networks ?: emptyList()) + plexNetworks.filter { !StudioLogos.isStreamingBrandLabel(it.name) }
        // Studio, then Network; (a movie has no network)
        pick(studios)?.let { return it }
        return if (movie) null else pick(networks)
    }

    /**
     * Base64 PNG of the mark for [item], or empty. [wait] true (a worker thread) may ask TMDB; false (the main thread)
     * answers only from what is known, starts the lookup and runs [later] when there is something to draw.
     */
    fun data(context: Context, item: JSONObject, wait: Boolean = true, later: (() -> Unit)? = null): String {
        val key = tmdbKey(item)
        var f = key?.let { facts["${it.first}/${it.second}"] }
        if (f == null && key != null) {
            if (wait) f = fetch(context, key.first, key.second)
            else if (asked.add(key.second)) Thread { if (fetch(context, key.first, key.second) != null) later?.invoke() }.start()
        }
        val p = path(item, f)
        if (p == null) return ""
        if (!wait && !cache.containsKey(p)) { Thread { cache.getOrPut(p) { render(context, p) }; later?.invoke() }.start(); return "" }
        return cache.getOrPut(p) { render(context, p) }
    }

    /** A mark drawn on a solid plate (Marvel's red box) would tint into a white block: when all four corners share one opaque colour, that colour goes transparent and only the lettering is left. */
    private fun unboxed(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val corners = listOf(src.getPixel(0, 0), src.getPixel(w - 1, 0), src.getPixel(0, h - 1), src.getPixel(w - 1, h - 1))
        val bg = corners[0]
        fun far(a: Int, b: Int) = Math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) + Math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) + Math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
        if (android.graphics.Color.alpha(bg) < 220 || corners.any { far(it, bg) > 30 || android.graphics.Color.alpha(it) < 220 }) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val px = IntArray(w * h); out.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) if (android.graphics.Color.alpha(px[i]) > 200 && far(px[i], bg) < 90) px[i] = 0
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** On the dark page a light or colourful mark stays as drawn; a dark one (black lettering) is turned white, so every mark reads. */
    private fun readable(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        var sum = 0.0; var n = 0
        for (p in px) { val a = android.graphics.Color.alpha(p); if (a > 128) { sum += 0.299 * android.graphics.Color.red(p) + 0.587 * android.graphics.Color.green(p) + 0.114 * android.graphics.Color.blue(p); n++ } }
        if (n == 0 || sum / n > 150) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        for (i in px.indices) px[i] = (px[i] and 0xFF000000.toInt()) or 0x00FFFFFF
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    private fun render(context: Context, logoPath: String): String = try {
        val file = logoPath.substringAfterLast('/')
        val bundled = logoPath.startsWith("/static/logos/")
        val bmp: Bitmap? = (if (bundled) context.assets.open("native-logos/$file") else java.net.URL("https://image.tmdb.org/t/p/w300" + (if (logoPath.startsWith("/")) logoPath else "/$logoPath")).openStream()).use { s ->
            if (file.endsWith(".svg")) {
                val svg = SVG.getFromInputStream(s)
                val w = 400; val h = (400f * (svg.documentHeight.takeIf { it > 0 } ?: 100f) / (svg.documentWidth.takeIf { it > 0 } ?: 400f)).toInt().coerceIn(40, 600)
                svg.setDocumentWidth(w.toFloat()); svg.setDocumentHeight(h.toFloat())
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
            } else BitmapFactory.decodeStream(s)
        }
        if (bmp == null) "" else ByteArrayOutputStream().also { readable(unboxed(bmp)).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
    } catch (e: Throwable) { android.util.Log.w("BrandLogo", "$logoPath: ${e.message}"); "" }
}
