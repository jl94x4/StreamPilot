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

    /** Setting "Coloured studio / network / streaming logos": the marks keep their own colours instead of being turned white. */
    private fun coloured(context: Context): Boolean = try { com.servermanagerportal.mediaplayer.data.NativeSettings(com.servermanagerportal.mediaplayer.data.AppPrefs(context)).player().optBoolean("colourBrandLogos", false) } catch (_: Throwable) { false }
    private fun enabled(context: Context): Boolean = try { com.servermanagerportal.mediaplayer.data.NativeSettings(com.servermanagerportal.mediaplayer.data.AppPrefs(context)).player().optBoolean("showServiceBrandLogos", true) } catch (_: Exception) { true }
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

    private val ids = ConcurrentHashMap<String, String>()

    /** Plex often has no TMDB id for a show (TVDB / IMDb only): look it up by name, once, and remember it. "" means TMDB has no match. */
    private fun searched(context: Context, item: JSONObject, wait: Boolean, later: (() -> Unit)?): Pair<String, String>? {
        val type = Js.str(item.opt("type")).lowercase()
        val movie = type == "movie"
        val name = (if (movie || type == "show") Js.str(item.opt("title")) else Js.str(item.opt("showTitle"))).trim().replace(Regex("\\s*\\((19|20)\\d\\d\\)$"), "").takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val titleYear = Regex("\\(((19|20)\\d\\d)\\)$").find((if (movie || type == "show") Js.str(item.opt("title")) else Js.str(item.opt("showTitle"))).trim())?.groupValues?.get(1)
        val year = if (movie) Js.str(item.opt("year")).takeIf { it.length == 4 && it.all { c -> c.isDigit() } } ?: titleYear else titleYear
        val k = (if (movie) "movie" else "tv") + "|" + name.lowercase() + "|" + (year ?: "")
        val prefs = context.getSharedPreferences("smp_brand_ids", Context.MODE_PRIVATE)
        val known = ids[k] ?: prefs.getString(k, null)?.also { ids[k] = it }
        if (known != null) return if (known.isEmpty()) null else (if (movie) "movie" else "tv") to known
        val kind = if (movie) "movie" else "tv"
        fun lookup(): String? {
            val found = try {
                byExternal(item, movie)?.let { id -> ids[k] = id; prefs.edit().putString(k, id).apply(); return id }
                val key = com.servermanagerportal.mediaplayer.BuildConfig.TMDB_FALLBACK_KEY
                if (key.isEmpty()) return null
                val u = "https://api.themoviedb.org/3/search/$kind?api_key=$key&query=" + java.net.URLEncoder.encode(name, "UTF-8") + (if (year != null) (if (movie) "&year=$year" else "&first_air_date_year=$year") else "")
                val con = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                con.connectTimeout = 8000; con.readTimeout = 8000
                val text = con.inputStream.bufferedReader().use { it.readText() }
                Js.list(JSONObject(text).opt("results")).firstOrNull()?.opt("id")?.toString()?.takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } }
            } catch (_: Throwable) { return null }
            ids[k] = found ?: ""; prefs.edit().putString(k, found ?: "").apply()
            return found
        }
        if (wait) return lookup()?.let { kind to it }
        if (asked.add("q|" + k)) Thread { if (lookup() != null) later?.invoke() }.start()
        return null
    }

    /** TMDB /find by the item's own TVDB or IMDb id: exact, and for an episode it answers with the show. */
    private fun byExternal(item: JSONObject, movie: Boolean): String? {
        val key = com.servermanagerportal.mediaplayer.BuildConfig.TMDB_FALLBACK_KEY
        if (key.isEmpty()) return null
        for ((src, field) in listOf("tvdb_id" to "tvdbId", "imdb_id" to "imdbId")) {
            val v = Js.str(item.opt(field)).trim().takeIf { it.isNotEmpty() && it != "null" } ?: continue
            try {
                val con = java.net.URL("https://api.themoviedb.org/3/find/" + java.net.URLEncoder.encode(v, "UTF-8") + "?api_key=" + key + "&external_source=" + src).openConnection() as java.net.HttpURLConnection
                con.connectTimeout = 8000; con.readTimeout = 8000
                val o = JSONObject(con.inputStream.bufferedReader().use { it.readText() })
                val hit = if (movie) Js.list(o.opt("movie_results")).firstOrNull()?.opt("id")
                else (Js.list(o.opt("tv_results")).firstOrNull()?.opt("id") ?: Js.list(o.opt("tv_episode_results")).firstOrNull()?.opt("show_id") ?: Js.list(o.opt("tv_season_results")).firstOrNull()?.opt("show_id"))
                hit?.toString()?.takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } }?.let { return it }
            } catch (ex: Throwable) { SpLog.swallowed(ex) }
        }
        return null
    }

    /** What TMDB says (through the Portal route the web page uses). Blocks on the network: worker threads only. */
    private fun pack(f: Facts): JSONObject {
        fun arr(l: List<Cand>) = org.json.JSONArray(l.map { JSONObject().put("n", it.name).put("l", it.tmdbLogo) })
        return JSONObject().put("at", System.currentTimeMillis()).put("s", arr(f.streaming)).put("st", arr(f.studios)).put("nw", arr(f.networks))
    }

    private fun unpack(o: JSONObject): Facts {
        fun l(k: String) = Js.list(o.opt(k)).map { Cand(Js.str(it.opt("n")), Js.str(it.opt("l"))) }
        return Facts(l("s"), l("st"), l("nw"))
    }

    /** What TMDB said is kept on the device for a week, so a title opens with its mark already known. */
    private fun saved(context: Context, k: String): Facts? = try {
        context.getSharedPreferences("smp_brand_facts", Context.MODE_PRIVATE).getString(k, null)?.let { JSONObject(it) }
            ?.takeIf { System.currentTimeMillis() - it.optLong("at") < 7L * 24 * 3600 * 1000 }?.let { unpack(it) }
    } catch (_: Throwable) { null }

    private fun fetch(context: Context, kind: String, id: String): Facts? {
        facts["$kind/$id"]?.let { return it }
        saved(context, "$kind/$id")?.let { facts["$kind/$id"] = it; return it }
        return try {
            val r = NativeItemExtras.routes(context).handle("/api/discovery/proxy/$kind/$id", "GET", "", JSONObject(), setOf("all")) ?: return null
            fun named(v: Any?) = Js.list(v).map { Cand(Js.str(it.opt("name")), Js.str(it.opt("logoPath")).takeIf { p -> p != "null" }.orEmpty()) }.filter { it.name.isNotEmpty() && it.name != "null" }
            val region = java.util.Locale.getDefault().country.ifEmpty { "GB" }
            val watch = Js.list(r.opt("watchProviders"))
            val here = watch.firstOrNull { Js.str(it.opt("iso_3166_1")).equals(region, true) } ?: watch.firstOrNull { Js.str(it.opt("iso_3166_1")).equals("GB", true) }
            val streaming = Js.list(here?.opt("flatrate")).map { Cand(Js.str(it.opt("name")).ifEmpty { Js.str(it.opt("provider_name")) }, Js.str(it.opt("logoPath")).takeIf { p -> p != "null" }.orEmpty()) }.filter { it.name.isNotEmpty() }
            Facts(streaming, named(r.opt("productionCompanies")), named(r.opt("networks"))).also {
                facts["$kind/$id"] = it
                if (it.streaming.isNotEmpty() || it.studios.isNotEmpty() || it.networks.isNotEmpty()) context.getSharedPreferences("smp_brand_facts", Context.MODE_PRIVATE).edit().putString("$kind/$id", pack(it).toString()).apply()
            }
        } catch (e: Throwable) { android.util.Log.w("BrandLogo", "tmdb $kind/$id: ${SpLog.msg(e)}"); null }
    }

    /** TMDB company logos that turned out unusable (a solid box, a square badge, a smudge): skipped, so the next company with a proper mark is used instead. */
    private val bad: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** First candidate with a mark: the bundled / catalogue one, else TMDB's own logo for it. */
    private fun pick(list: List<Cand>, known: Boolean = false): String? {
        // marks we prefer over what the catalogue / TMDB would give
        for (c in list) when (StudioLogos.normalize(c.name)) { "now", "now tv", "nowtv" -> return "/static/logos/now-tv.svg" }
        for (c in list) if (Regex("^(channel ?4( .*)?|c4)$").matches(StudioLogos.normalize(c.name))) return "/static/logos/channel-4-2022.svg"
        for (c in list) if (Regex("^philo( .*)?$").matches(StudioLogos.normalize(c.name))) return "/static/logos/philo-light.svg"
        for (c in list) if (Regex("^bbc( .*)?$").matches(StudioLogos.normalize(c.name))) return "/static/logos/bbc.svg"
        for (c in list) if (Regex("^(itvx?|itv [1-4x]|itv[1-4]|itv hub|itv studios?)$").matches(StudioLogos.normalize(c.name))) return "/static/logos/itv.svg"
        for (c in list) StudioLogos.match(c.name, catalog)?.logoPath?.takeIf { it.isNotEmpty() }?.let { return it }
        return if (known) null else list.firstOrNull { it.tmdbLogo.isNotEmpty() && it.tmdbLogo !in bad }?.tmdbLogo
    }

    private fun path(item: JSONObject, f: Facts?): String? {
        val plexStudio = (listOf(Js.str(item.opt("studio")).trim().let { if (it == "null") "" else it }).filter { it.isNotEmpty() }.map { Cand(it) }) + labels(item.opt("studioLabels"))
        val plexNetworks = labels(item.opt("networkLabels"))
        val movie = Js.str(item.opt("type")).lowercase() == "movie"
        // a streaming brand that Plex itself lists as the studio / network counts as streaming too
        val plexStreaming = (plexNetworks + plexStudio).filter { StudioLogos.isStreamingBrandLabel(it.name) }
        // a streaming service that made / commissioned the title (it is the title's own network or studio) wins outright
        val own = ((f?.networks ?: emptyList()) + (f?.studios ?: emptyList())).filter { StudioLogos.isStreamingBrandLabel(it.name) }
        pick(own + plexStreaming)?.let { return it }
        val studios = (f?.studios ?: emptyList()).filter { !StudioLogos.isStreamingBrandLabel(it.name) } + plexStudio.filter { !StudioLogos.isStreamingBrandLabel(it.name) }
        val networks = (f?.networks ?: emptyList()).filter { !StudioLogos.isStreamingBrandLabel(it.name) } + plexNetworks.filter { !StudioLogos.isStreamingBrandLabel(it.name) }
        // a broadcaster we have the mark for (Channel 4 for Gogglebox) beats a service that only carries the title (Netflix in the US)
        pick(studios, true)?.let { return it }
        if (!movie) pick(networks, true)?.let { return it }
        pick(f?.streaming ?: emptyList())?.let { return it }
        // Studio, then Network; (a movie has no network)
        // a mark we have (bundled / catalogue) in either slot beats an unknown company's raw TMDB logo
        pick(studios, true)?.let { return it }
        if (!movie) pick(networks, true)?.let { return it }
        pick(studios)?.let { return it }
        return if (movie) null else pick(networks)
    }

    /**
     * Base64 PNG of the mark for [item], or empty. [wait] true (a worker thread) may ask TMDB; false (the main thread)
     * answers only from what is known, starts the lookup and runs [later] when there is something to draw.
     */
    fun data(context: Context, item: JSONObject, wait: Boolean = true, later: (() -> Unit)? = null): String {
        // Settings > Title pages > Studio / network logos
        if (!enabled(context)) return ""
        val key = tmdbKey(item) ?: searched(context, item, wait, later)
        var f = key?.let { facts["${it.first}/${it.second}"] ?: saved(context, "${it.first}/${it.second}")?.also { s -> facts["${it.first}/${it.second}"] = s } }
        if (f == null && key != null) {
            if (wait) f = fetch(context, key.first, key.second)
            else if (asked.add(key.second)) Thread { if (fetch(context, key.first, key.second) != null) later?.invoke() }.start()
        }
        var p = path(item, f)
        if (p == null) return ""
        var ck = p + if (coloured(context)) "|c" else ""
        if (!wait && !cache.containsKey(ck)) { Thread { settle(context, item, f)?.let { }; later?.invoke() }.start(); return "" }
        return settle(context, item, f).orEmpty()
    }

    /** Draws the mark for the item; a TMDB logo that is unusable is remembered as bad and the next candidate is tried (up to four). */
    private fun settle(context: Context, item: JSONObject, f: Facts?): String? {
        repeat(4) {
            val p = path(item, f) ?: return ""
            val ck = p + if (coloured(context)) "|c" else ""
            cache[ck]?.let { return it }
            val out = render(context, p)
            if (out.isEmpty() && !p.startsWith("/static/logos/") && bad.add(p)) return@repeat
            cache[ck] = out
            return out
        }
        return ""
    }

    /** Empty margins around a mark (Sky's file has a wide one) push it in from the text edge: cut down to the visible part. */
    private fun trimmed(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        var l = w; var r = -1; var t = h; var b = -1
        for (y in 0 until h) for (x in 0 until w) if (android.graphics.Color.alpha(px[y * w + x]) > 24) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
        if (r < l || b < t || (l == 0 && t == 0 && r == w - 1 && b == h - 1)) return src
        return Bitmap.createBitmap(src, l, t, r - l + 1, b - t + 1)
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
        if (!mostlyOpaque(px)) return src
        out.setHasAlpha(true) // a logo file with no transparency would otherwise save the cleared plate as black
        for (i in px.indices) if (android.graphics.Color.alpha(px[i]) > 200 && far(px[i], bg) < 90) px[i] = 0
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * A backing plate fills the picture. A framed mark on a clear ground (EVOKE's row of boxes) has the same ink in all four corners,
     * and taking that for a plate erased the whole logo.
     */
    internal fun mostlyOpaque(px: IntArray): Boolean = px.count { (it ushr 24) > 200 } > px.size * 0.6

    /** On the dark page a light or colourful mark stays as drawn; a dark one (black lettering) is turned white, so every mark reads. */
    private fun brandInk(src: Bitmap, file: String): Bitmap {
        if (file.startsWith("now-tv")) return src // NOW keeps its own gradient
        if (file.startsWith("cbeebies")) return src // CBeebies keeps its yellow lettering (turning the black outline and BBC boxes white would hide the BBC letters)
        val w = src.width; val h = src.height
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        val ink = when {
            file.startsWith("channel-4") -> 0xFF1FBF6B.toInt()
            file.startsWith("universal") -> 0xFF2F6FD6.toInt()
            else -> 0xFFFFFFFF.toInt()
        }
        var changed = false
        if (file.startsWith("disney-plus")) { // a white-only mark: it stays white (it was Disney+ blue)
            for (i in px.indices) if (android.graphics.Color.alpha(px[i]) > 0) px[i] = (px[i] and 0xFF000000.toInt()) or 0x00FFFFFF
            val o = src.copy(Bitmap.Config.ARGB_8888, true); o.setPixels(px, 0, w, 0, 0, w, h); return o
        }
        for (i in px.indices) {
            val p = px[i]
            if (android.graphics.Color.alpha(p) < 20) continue
            val r = android.graphics.Color.red(p); val g = android.graphics.Color.green(p); val b = android.graphics.Color.blue(p)
            val lum = 0.299 * r + 0.587 * g + 0.114 * b
            if (lum < 100 && Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b)) < 45) { px[i] = (p and 0xFF000000.toInt()) or (ink and 0x00FFFFFF); changed = true }
        }
        if (!changed) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }

    /** Coloured mode: dark, near-neutral parts of a mark (black lettering, a black silhouette) take the brand colour or white so nothing vanishes on the dark page; coloured parts are left alone. */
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

    /** A raw TMDB company logo is only worth showing as a clean, wide mark on a transparent ground: not a near-square badge, not a solid box, not a mostly-opaque smudge. */
    private fun usable(b: Bitmap): Boolean {
        if (b.width < b.height * 1.5f || b.width < 120) return false
        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        var solid = 0; for (p in px) if (android.graphics.Color.alpha(p) > 200) solid++
        return solid < px.size * 0.80
    }

    private fun render(context: Context, logoPath: String): String = try {
        val file = logoPath.substringAfterLast('/').let { if (it.startsWith("channel-4")) "channel-4-2022.svg" else it } // any Channel 4 entry draws the current mark
        val bundled = logoPath.startsWith("/static/logos/")
        val bmp: Bitmap? = (if (bundled) context.assets.open("native-logos/$file") else java.net.URL("https://image.tmdb.org/t/p/w500" + (if (logoPath.startsWith("/")) logoPath else "/$logoPath")).openStream()).use { s ->
            if (file.endsWith(".svg")) {
                val svg = SVG.getFromInputStream(s)
                val w = 800; val h = (800f * (svg.documentHeight.takeIf { it > 0 } ?: 100f) / (svg.documentWidth.takeIf { it > 0 } ?: 400f)).toInt().coerceIn(40, 600)
                if (svg.documentViewBox == null && svg.documentWidth > 0 && svg.documentHeight > 0) svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight) // no viewBox: without one the resize crops instead of scaling
                svg.setDocumentWidth(w.toFloat()); svg.setDocumentHeight(h.toFloat())
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { svg.renderToCanvas(Canvas(it)) }
            } else BitmapFactory.decodeStream(s)
        }
        // an unknown company's raw TMDB logo that is a small near-square badge (a production outfit's icon) looks worse than no mark
        val flat = bmp?.let { trimmed(unboxed(it)) }
        if (!bundled && (bmp == null || usable(flat!!).not())) "" else if (bmp == null) "" else ByteArrayOutputStream().also { trimmed(unboxed(bmp)).let { if (coloured(context)) brandInk(it, file) else readable(it) }.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray().let { android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
    } catch (e: Throwable) { android.util.Log.w("BrandLogo", "$logoPath: ${SpLog.msg(e)}"); "" }
}
