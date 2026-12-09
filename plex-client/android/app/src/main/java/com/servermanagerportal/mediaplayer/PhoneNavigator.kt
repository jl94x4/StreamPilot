package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.CapacitorPrefs
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.PhoneTitleData
import com.servermanagerportal.mediaplayer.data.PhoneTitleGeometry
import com.servermanagerportal.mediaplayer.data.PhoneTitlePayload
import org.json.JSONObject

/**
 * Native navigation on phones: a title opened from the phone Home or Library grid is drawn here, from Kotlin's own loads
 * (`PhoneTitleData`, `PhoneTitleGeometry`, `PhoneTitleIcons`, `PhoneTitlePayload`) with no web page involved, and its taps (back, play, rails,
 * episodes, chips) are handled here too. Titles it cannot draw (music, collections, poster-mode pages) go to the web page as before.
 * Flag: `PlexClient.phoneNavEnable({on:true})` (debug) for now.
 */
object PhoneNavigator {
    private class Entry(val key: String, val serverId: String?, val json: String, val inputs: PhoneTitleData.Inputs, val keys: List<List<String>>) { var scroll = 0 }

    private val stack = ArrayList<Entry>()
    private val icons = PhoneTitleIcons()
    @Volatile var enabled = false
    @Volatile private var busy = false
    @Volatile private var appContext: Context? = null

    val active: Boolean get() = synchronized(stack) { stack.isNotEmpty() }

    fun enable(context: Context, on: Boolean) {
        appContext = context.applicationContext
        enabled = on
        NativePhoneHomePlugin.interceptor = if (on) NativePhoneHomePlugin.Interceptor { event, rowId, key -> homeOpen(event, rowId, key) } else null
    }

    private fun homeOpen(event: String, rowId: String, key: String): Boolean {
        val context = appContext ?: return false
        if (!enabled || key.isEmpty() || !key.all { it.isDigit() }) return false
        Thread {
            val ok = try { open(context, key, null) } catch (e: Exception) { android.util.Log.w("PhoneNav", "open $key failed: ${e.message}"); false }
            if (!ok) NativePhoneHomePlugin.instance?.emitRaw(event, rowId, key)
        }.start()
        return true
    }

    private fun logoAspect(url: String): Double? = try {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 4000; conn.readTimeout = 4000
        conn.inputStream.use {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeStream(it, null, o)
            if (o.outWidth > 0 && o.outHeight > 0) o.outWidth.toDouble() / o.outHeight else null
        }
    } catch (_: Exception) { null }

    private fun build(context: Context, key: String, serverId: String?): Entry? {
        val inputs = NativeItemExtras.phoneInputs(context, key, serverId) ?: return null
        val keys = ArrayList<List<String>>()
        val data = PhoneTitleData.derive(inputs, keys)
        val dm = context.resources.displayMetrics
        val density = dm.density.toDouble()
        val logo = data.getJSONObject("urls").optString("logo")
        val aspect = if (logo.isEmpty()) null else (logoAspect(logo) ?: 4.0)
        val profile = PhoneTitleGeometry.profile(dm.widthPixels / density, 16.0, density, aspect, inputs.settings.optString("watchedTickPosition", "bottom-left"))
        val tint = inputs.settings.optBoolean("detailsArtworkTint", true)
        // the page colour the web samples from the artwork is not ported yet: the web's default backdrop colour
        val payload = PhoneTitlePayload.build(data, profile, null, "38 41 48", tint, icons) ?: return null
        return Entry(key, serverId, payload.toString(), inputs, keys)
    }

    private fun show(entry: Entry, replace: Boolean = false): Boolean {
        val plugin = NativePhoneDetailsPlugin.instance ?: return false
        val latch = java.util.concurrent.CountDownLatch(1)
        var drawn = false
        // the page underneath remembers where it was scrolled to; a replacement (refresh) keeps its own position
        if (!replace) synchronized(stack) { stack.lastOrNull() }?.scroll = plugin.scrollNow()
        plugin.showNative(entry.json, if (replace) -1 else 0) { ok -> drawn = ok; latch.countDown() }
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        if (!drawn) return false
        synchronized(stack) { if (replace && stack.isNotEmpty()) stack.removeAt(stack.size - 1); stack.add(entry) }
        NativePhoneDetailsPlugin.interceptor = NativePhoneDetailsPlugin.Interceptor { id -> tap(id) }
        return true
    }

    /** Build the title's page and draw it on top; false when it is not a title this draws or cannot be loaded. */
    fun open(context: Context, key: String, serverId: String?, replace: Boolean = false): Boolean {
        val entry = build(context, key, serverId) ?: return false
        return show(entry, replace)
    }

    /** Hardware / gesture Back: one page down, or off the screen at the last one. True when it was handled here. */
    fun handleBack(): Boolean {
        if (!active) return false
        back()
        return true
    }

    private fun back() {
        val top: Entry?
        synchronized(stack) {
            if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
            top = stack.lastOrNull()
        }
        val plugin = NativePhoneDetailsPlugin.instance ?: return
        if (top != null) plugin.showNative(top.json, top.scroll) { }
        else { NativePhoneDetailsPlugin.interceptor = null; plugin.hideNative() }
    }

    private fun tap(id: String): Boolean {
        val context = appContext ?: return false
        val top = synchronized(stack) { stack.lastOrNull() } ?: return false
        when {
            id == "back" -> back()
            id == "play" -> play(context, top, null)
            id == "startover" -> play(context, top, 0L)
            id.startsWith("item:") -> id.split(":").let { p ->
                val key = top.keys.getOrNull(p[1].toInt())?.getOrNull(p[2].toInt()).orEmpty()
                val kind = railKind(top, p[1].toInt())
                if (key.isNotEmpty() && kind == "extras") playKey(context, key, top.serverId, null)
                else if (key.isNotEmpty() && kind != "cast") async { open(context, key, top.serverId) }
            }
            id.startsWith("ep:") -> id.substring(3).toIntOrNull()?.let { i -> top.inputs.episodes.getOrNull(i)?.optString("ratingKey")?.takeIf { it.isNotEmpty() }?.let { k -> async { open(context, k, top.serverId) } } }
            id.startsWith("chip:") -> chip(context, top, id.split(":")[1])
            id == "swipe:next" || id == "swipe:prev" -> async { swipe(context, top, id.endsWith("next")) }
            id.startsWith("sheet:rate:") -> id.substring(11).toIntOrNull()?.let { stars -> rate(context, top, stars) }
            id == "sheet:close" -> Unit
            else -> android.util.Log.i("PhoneNav", "tap $id is not handled natively yet")
        }
        return true
    }

    private fun railKind(top: Entry, index: Int): String = try {
        JSONObject(top.json).getJSONArray("blocks").let { b ->
            var n = -1; var kind = ""
            for (i in 0 until b.length()) { val o = b.getJSONObject(i); if (o.optString("k") == "rail") { n += 1; if (n == index) kind = o.optString("kind") } }
            kind
        }
    } catch (_: Exception) { "" }

    private fun async(block: () -> Unit) = Thread { try { block() } catch (e: Exception) { android.util.Log.w("PhoneNav", "failed: ${e.message}") } }.start()

    private fun play(context: Context, top: Entry, offsetMs: Long?) {
        val type = top.inputs.item.optString("type")
        val target = if (type == "show" || type == "season") (top.inputs.onDeck?.optString("ratingKey")?.takeIf { it.isNotEmpty() } ?: top.inputs.episodes.firstOrNull()?.optString("ratingKey").orEmpty()) else top.key
        if (target.isEmpty()) { android.util.Log.i("PhoneNav", "nothing to play for ${top.key}"); return }
        playKey(context, target, top.serverId, offsetMs)
    }

    private fun playKey(context: Context, key: String, serverId: String?, offsetMs: Long?) {
        val activity = NativePhoneDetailsPlugin.instance?.activity ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val intent = PlayerLauncher.intent(context, key, serverId, offsetMs, null, true, false, null, null)
                if (intent == null) { android.util.Log.i("PhoneNav", "cannot play $key natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) { android.util.Log.w("PhoneNav", "play $key failed: ${e.message}") } finally { busy = false }
        }.start()
    }

    /** Trailer plays the first trailer; Watched toggles through the same Kotlin write route the TV page uses, then the page is built again. */
    private fun chip(context: Context, top: Entry, kind: String) {
        when (kind) {
            "trailer" -> top.inputs.extras.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.firstOrNull() }?.optString("ratingKey")?.takeIf { it.isNotEmpty() }?.let { playKey(context, it, top.serverId, null) }
            "watched" -> async {
                if (busy) return@async
                busy = true
                try {
                    val routes = NativeItemExtras.routes(context)
                    val on = Js.truthy(top.inputs.item.opt("watched"))
                    val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
                    routes.handle("/api/media-player/" + (if (on) "unscrobble" else "scrobble") + "/" + top.key, "POST", q, JSONObject(), setOf("all"))
                    busy = false
                    open(context, top.key, top.serverId, replace = true)
                } finally { busy = false }
            }
            "rate" -> {
                val stars = Math.max(0, Math.min(5, Math.round(Js.number(top.inputs.item.opt("userRating")).let { if (it.isNaN()) 0.0 else it } / 2).toInt()))
                val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, CapacitorPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "stars").put("title", top.inputs.item.optString("title")).put("stars", stars).put("clearLabel", strings.t("mediaPlayerPage.clearRating", emptyMap())).toString())
            }
            "watchlist" -> async {
                val routes = NativeItemExtras.routes(context)
                val wl = routes.handle("/api/media-player/watchlist", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("items")
                val on = (0 until (wl?.length() ?: 0)).any { Js.str(wl!!.optJSONObject(it)?.opt("ratingKey")) == top.key }
                routes.handle("/api/media-player/watchlist", "POST", "", JSONObject().put("ratingKey", top.key).put("serverId", top.serverId ?: "").put("remove", on), setOf("all"))
                android.util.Log.i("PhoneNav", "watchlist ${if (on) "off" else "on"} for ${top.key}")
            }
            else -> android.util.Log.i("PhoneNav", "chip $kind is not handled natively yet")
        }
    }

    /** Stars (1-5, 0 clears) go to the rate route as 0-10, like the web page; the page keeps its rating for the next sheet. */
    private fun rate(context: Context, top: Entry, stars: Int) = async {
        val server = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        NativeItemExtras.routes(context).handle("/api/media-player/item/" + java.net.URLEncoder.encode(top.key, "UTF-8").replace("+", "%20") + "/rate", "POST", server, JSONObject().put("rating", stars * 2), setOf("all"))
        top.inputs.item.put("userRating", stars * 2)
        android.util.Log.i("PhoneNav", "rated ${top.key} $stars")
    }

    /** An episode page's swipe steps through the season's episodes (the web page's neighbours): left = next, right = previous. */
    private fun swipe(context: Context, top: Entry, next: Boolean) {
        val item = top.inputs.item
        if (item.optString("type") != "episode" || item.optString("parentRatingKey").isEmpty()) return
        val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val kids = NativeItemExtras.routes(context).handle("/api/media-player/item/" + item.optString("parentRatingKey"), "GET", q, JSONObject(), setOf("all"))?.optJSONArray("children") ?: return
        val eps = (0 until kids.length()).mapNotNull { kids.optJSONObject(it) }.filter { it.optString("type") == "episode" }
        val at = eps.indexOfFirst { it.optString("ratingKey") == top.key }
        val target = eps.getOrNull(if (next) at + 1 else at - 1)?.optString("ratingKey")?.takeIf { it.isNotEmpty() && at >= 0 } ?: return
        open(context, target, top.serverId)
    }
}
