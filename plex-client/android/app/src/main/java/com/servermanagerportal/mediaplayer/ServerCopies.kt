package com.servermanagerportal.mediaplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.util.Base64
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.ItemService
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.PlexClient
import com.servermanagerportal.mediaplayer.data.PlexHeaders
import com.servermanagerportal.mediaplayer.data.PlexServer
import com.servermanagerportal.mediaplayer.data.PlexItemMapper
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * The title page's server icon (only with two or more servers enabled): the round picture of whoever owns the server this title is
 * opened from, and the list of servers that have the same title (matched on its plex:// id), each with its quality, to switch to.
 */
object ServerCopies {
    private const val AVATAR_KEY = "smp-server-avatars-native-v3"
    class Copy(val server: PlexServer, val ratingKey: String, val quality: String, val avatar: String, val info: List<Pair<String, String>> = emptyList())

    private val memo = ConcurrentHashMap<String, List<Copy>>()
    private val loading = ConcurrentHashMap.newKeySet<String>()
    private val avatars = ConcurrentHashMap<String, String>()
    @Volatile private var avatarUrls: Map<String, String>? = null
    @Volatile private var avatarsAt = 0L

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun servers(context: Context) = MirroredPlexState(AppPrefs(context)).enabledServers()

    fun multi(context: Context): Boolean = try { servers(context).size > 1 } catch (_: Exception) { false }

    fun cached(key: String, serverId: String): List<Copy>? = memo["$serverId|$key"]

    /** The round picture (base64 PNG) for a server, or the first letter of its name on a colour until the real one is in. */
    /** The real picture, fetched now when it is not in yet (call off the main thread); the letter circle only if plex.tv has none. */
    fun avatarNow(context: Context, serverId: String): String {
        avatars[serverId]?.let { return it }
        val server = servers(context).firstOrNull { it.id == serverId } ?: return avatar(context, serverId)
        return avatarFor(server, avatarUrls(context)[serverId]).also { b -> if (avatars[serverId] == b) AppPrefs(context).put("smp-server-avatar-img-" + serverId, b) }
    }

    /** rating key -> the title's clear logo address, filled by [infoFor]. */
    val logos = ConcurrentHashMap<String, String>()

    /** Fetches every enabled server's picture in the background so the title page never shows the letter first. Saved, so the next launch has them at once. */
    fun warmAvatars(context: Context) {
        Thread { try { avatarUrls(context); servers(context).forEach { avatarNow(context, it.id) } } catch (ex: Exception) { SpLog.swallowed(ex) } }.start()
    }

    fun avatar(context: Context, serverId: String): String {
        avatars[serverId]?.let { return it }
        AppPrefs(context).get("smp-server-avatar-img-" + serverId)?.takeIf { it.length > 100 }?.let { avatars[serverId] = it; return it }
        val name = servers(context).firstOrNull { it.id == serverId }?.name.orEmpty()
        return letterCircle(name)
    }

    /** Starts the lookup in the background (once per title); [done] runs when the copies are known and are new. */
    fun warm(context: Context, item: JSONObject, key: String, serverId: String, done: () -> Unit) {
        val id = "$serverId|$key"
        if (memo.containsKey(id) || !loading.add(id)) return
        Thread {
            try {
                val copies = find(context, item, key, serverId)
                memo[id] = copies
                done()
            } catch (e: Exception) {
                android.util.Log.w("NativeNav", "other servers failed: ${SpLog.msg(e)}")
            } finally { loading.remove(id) }
        }.start()
    }

    private fun typeNumber(type: String) = when (type) { "movie" -> 1; "show" -> 2; "season" -> 3; "episode" -> 4; else -> 0 }

    private fun find(context: Context, item: JSONObject, key: String, serverId: String): List<Copy> {
        val prefs = AppPrefs(context)
        val state = MirroredPlexState(prefs)
        val client = PlexClient(state, HttpUrlTransport())
        val urls = avatarUrls(context)
        val guid = Js.str(item.opt("plexGuid")).trim()
        val type = Js.str(item.opt("type"))
        val out = ArrayList<Copy>()
        for (server in state.enabledServers()) {
            var rk = ""; var quality = ""
            if (server.id == serverId) { rk = key; quality = qualityOf(item, type) }
            else if (guid.isNotEmpty()) {
                try {
                    val q = "/library/all?guid=${enc(guid)}" + (typeNumber(type).takeIf { it > 0 }?.let { "&type=$it" } ?: "")
                    val meta = Js.list(PlexClient.containerOf(client.pms(q, server, 6000)).opt("Metadata")).firstOrNull()
                    if (meta != null) { rk = Js.str(meta.opt("ratingKey")); quality = qualityOf(meta, type) }
                } catch (ex: Exception) { SpLog.swallowed(ex) }
            }
            if (rk.isEmpty()) continue
            out.add(Copy(server, rk, quality, avatarFor(server, urls[server.id]), infoFor(client, server, rk, type)))
        }
        return out
    }

    /** What the "Available on" menus list under a server: the file's video, audio, subtitles, container and when it was added. Empty when the server does not answer. */
    fun infoFor(client: PlexClient, server: PlexServer, rk: String, type: String): List<Pair<String, String>> {
        val meta = try { Js.list(PlexClient.containerOf(client.pms("/library/metadata/" + enc(rk), server, 6000)).opt("Metadata")).firstOrNull() } catch (_: Exception) { null } ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        try { Js.str(PlexItemMapper(server).mapItem(meta).opt("logo")).takeIf { it.startsWith("http") }?.let { logos[rk] = it } } catch (ex: Exception) { SpLog.swallowed(ex) }
        if (type == "show" || type == "season") {
            val eps = meta.optInt("leafCount"); val seasons = meta.optInt("childCount")
            if (seasons > 0 && type == "show") out.add("Seasons" to seasons.toString())
            if (eps > 0) out.add("Episodes" to eps.toString())
        } else {
            val media = Js.list(meta.opt("Media"))
            val best = media.maxByOrNull { Js.number(it.opt("height")) ?: 0.0 }
            if (best != null) {
                val streams = Js.list(Js.list(best.opt("Part")).firstOrNull()?.opt("Stream"))
                val video = streams.firstOrNull { Js.number(it.opt("streamType")) == 1.0 }
                val res = Js.str(best.opt("videoResolution")).lowercase()
                val resLabel = when { res == "4k" || res == "2160" -> "4K"; res == "sd" -> "SD"; res.isNotEmpty() && res.all { it.isDigit() } -> res + "p"; else -> res.uppercase() }
                val hdr = when {
                    Js.str(video?.opt("DOVIPresent")).let { it == "true" || it == "1" } -> "DV"
                    Js.str(video?.opt("colorTrc")) == "smpte2084" -> "HDR10"
                    Js.str(video?.opt("colorTrc")) == "arib-std-b67" -> "HLG"
                    else -> ""
                }
                val depth = (Js.number(video?.opt("bitDepth")) ?: 0.0).let { if (it > 8) it.toInt().toString() + "-bit" else "" }
                val vcodec = Js.str(best.opt("videoCodec")).uppercase()
                // every version of the file gets its own line: resolution, codec, HDR and its own bitrate
                val versions = media.sortedByDescending { Js.number(it.opt("height")) ?: 0.0 }
                versions.forEachIndexed { i, m ->
                    val r = Js.str(m.opt("videoResolution")).lowercase()
                    val rl = when { r == "4k" || r == "2160" -> "4K"; r == "sd" -> "SD"; r.isNotEmpty() && r.all { it.isDigit() } -> r + "p"; else -> r.uppercase() }
                    val vs = Js.list(Js.list(m.opt("Part")).firstOrNull()?.opt("Stream")).firstOrNull { Js.number(it.opt("streamType")) == 1.0 }
                    val h = when {
                        Js.str(vs?.opt("DOVIPresent")).let { it == "true" || it == "1" } -> "DV"
                        Js.str(vs?.opt("colorTrc")) == "smpte2084" -> "HDR10"
                        Js.str(vs?.opt("colorTrc")) == "arib-std-b67" -> "HLG"
                        else -> ""
                    }
                    val d = (Js.number(vs?.opt("bitDepth")) ?: 0.0).let { if (it > 8) it.toInt().toString() + "-bit" else "" }
                    val b = Js.number(m.opt("bitrate")) ?: 0.0
                    val mb = if (b > 0) String.format(java.util.Locale.US, "%.1f Mbps", b / 1000.0) else ""
                    out.add((if (i == 0) "Video" else "") to listOf(rl, Js.str(m.opt("videoCodec")).uppercase(), d, h, mb).filter { it.isNotEmpty() }.joinToString(" · "))
                }
                val audio = streams.filter { Js.number(it.opt("streamType")) == 2.0 }
                fun english(st: JSONObject) = Js.str(st.opt("languageCode")).lowercase().let { it == "eng" || it == "en" } || Js.str(st.opt("language")).equals("English", true) || Js.str(st.opt("languageTag")).lowercase().startsWith("en")
                val a0 = audio.firstOrNull { english(it) && (Js.str(it.opt("selected")) == "true" || Js.str(it.opt("default")) == "1") } ?: audio.firstOrNull { english(it) } ?: audio.firstOrNull { Js.str(it.opt("selected")) == "true" || Js.str(it.opt("default")) == "1" || Js.str(it.opt("default")) == "true" } ?: audio.firstOrNull()
                if (a0 != null) {
                    val t = Js.str(a0.opt("displayTitle")).ifEmpty { listOf(Js.str(a0.opt("language")), Js.str(a0.opt("codec")).uppercase()).filter { it.isNotEmpty() }.joinToString(" ") }
                    out.add("Audio" to (t + if (audio.size > 1) "  +" + (audio.size - 1) else ""))
                }
                val subs = streams.filter { Js.number(it.opt("streamType")) == 3.0 }
                val langs = subs.map { Js.str(it.opt("language")) }.filter { it.isNotEmpty() && it != "null" }.distinct().sortedBy { if (it.equals("English", true)) 0 else 1 }
                out.add("Subtitles" to if (subs.isEmpty()) "None" else (langs.take(3).joinToString(", ").ifEmpty { subs.size.toString() + " tracks" } + if (langs.size > 3) "  +" + (langs.size - 3) else ""))
                val part = Js.list(best.opt("Part")).firstOrNull()
                val bytes = Js.number(part?.opt("size")) ?: 0.0
                val br = Js.number(best.opt("bitrate")) ?: 0.0
                val file = listOf(Js.str(best.opt("container")).uppercase(), if (bytes > 0) String.format(java.util.Locale.US, "%.1f GB", bytes / 1073741824.0) else "").filter { it.isNotEmpty() }.joinToString(" · ")
                if (file.isNotEmpty()) out.add("File" to file)
                
            }
        }
        val added = Js.number(meta.opt("addedAt")) ?: 0.0
        if (added > 0) out.add("Added" to java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date((added * 1000).toLong())))
        return out
    }

    /** The menu rows of one server: its pick row, then the file facts under it (not selectable). */
    fun menuRows(items: JSONArray, acts: MutableList<String>, name: String, avatar: String, here: Boolean, info: List<Pair<String, String>>, act: String) {
        items.put(JSONObject().put("k", "row").put("label", name).put("icon", avatar).put("chev", false).put("dis", false).put("sub", false).put("cur", here).put("tick", here).put("rawIcon", true))
        acts.add(act)
        if (info.isNotEmpty()) {
            val rows = JSONArray(); info.forEach { rows.put(JSONObject().put("l", it.first).put("v", it.second)) }
            items.put(JSONObject().put("k", "info").put("dis", true).put("rows", rows)); acts.add("noop")
        }
    }

    /** "4K · HEVC · 8.2 GB" for a movie / episode, "12 episodes" for a show. */
    private fun qualityOf(meta: JSONObject, type: String): String {
        if (type == "show") { val n = meta.optInt("leafCount"); return if (n > 0) "$n episodes" else "" }
        val media = Js.list(meta.opt("Media")).ifEmpty { Js.list(meta.opt("versions")) }
        val best = media.maxByOrNull { Js.number(it.opt("height")) ?: 0.0 } ?: return ""
        val res = Js.str(best.opt("videoResolution")).lowercase().ifEmpty { Js.str(best.opt("resolution")).lowercase() }
        val label = when { res == "4k" || res == "2160" -> "4K"; res == "sd" -> "SD"; res.isNotEmpty() && res.all { it.isDigit() } -> res + "p"; else -> res.uppercase() }
        val codec = Js.str(best.opt("videoCodec")).uppercase()
        val bytes = Js.list(best.opt("Part")).firstOrNull()?.let { Js.number(it.opt("size")) } ?: 0.0
        val size = if (bytes > 0) String.format(java.util.Locale.US, "%.1f GB", bytes / 1073741824.0) else ""
        return listOf(label, codec, size).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    // ---- the round pictures ----

    private fun avatarFor(server: PlexServer, url: String?): String {
        avatars[server.id]?.let { return it }
        if (!url.isNullOrEmpty()) {
            try {
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 5000; c.readTimeout = 5000
                val bmp = c.inputStream.use { BitmapFactory.decodeStream(it) }
                if (bmp != null) { val b64 = circle(bmp); avatars[server.id] = b64; return b64 }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }
        return letterCircle(server.name)
    }

    private fun circle(src: Bitmap): String {
        val s = 72
        val sq = Bitmap.createScaledBitmap(src, s, s, true)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG); p.shader = BitmapShader(sq, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        Canvas(out).drawCircle(s / 2f, s / 2f, s / 2f, p)
        return png(out)
    }

    private fun letterCircle(name: String): String {
        val s = 72
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val hue = ((name.hashCode() and 0x7fffffff) % 360).toFloat()
        val p = Paint(Paint.ANTI_ALIAS_FLAG); p.color = Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.75f))
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER; p.textSize = s * 0.5f; p.isFakeBoldText = true
        c.drawText(name.trim().take(1).uppercase().ifEmpty { "?" }, s / 2f, s / 2f - (p.descent() + p.ascent()) / 2f, p)
        return png(out)
    }

    private fun png(b: Bitmap): String {
        val o = java.io.ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, o)
        return Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP)
    }

    /** server id -> the owner's Plex picture, from plex.tv (the account's own picture for its own servers, the friend's for shared ones); kept a day. */
    /** Who the server belongs to, as the Plex app names it beside the server ("" until plex.tv has been asked). Never fetches. */
    fun ownerName(context: Context, serverId: String): String = try {
        JSONObject(AppPrefs(context).get(AVATAR_KEY) ?: "").getJSONObject("o").optString(serverId)
    } catch (_: Exception) { "" }

    private fun avatarUrls(context: Context): Map<String, String> {
        avatarUrls?.let { if (System.currentTimeMillis() - avatarsAt < 86_400_000L) return it }
        val prefs = AppPrefs(context)
        try {
            val saved = JSONObject(prefs.get(AVATAR_KEY) ?: "")
            if (System.currentTimeMillis() - saved.optLong("t") < 86_400_000L) {
                val m = saved.getJSONObject("m"); val map = HashMap<String, String>()
                for (k in m.keys()) map[k] = m.getString(k)
                avatarUrls = map; avatarsAt = saved.optLong("t"); return map
            }
        } catch (ex: Exception) { SpLog.swallowed(ex) }
        val state = MirroredPlexState(prefs)
        val token = state.ownerToken().ifEmpty { state.sessionToken() }
        val map = HashMap<String, String>()
        val owners = JSONObject()
        if (token.isNotEmpty()) try {
            val transport = HttpUrlTransport()
            val hdrs = PlexHeaders.build(state.clientId(), token)
            fun get(url: String): Any? = try {
                transport.get(ItemService.withPlexQuery(url, token, state.clientId()), hdrs, 8000)?.trim()?.let { t -> if (t.startsWith("[")) JSONArray(t) else if (t.startsWith("{")) JSONObject(t) else null }
            } catch (_: Exception) { null }
            val me = get("https://plex.tv/api/v2/user") as? JSONObject
            // plex.tv's friends endpoint is gone (410); the XML user list still carries each friend's picture
            val friends: List<JSONObject> = try {
                val xml = transport.get(ItemService.withPlexQuery("https://plex.tv/api/users", token, state.clientId()), hdrs, 8000).orEmpty()
                Regex("<User [^>]*>").findAll(xml).map { m ->
                    val o = JSONObject()
                    Regex("(\\w+)=\"([^\"]*)\"").findAll(m.value).forEach { a -> o.put(a.groupValues[1], a.groupValues[2].replace("&amp;", "&")) }
                    o
                }.toList()
            } catch (_: Exception) { emptyList() }
            val res = (get("https://plex.tv/api/v2/resources?includeHttps=0&includeRelay=0") as? JSONArray)?.let { Js.list(it) }.orEmpty()
            for (r in res) {
                if (!Js.str(r.opt("provides")).contains("server")) continue
                val id = Js.str(Js.first(r.opt("clientIdentifier"), r.opt("machineIdentifier"), r.opt("name"))).trim()
                val owned = r.opt("owned") == true || Js.str(r.opt("owned")) == "1"
                val thumb = if (owned) Js.str(me?.opt("thumb")) else {
                    val ownerId = Js.str(r.opt("ownerId")); val title = Js.str(r.opt("sourceTitle"))
                    val f = friends.firstOrNull { ownerId.isNotEmpty() && Js.str(it.opt("id")) == ownerId }
                        ?: friends.firstOrNull { title.isNotEmpty() && (Js.str(it.opt("title")).equals(title, true) || Js.str(it.opt("username")).equals(title, true)) }
                    Js.str(f?.opt("thumb"))
                }
                if (id.isNotEmpty() && thumb.isNotEmpty()) map[id] = thumb
                val owner = if (owned) Js.str(Js.first(me?.opt("friendlyName"), me?.opt("title"), me?.opt("username"))) else Js.str(r.opt("sourceTitle"))
                if (id.isNotEmpty() && owner.isNotEmpty()) owners.put(id, owner)
            }
            prefs.put(AVATAR_KEY, JSONObject().put("t", System.currentTimeMillis()).put("m", JSONObject(map as Map<*, *>)).put("o", owners).toString())
        } catch (e: Exception) { android.util.Log.w("NativeNav", "server avatars failed: ${SpLog.msg(e)}") }
        if (map.isNotEmpty()) { avatarUrls = map; avatarsAt = System.currentTimeMillis() }
        return map
    }
}
