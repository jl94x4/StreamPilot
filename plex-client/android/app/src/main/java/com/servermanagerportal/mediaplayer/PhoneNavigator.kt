package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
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
    private class Entry(val key: String, val serverId: String?, val json: String, val inputs: PhoneTitleData.Inputs, val keys: List<List<String>>, val kinds: List<String> = emptyList()) { var scroll = 0 }

    private val stack = ArrayList<Entry>()
    private val icons = PhoneTitleIcons()
    @Volatile var enabled = false
    @Volatile private var busy = false
    @Volatile private var appContext: Context? = null

    val depth: Int get() = synchronized(stack) { stack.size }
    val active: Boolean get() = synchronized(stack) { stack.isNotEmpty() }

    /** Installed when the phone Home plugin loads: the "Native phone screens" beta setting (or the debug switch) decides at tap time. */
    fun init(context: Context) {
        appContext = context.applicationContext
        NativePhoneHomePlugin.interceptor = NativePhoneHomePlugin.Interceptor { event, rowId, key -> homeOpen(event, rowId, key) }
    }

    private fun settingOn(context: Context): Boolean =
        try { com.servermanagerportal.mediaplayer.data.NativeSettings(AppPrefs(context)).player().let { if (it.optBoolean("nativePhoneUiChosen")) it.optBoolean("nativePhoneUi") else true } } catch (_: Exception) { true }

    private fun homeOpen(event: String, rowId: String, key: String): Boolean {
        val context = appContext ?: return false
        if (event == "longPress") {
            val a = NativePhoneHomePlugin.instance?.activity ?: return false
            if (key.isEmpty() || !key.all { it.isDigit() }) return false
            a.runOnUiThread { PhoneCardMenu.show(a, key, null) }
            return true
        }
        if (PhoneSearch.handleOpen(rowId, key)) return true
        if (!(enabled || settingOn(context)) || key.isEmpty() || !key.all { it.isDigit() }) return false
        Thread {
            val ok = try { open(context, key, null) } catch (e: Exception) { android.util.Log.w("PhoneNav", "open $key failed: ${SpLog.msg(e)}"); false }
            if (!ok) android.util.Log.w("PhoneNav", "$event $rowId/$key: the title did not open")
        }.start()
        return true
    }

    private val aspects = java.util.concurrent.ConcurrentHashMap<String, Double>()

    private fun logoAspect(url: String): Double? = aspects[url] ?: try {
        val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 4000; conn.readTimeout = 4000
        conn.inputStream.use {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeStream(it, null, o)
            if (o.outWidth > 0 && o.outHeight > 0) (o.outWidth.toDouble() / o.outHeight).also { aspects[url] = it } else null
        }
    } catch (_: Exception) { null }

    private fun build(context: Context, key: String, serverId: String?, skipMore: Boolean = false): Entry? {
        val b0 = System.currentTimeMillis()
        val inputs = NativeItemExtras.phoneInputs(context, key, serverId, skipMore) ?: return null
        android.util.Log.i("PhoneNav", "inputs ${System.currentTimeMillis() - b0}ms")
        val keys = ArrayList<List<String>>()
        val data = PhoneTitleData.derive(inputs, keys)
        val dm = context.resources.displayMetrics
        val density = dm.density.toDouble()
        val logo = data.getJSONObject("urls").optString("logo")
        val aspect = if (logo.isEmpty()) null else (logoAspect(logo) ?: 4.0)
        android.util.Log.i("PhoneNav", "logo ${System.currentTimeMillis() - b0}ms")
        val profile = PhoneTitleGeometry.profile(dm.widthPixels / density, 16.0, density, aspect, inputs.settings.optString("watchedTickPosition", "bottom-left"))
        val tint = inputs.settings.optBoolean("detailsArtworkTint", true)
        // the page colour the web samples from the artwork is not ported yet: the web's default backdrop colour
        val payload = PhoneTitlePayload.build(data, profile, null, "38 41 48", tint, icons) ?: return null
        return Entry(key, serverId, payload.toString(), inputs, keys, data.optJSONArray("rails")?.let { r -> (0 until r.length()).map { r.optJSONObject(it)?.optString("kind").orEmpty() } } ?: emptyList())
    }

    private fun show(entry: Entry, replace: Boolean = false): Boolean {
        val plugin = NativePhoneDetailsPlugin.instance ?: return false
        val latch = java.util.concurrent.CountDownLatch(1)
        var drawn = false
        // the page underneath remembers where it was scrolled to; a replacement (refresh) keeps its own position
        if (!replace) synchronized(stack) { stack.lastOrNull() }?.scroll = plugin.scrollNow()
        val draw = Runnable { plugin.showNative(entry.json, if (replace) -1 else 0) { ok -> drawn = ok; latch.countDown() } }
        val activity = if (replace) null else plugin.activity
        if (activity != null) PhoneFade.run(activity, false, draw) else draw.run()
        latch.await(5, java.util.concurrent.TimeUnit.SECONDS)
        if (!drawn) return false
        synchronized(stack) { if (replace && stack.isNotEmpty()) stack.removeAt(stack.size - 1); stack.add(entry) }
        NativePhoneDetailsPlugin.interceptor = NativePhoneDetailsPlugin.Interceptor { id -> tap(id) }
        return true
    }

    // Pages for the cards on screen are built ahead, one at a time, so a tap only has to draw one.
    private class Ready(val entry: Entry, val at: Long)
    private val ready = object : LinkedHashMap<String, Ready>(32, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Ready>) = size > 40 }
    private val queue = java.util.concurrent.LinkedBlockingDeque<String>()
    @Volatile private var worker: Thread? = null

    private fun takePrefetched(key: String, serverId: String?): Entry? = synchronized(ready) {
        val r = ready[key] ?: return null
        if (System.currentTimeMillis() - r.at > 10 * 60_000L || r.entry.serverId != serverId) { ready.remove(key); null } else r.entry
    }

    /** Queue the title pages of the cards a screen shows (first ones first); already-built ones are skipped. */
    fun prefetch(keys: List<String>) {
        val context = appContext ?: return
        if (!(enabled || settingOn(context))) return
        queue.clear()
        for (k in keys) if (k.isNotEmpty() && k.all { it.isDigit() } && takePrefetched(k, null) == null) queue.add(k)
        if (worker?.isAlive == true) return
        worker = Thread {
            try {
                while (true) {
                    val k = queue.poll(2, java.util.concurrent.TimeUnit.SECONDS) ?: break
                    try {
                        val e = build(context, k, null, skipMore = true)
                        if (e != null) { NativePhoneDetailsPlugin.warmImages(e.json); synchronized(ready) { ready[k] = Ready(e, System.currentTimeMillis()) } }
                    } catch (_: Exception) { }
                    Thread.sleep(120)
                }
            } catch (_: InterruptedException) { }
        }.apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }

    /** Build the title's page and draw it on top; false when it is not a title this draws or cannot be loaded. */
    fun open(context: Context, key: String, serverId: String?, replace: Boolean = false): Boolean {
        val t0 = System.currentTimeMillis()
        // The page is drawn from the title alone; its related / extras shelves (a slow lookup) are added when they arrive.
        var entry = takePrefetched(key, serverId)
        if (entry == null) {
            // Not built ahead: the silhouette is up at once, so the tap is seen to have landed.
            val activity = if (replace) null else NativePhoneHomePlugin.instance?.activity
            val ticket = activity?.let { PhoneSkeleton.show(it, PhoneSkeleton.TITLE) }
            var built: Entry? = null
            try {
                built = build(context, key, serverId, skipMore = true)
            } finally {
                if (built == null && ticket != null) PhoneSkeleton.hide(ticket)
            }
            entry = built ?: return false
            if (ticket != null) {
                // Back was pressed while it loaded: it is not wanted any more (true: nothing else should open it either).
                val shown = show(entry, replace)
                if (!PhoneSkeleton.hide(ticket)) { if (shown) back(); return true }
                android.util.Log.i("PhoneNav", "open $key after ${System.currentTimeMillis() - t0}ms")
                if (shown) fill(context, key, serverId)
                return shown
            }
        }
        android.util.Log.i("PhoneNav", "built $key in ${System.currentTimeMillis() - t0}ms")
        android.util.Log.i("PhoneNav", "open $key" + (if (replace) " (replace)" else ""))
        val ok = show(entry, replace)
        if (ok) fill(context, key, serverId)
        return ok
    }

    /** The shelves under a title just drawn, added when their (slow) lookup answers. */
    private fun fill(context: Context, key: String, serverId: String?) {
        Thread {
            try {
                val full = build(context, key, serverId) ?: return@Thread
                if (synchronized(stack) { stack.lastOrNull()?.key } == key) show(full, replace = true)
            } catch (e: Exception) { android.util.Log.w("PhoneNav", "shelves for $key failed: ${SpLog.msg(e)}") }
        }.start()
    }

    /** Hardware / gesture Back: one page down, or off the screen at the last one. True when it was handled here. */
    fun handleBack(): Boolean {
        if (!active) return false
        manage?.let { it.onKey("close"); return true }
        back()
        return true
    }

    /** Leaving a title is at once, with no fade. */
    private fun back() = pop()

    private fun pop() {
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
                if (key.isNotEmpty() && kind == "cast") person(top, key)
                else if (key.isNotEmpty() && kind == "extras") playKey(context, key, top.serverId, null)
                else if (key.isNotEmpty() && kind != "cast") async { openFromTap(context, key, top.serverId) }
            }
            id.startsWith("ep:") -> id.substring(3).toIntOrNull()?.let { i -> top.inputs.episodes.getOrNull(i)?.optString("ratingKey")?.takeIf { it.isNotEmpty() }?.let { k -> async { openFromTap(context, k, top.serverId) } } }
            id.startsWith("chip:") -> chip(context, top, id.split(":")[1])
            id == "swipe:next" || id == "swipe:prev" -> async { swipe(context, top, id.endsWith("next")) }
            id.startsWith("sheet:menu:") && trackActs.isNotEmpty() && trackFor == top.key -> id.substring(11).toIntOrNull()?.let { i -> async { applyPick(context, top, trackActs.getOrNull(i) ?: "") } }
            id.startsWith("sheet:menu:") -> id.substring(11).toIntOrNull()?.let { i -> async { moreAct(context, top, moreActs.getOrNull(i) ?: "") } }
            id == "picker" -> async { picker(context, top) }
            id.startsWith("sheet:pick:") -> id.substring(11).takeIf { it.isNotEmpty() && it != top.key }?.let { k -> async { openFromTap(context, k, top.serverId) } }
            id == "sheet:foot:season" || id == "sheet:foot:show" -> async {
                val k = top.inputs.item.optString(if (id.endsWith("season")) "parentRatingKey" else "grandparentRatingKey").ifEmpty { if (id.endsWith("show")) top.inputs.item.optString("parentRatingKey") else "" }
                if (k.isNotEmpty()) open(context, k, top.serverId)
            }
            id.startsWith("sheet:rate:") -> id.substring(11).toIntOrNull()?.let { stars -> rate(context, top, stars) }
            id == "sheet:confirm:yes" -> async { deleteNow(context, top) }
            id == "sheet:close" -> Unit
            else -> android.util.Log.i("PhoneNav", "tap $id is not handled natively yet")
        }
        return true
    }

    private fun railKind(top: Entry, index: Int): String = top.kinds.getOrNull(index).orEmpty()

    private fun async(block: () -> Unit) = Thread { try { block() } catch (e: Exception) { android.util.Log.w("PhoneNav", "failed: ${SpLog.msg(e)}"); failToast() } }.start()

    /** A tap that could not finish (offline, server down): the web's "Something went wrong" toast, so the page never just sits there. */
    private fun failToast() {
        val context = appContext ?: return
        val t = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, AppPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
        AppToast.show(NativePhoneDetailsPlugin.instance?.activity, t.t("mediaPlayerPage.actionError", emptyMap()), true)
    }

    /** Opens a title from a tap on the page; a title that will not load says so instead of doing nothing. */
    private fun openFromTap(context: Context, key: String, serverId: String?) { if (!open(context, key, serverId)) handOver(key, serverId) }

    /** Watch Together from the More sheet: the lobby is a page route, so the native pages step aside and the page opens it. */
    private fun handOverRoute(top: Entry) {
        val plugin = NativePhoneDetailsPlugin.instance ?: return
        val activity = plugin.activity ?: return
        synchronized(stack) { stack.lastOrNull() }?.let { it.scroll = plugin.scrollNow() }
        plugin.hideNative()
        activity.runOnUiThread { if (!NativeWatchTogether.open(activity.applicationContext, top.key, top.serverId)) resume() }
    }

    private fun notYet() { AppToast.show(NativePhoneDetailsPlugin.instance?.activity, "That is not on the phone yet.", false) }

    /** A title the native page does not draw (music, collections) is opened by the web page: the native pages step aside and the page's own open runs. */
    private fun handOver(key: String, serverId: String?) {
        val plugin = NativePhoneDetailsPlugin.instance ?: return
        val activity = plugin.activity ?: return
        synchronized(stack) { stack.lastOrNull() }?.let { it.scroll = plugin.scrollNow() }
        plugin.hideNative()
        activity.runOnUiThread { PhoneContainer.open(activity, key, serverId, "", true) }
    }

    private fun play(context: Context, top: Entry, offsetMs: Long?) {
        val type = top.inputs.item.optString("type")
        val target = if (type == "show" || type == "season") (top.inputs.onDeck?.optString("ratingKey")?.takeIf { it.isNotEmpty() } ?: top.inputs.episodes.firstOrNull()?.optString("ratingKey").orEmpty()) else top.key
        if (target.isEmpty()) { android.util.Log.i("PhoneNav", "nothing to play for ${top.key}"); return }
        playKey(context, target, top.serverId, offsetMs)
    }

    /** Play a saved download (the player picks the file on this device). */
    fun playDownload(context: Context, ratingKey: String, serverId: String?) { if (ratingKey.isNotEmpty()) playKey(context, ratingKey, serverId, null) }

    /** Plays [ratingKey] from [offsetMs] (0 = start over). */
    fun playFrom(context: Context, ratingKey: String, serverId: String?, offsetMs: Long) { if (ratingKey.isNotEmpty()) playKey(context, ratingKey, serverId, offsetMs) }

    /** Plays [key] with [queue] (an album's tracks, in order) behind it: the player goes on to the next one. */
    fun playQueue(context: Context, key: String, serverId: String?, queue: List<String>) {
        val activity = NativePhoneDetailsPlugin.instance?.activity ?: PhoneContainer.activityNow() ?: return
        Thread {
            try {
                val intent = PlayerLauncher.intent(context, key, serverId, null, null, true, false, queue) ?: return@Thread
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) { android.util.Log.w("PhoneNav", "queue play failed: ${SpLog.msg(e)}") }
        }.start()
    }

    private val playNextQueue = java.util.ArrayList<String>()

    private fun playKey(context: Context, key: String, serverId: String?, offsetMs: Long?, pick: PlayerLauncher.Picks? = null) {
        val activity = NativePhoneDetailsPlugin.instance?.activity ?: return
        if (busy) return
        busy = true
        Thread {
            try {
                val intent = PlayerLauncher.intent(context, key, serverId, offsetMs, PlayPrompts.chooser(context), true, true, synchronized(playNextQueue) { if (playNextQueue.isEmpty()) null else (listOf(key) + playNextQueue.filter { it != key }).also { playNextQueue.clear() } }, pick)
                if (intent == null) { android.util.Log.i("PhoneNav", "cannot play $key natively"); return@Thread }
                activity.runOnUiThread {
                    PlayerBridge.get().setPlayerForeground(true)
                    activity.startActivity(intent)
                    PlayerLauncher.prefetchRelated(context, intent)
                    activity.overridePendingTransition(0, 0)
                }
            } catch (e: Exception) { android.util.Log.w("PhoneNav", "play $key failed: ${SpLog.msg(e)}") } finally { busy = false }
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
                    toast(top, if (on) "mediaPlayerPage.markedUnwatched" else "mediaPlayerPage.markedWatched")
                    busy = false
                    open(context, top.key, top.serverId, replace = true)
                } finally { busy = false }
            }
            "more" -> async { more(context, top) }
            "rate" -> {
                val stars = Math.max(0, Math.min(5, Math.round(Js.number(top.inputs.item.opt("userRating")).let { if (it.isNaN()) 0.0 else it } / 2).toInt()))
                val strings = com.servermanagerportal.mediaplayer.data.Strings.forLocale(context, AppPrefs(context).get(com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")
                NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "stars").put("title", top.inputs.item.optString("title")).put("stars", stars).put("clearLabel", strings.t("mediaPlayerPage.clearRating", emptyMap())).toString())
            }
            "watchlist" -> async {
                val routes = NativeItemExtras.routes(context)
                val wl = routes.handle("/api/media-player/watchlist", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("items")
                val on = (0 until (wl?.length() ?: 0)).any { Js.str(wl!!.optJSONObject(it)?.opt("ratingKey")) == top.key }
                routes.handle("/api/media-player/watchlist", "POST", "", JSONObject().put("ratingKey", top.key).put("serverId", top.serverId ?: "").put("remove", on), setOf("all"))
                android.util.Log.i("PhoneNav", "watchlist ${if (on) "off" else "on"} for ${top.key}")
                toast(top, if (on) "mediaPlayerPage.removedFromWatchlist" else "mediaPlayerPage.addedToWatchlist")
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
        toast(top, if (stars > 0) "mediaPlayerPage.ratingSaved" else "mediaPlayerPage.ratingCleared")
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
        openFromTap(context, target, top.serverId)
    }

    private fun toast(top: Entry, key: String) {
        AppToast.show(NativePhoneDetailsPlugin.instance?.activity, top.inputs.strings.t(key, emptyMap()), false)
    }

    /** The season picker (a season page, when the show has several) or the episode picker (an episode page), drawn by the sheet's "pick" kind. */
    private fun picker(context: Context, top: Entry) {
        val item = top.inputs.item
        val type = item.optString("type")
        val t = top.inputs.strings
        val env = top.inputs.env
        val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val accent = top.inputs.settings.optString("accentColor").let { if (it.matches(Regex("""\d+ \d+ \d+"""))) it else NativeTheme.spaced(NativeTheme.accent) }
        fun children(key: String) = NativeItemExtras.routes(context).handle("/api/media-player/item/" + java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20"), "GET", q, JSONObject(), setOf("all"))
            ?.optJSONArray("children")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        val spec = JSONObject().put("kind", "pick").put("accent", accent)
        val rows = org.json.JSONArray()
        if (type == "season" && item.optString("parentRatingKey").isNotEmpty()) {
            val seasons = children(item.optString("parentRatingKey")).filter { it.optString("type") == "season" && it.optString("ratingKey").isNotEmpty() && Js.number(it.opt("index")) != -1.0 && !Regex("""^all\s+episodes$""", RegexOption.IGNORE_CASE).matches(it.optString("title").trim()) }
            if (seasons.size <= 1) return
            seasons.forEach { s ->
                val leaf = Js.number(s.opt("leafCount")).let { if (it.isNaN()) 0.0 else it }
                val label = when {
                    Js.number(s.opt("index")) == 0.0 -> s.optString("title").ifEmpty { t.t("common.specials", emptyMap()) }
                    s.optString("title").isNotEmpty() -> s.optString("title")
                    s.opt("index") != null && !s.isNull("index") -> t.t("common.seasonN", mapOf("number" to s.opt("index")))
                    else -> t.t("mediaPlayerPage.seasons", emptyMap())
                }
                rows.put(JSONObject().put("id", s.optString("ratingKey")).put("art", "season").put("img", s.optString("thumb").ifEmpty { item.optString("thumb") }).put("title", label)
                    .put("date", if (leaf > 0) t.t("common.episodeCount", mapOf("count" to leaf.toLong())) else "").put("current", s.optString("ratingKey") == top.key))
            }
            spec.put("title", item.optString("showTitle").ifEmpty { t.t("mediaPlayerPage.seasons", emptyMap()) })
        } else if (type == "episode" && item.optString("parentRatingKey").isNotEmpty()) {
            children(item.optString("parentRatingKey")).filter { it.optString("type") == "episode" }.forEach { e ->
                val sp = PhoneTitleData.spoiler(top.inputs, e)
                val d = Js.number(e.opt("durationMs")).let { if (it.isNaN()) 0.0 else it }
                val v = Js.number(e.opt("viewOffsetMs")).let { if (it.isNaN()) 0.0 else it }
                val pr = if (d <= 0 || v <= 0) 0.0 else Math.min(100.0, Math.max(2.0, v / d * 100))
                rows.put(JSONObject().put("id", e.optString("ratingKey")).put("art", "episode").put("img", e.optString("thumb")).put("badge", if (e.opt("index") != null && !e.isNull("index")) "E" + Js.str(e.opt("index")) else "")
                    .put("title", e.optString("title")).put("date", if (e.optString("originallyAvailableAt").isNotEmpty()) com.servermanagerportal.mediaplayer.data.ItemChips.date(e.opt("originallyAvailableAt"), env) else "")
                    .put("summary", if (e.optString("summary").isNotEmpty() && !sp) e.optString("summary") else "").put("watched", Js.truthy(e.opt("watched"))).put("progress", if (pr > 0) pr / 100 else 0.0)
                    .put("spoiler", sp).put("current", e.optString("ratingKey") == top.key))
            }
            val foot = org.json.JSONArray()
            if (item.optString("parentRatingKey").isNotEmpty()) foot.put(JSONObject().put("id", "season").put("label",
                if (item.optString("seasonTitle").isNotEmpty()) t.t("mediaPlayerPage.goToNamed", mapOf("title" to item.optString("seasonTitle"))) else t.t("mediaPlayerPage.goToSeason", emptyMap())))
            if (item.optString("grandparentRatingKey").isNotEmpty()) foot.put(JSONObject().put("id", "show").put("label", t.t("mediaPlayerPage.goToShow", emptyMap())))
            spec.put("footer", foot).put("title", item.optString("showTitle").ifEmpty { item.optString("seasonTitle").ifEmpty { t.t("mediaPlayerPage.episodes", emptyMap()) } })
        } else return
        spec.put("rows", rows)
        NativePhoneDetailsPlugin.instance?.sheetNative(spec.toString())
    }

    @Volatile private var moreActs: List<String> = emptyList()

    /** The More chip: the TV page's menu rows (same conditions as the web's PlayerItemMenu) in the phone sheet; the Rate stars live on their own chip. */
    private fun more(context: Context, top: Entry) {
        trackActs = emptyList()
        val item = top.inputs.item
        val prefs = AppPrefs(context)
        val admin = try { NativeItemExtras.routes(context).handle("/api/media-player/me", "GET", "", JSONObject(), setOf("all"))?.optBoolean("isAdmin", true) ?: true } catch (_: Exception) { true }
        val input = JSONObject().put("type", item.optString("type")).put("canPlay", Js.truthy(item.opt("canPlay"))).put("resumeOffered", top.inputs.offerResume).put("watchlisted", Js.truthy(item.opt("watchlisted"))).put("watchTogether", true)
        val extras = JSONObject().put("itemJson", item).put("title", item.optString("title")).put("hasAudio", (top.inputs.audio != null))
        val built = NativeTitleMenu.build(top.inputs.strings, extras, input, admin, com.servermanagerportal.mediaplayer.data.NativeSettings(prefs).player().optBoolean("allowMenuDelete", true), com.servermanagerportal.mediaplayer.data.NativeSettings(prefs).player().optJSONArray("spoilerShows"))
        val rows = org.json.JSONArray()
        val acts = ArrayList<String>()
        for (i in 0 until built.json.getJSONArray("items").length()) {
            val r = built.json.getJSONArray("items").getJSONObject(i)
            if (r.optString("k") == "stars") continue
            rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", r.optString("label")).put("icon", r.optString("icon")).put("chevron", r.optBoolean("chev")).put("disabled", false))
            acts.add(built.acts[i])
        }
        if (item.optString("type") in setOf("movie", "episode") && Js.truthy(item.opt("canPlay"))) {
            val have = PhoneDownloader.saved(context, top.key)
            val label = if (have == null) "Download" else if (have.optString("status") == "complete") "Remove download" else if (have.optString("status") == "error") "Retry download" else "Downloading…"
            rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", label).put("icon", NativeTitleMenu.icon("download")).put("chevron", false).put("disabled", have != null && have.optString("status") in setOf("downloading", "queued")))
            acts.add("download")
        }
        if (SptvSyncNet.pairedTv(context) != null && top.key.all { it.isDigit() }) {
            rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", "Show on TV").put("icon", "").put("chevron", false)); acts.add("tv-show")
            if (item.optString("type") in setOf("movie", "episode") && Js.truthy(item.opt("canPlay"))) { rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", "Play on TV").put("icon", "").put("chevron", false)); acts.add("tv-play") }
        }
        if (item.optString("type") == "season") { rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", "Download season").put("icon", NativeTitleMenu.icon("download")).put("chevron", false)); acts.add("download-season") }
        moreActs = acts
        NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "menu").put("title", item.optString("title")).put("rows", rows).toString())
    }

    private fun moreAct(context: Context, top: Entry, act: String) {
        when {
            act == "tv-show" || act == "tv-play" -> NativePhoneDetailsPlugin.instance?.activity?.let { PhoneRemote.sendTitle(it, top.key, top.serverId, act == "tv-play") }
            act == "play" -> play(context, top, null)
            act == "start-over" -> play(context, top, 0L)
            act == "cw-add" -> Thread {
                val done = try { NativeItemExtras.routes(context).handle("/api/media-player/progress/${top.key}", "POST", top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "", JSONObject(), setOf("all")) }
                    catch (e: Exception) { android.util.Log.w("PhoneNav", "add to continue watching failed: ${SpLog.msg(e)}"); null }
                if (done != null) NativeBoot.playbackStopped(done.optString("ratingKey"), done.optLong("timeMs"), done.optLong("durationMs"), false, top.serverId.orEmpty())
                NativePhoneDetailsPlugin.instance?.activity?.let { a -> a.runOnUiThread { AppToast.show(a, top.inputs.strings.t(if (done != null) "mediaPlayerPage.addedToContinueWatching" else "mediaPlayerPage.actionError"), done == null) } }
            }.start()
            act == "watchlist" -> chip(context, top, "watchlist")
            act == "watched:1" || act == "watched:0" -> {
                val want = act.endsWith("1")
                if (Js.truthy(top.inputs.item.opt("watched")) != want) chip(context, top, "watched")
            }
            act.startsWith("open:") -> open(context, act.removePrefix("open:"), top.serverId)
            act == "play-next" -> synchronized(playNextQueue) { playNextQueue.remove(top.key); playNextQueue.add(0, top.key); android.util.Log.i("PhoneNav", "queued ${top.key} to play next"); toast(top, "mediaPlayerPage.playNext") }
            act == "watch-together" -> handOverRoute(top)
            act == "download" -> {
                val have = PhoneDownloader.saved(context, top.key)
                val act2 = NativePhoneDetailsPlugin.instance?.activity
                if (have != null && have.optString("status") == "complete") { PhoneDownloader.remove(context, top.key); act2?.runOnUiThread { AppToast.show(act2, "Download removed", false) } }
                else if (have == null) act2?.let { PhoneCardMenu.chooseQuality(it, top.key, top.serverId) }
                else PhoneDownloader.start(context, top.key, top.serverId, have.optString("id")) { m -> act2?.runOnUiThread { AppToast.show(act2, m, false) } }
            }
            act == "download-season" -> { val act2 = NativePhoneDetailsPlugin.instance?.activity; act2?.let { PhoneCardMenu.chooseQuality(it, top.key, top.serverId, season = true) } }
            act == "play-version" || act == "audio" || act == "subtitles" -> trackSheet(context, top, act)
            act == "details" -> details(top)
            act == "file-info" -> fileInfo(context, top)
            act == "season-watched" -> seasonWatched(context, top)
            act == "collection" -> collections(context, top)
            act == "manage" -> manageSheet(context, top)
            act == "analyze" -> analyze(context, top)
            act == "delete" -> deleteSheet(top)
            act.startsWith("manage-") -> manageDialog(context, top, act.removePrefix("manage-"))
            act.startsWith("coll:") -> addToCollection(context, top, act.removePrefix("coll:"))
            act == "collnew" -> createCollection(context, top)
            act == "main" -> more(context, top)
            act.startsWith("spoiler:") -> spoilerToggle(context, top, act.removePrefix("spoiler:"))
            act == "refresh" -> refresh(context, top)
            else -> android.util.Log.i("PhoneNav", "menu row '$act' is not native yet")
        }
    }

    /** A cast card: the person page opens over the title page (which is only hidden, and shown again by [resume]). */
    private fun person(top: Entry, id: String) {
        val cast = top.inputs.item.optJSONArray("cast")
        val c = (0 until (cast?.length() ?: 0)).mapNotNull { cast!!.optJSONObject(it) }.firstOrNull { Js.str(if (it.has("id") && !it.isNull("id")) it.opt("id") else it.opt("name")) == id }
        val plugin = NativePhoneDetailsPlugin.instance ?: return
        val activity = plugin.activity ?: return
        top.scroll = plugin.scrollNow()
        plugin.hideNative()
        activity.runOnUiThread { PhonePerson.open(activity, id, c?.optString("name").orEmpty(), c?.optString("thumb").orEmpty()) }
    }

    /** Shows the title page on top of the stack again (the person page closed). */
    fun resume() {
        val top = synchronized(stack) { stack.lastOrNull() } ?: return
        NativePhoneDetailsPlugin.instance?.showNative(top.json, top.scroll) { }
    }

    /** Hide / show spoilers for a show: the player setting list the web keeps, then the page is built again. */
    private fun spoilerToggle(context: Context, top: Entry, show: String) = async {
        val store = com.servermanagerportal.mediaplayer.data.PlayerSettingsStore(AppPrefs(context), com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
        val cur = store.read().optJSONArray("spoilerShows") ?: org.json.JSONArray()
        val list = (0 until cur.length()).map { Js.str(cur.opt(it)) }.toMutableList()
        if (!list.remove(show)) list.add(show)
        store.update(JSONObject().put("spoilerShows", org.json.JSONArray(list)))
        android.util.Log.i("PhoneNav", "spoilers for $show ${if (list.contains(show)) "hidden" else "shown"}")
        open(context, top.key, top.serverId, replace = true)
    }

    /** Pull to refresh: the title page on top is read again (Plex is not asked to rescan anything). */
    fun reload(context: Context) {
        val top = synchronized(stack) { stack.lastOrNull() }
        if (top == null) { PhonePullRefresh.done(); return }
        async { try { open(context, top.key, top.serverId, replace = true) } finally { PhonePullRefresh.done() } }
    }

    /** Refresh Metadata: Plex rescans the title, then the page is built again. */
    private fun refresh(context: Context, top: Entry) = async {
        NativeItemExtras.routes(context).handle("/api/media-player/item/" + java.net.URLEncoder.encode(top.key, "UTF-8").replace("+", "%20") + "/refresh", "POST", "", JSONObject().put("serverId", top.serverId ?: ""), setOf("all"))
        android.util.Log.i("PhoneNav", "refreshed ${top.key}")
        Thread.sleep(2500)
        open(context, top.key, top.serverId, replace = true)
    }

    @Volatile private var trackActs: List<String> = emptyList()
    @Volatile private var trackFor = ""

    /** More details: tagline and the full description in a box with Close (the web's dialog). */
    private fun details(top: Entry) {
        val item = top.inputs.item
        val t = top.inputs.strings
        val tag = item.optString("tagline").takeIf { it != "null" }.orEmpty().trim()
        val sum = item.optString("summary").takeIf { it != "null" }.orEmpty().trim().ifEmpty { t.t("mediaPlayerPage.noDescription", emptyMap()) }
        NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "confirm").put("title", item.optString("title")).put("body", if (tag.isNotEmpty()) tag + "\n\n" + sum else sum)
            .put("cancelLabel", t.t("common.close", emptyMap())).put("confirmLabel", "").toString())
    }

    /** Play version / Select audio / Select subtitles: a list from the play route's own answer; a pick plays (version) or saves the track choice like the web. */
    private fun trackSheet(context: Context, top: Entry, kind: String) {
        val t = top.inputs.strings
        val prefs = AppPrefs(context)
        val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val play = NativeItemExtras.routes(context).handle("/api/media-player/play/" + top.key, "GET", q, JSONObject(), setOf("all")) ?: return
        val item = top.inputs.item
        val memory = com.servermanagerportal.mediaplayer.data.PlayerMemory(prefs, com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
        val show = item.optString("grandparentRatingKey").takeIf { it != "null" }.orEmpty().ifEmpty { item.optString("parentRatingKey").takeIf { it != "null" }.orEmpty() }
        val resolved = memory.resolve(memory.readAvChoice(show, top.key), com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("audioTracks")), com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("subtitles")))
        val rows = org.json.JSONArray(); val acts = ArrayList<String>()
        fun row(label: String, act: String, cur: Boolean = false) { rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", label).put("icon", "").put("current", cur)); acts.add(act) }
        when (kind) {
            "play-version" -> { val v = play.optJSONArray("versions") ?: org.json.JSONArray(); for (i in 0 until v.length()) row(v.optJSONObject(i)?.optString("label").orEmpty().ifEmpty { "Version ${i + 1}" }, "v:$i") }
            "audio" -> { val cur = resolved["audioStreamId"] ?: play.optString("audioStreamId"); val a = play.optJSONArray("audioTracks") ?: org.json.JSONArray(); for (i in 0 until a.length()) { val id = a.getJSONObject(i).optString("id"); row(a.getJSONObject(i).optString("label"), "a:$id", id == cur) } }
            else -> { val cur = resolved["subtitleStreamId"] ?: play.optString("subtitleStreamId").ifEmpty { "0" }; row(t.t("mediaPlayerPage.subtitlesOff", emptyMap()), "s:0", cur == "0")
                val a = play.optJSONArray("subtitles") ?: org.json.JSONArray(); for (i in 0 until a.length()) { val id = a.getJSONObject(i).optString("id"); row(a.getJSONObject(i).optString("label"), "s:$id", id == cur) } }
        }
        trackActs = acts
        trackFor = top.key
        NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "menu").put("title", item.optString("title")).put("subtitle", t.t(if (kind == "audio") "mediaPlayerPage.selectAudio" else if (kind == "subtitles") "mediaPlayerPage.selectSubtitles" else "mediaPlayerPage.playVersion", emptyMap())).put("rows", rows).toString())
    }

    private fun serverQ(top: Entry) = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""

    /** File Info: the TV page's text blocks (summary, release date, server, file / size / video / audio / subtitle lines) in a scrolling card. */
    private fun fileInfo(context: Context, top: Entry) {
        val t = top.inputs.strings
        val blocks = NativeNavigator.fileInfoBlocks(context, top.inputs.item, top.serverId, t)
        val body = blocks.joinToString("\n\n") { (cap, text) -> if (cap.isEmpty()) text else cap + "\n" + text }
        NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "confirm").put("title", top.inputs.item.optString("title")).put("body", body)
            .put("cancelLabel", t.t("common.close", emptyMap())).put("confirmLabel", "").toString())
    }

    /** "Mark season watched" on an episode page: every episode of its season, then the page is built again. */
    private fun seasonWatched(context: Context, top: Entry) = async {
        val season = top.inputs.item.optString("parentRatingKey")
        if (season.isEmpty() || season == "null") return@async
        val routes = NativeItemExtras.routes(context)
        val kids = routes.handle("/api/media-player/item/$season", "GET", serverQ(top), JSONObject(), setOf("all"))?.optJSONArray("children") ?: return@async
        for (i in 0 until kids.length()) {
            val k = Js.str(kids.optJSONObject(i)?.opt("ratingKey"))
            if (k.isNotEmpty()) routes.handle("/api/media-player/scrobble/$k", "POST", serverQ(top), JSONObject(), setOf("all"))
        }
        android.util.Log.i("PhoneNav", "season $season watched (${kids.length()} episodes)")
        open(context, top.key, top.serverId, replace = true)
    }

    /** Add to collection: the library's collections (tick on those that hold the title) and Create. */
    private fun collections(context: Context, top: Entry) {
        trackActs = emptyList()
        val t = top.inputs.strings
        val q = "ratingKey=" + java.net.URLEncoder.encode(top.key, "UTF-8") + (top.serverId?.let { "&serverId=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
        val targets = NativeItemExtras.routes(context).handle("/api/media-player/collection-targets", "GET", q, JSONObject(), setOf("all"))?.optJSONArray("items") ?: org.json.JSONArray()
        val rows = org.json.JSONArray(); val acts = ArrayList<String>()
        fun row(label: String, act: String, icon: String, cur: Boolean = false) { rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", label).put("icon", if (icon.isEmpty()) "" else NativeTitleMenu.icon(icon)).put("current", cur)); acts.add(act) }
        row(t.t("mediaPlayerPage.back", emptyMap()), "main", "chevron-left")
        for (i in 0 until targets.length()) { val c = targets.optJSONObject(i) ?: continue; row(c.optString("title"), if (c.optBoolean("hasItem")) "noop" else "coll:" + c.optString("ratingKey"), "", c.optBoolean("hasItem")) }
        row(t.t("mediaPlayerPage.createCollection", emptyMap()), "collnew", "folder-plus")
        moreActs = acts
        NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "menu").put("title", top.inputs.item.optString("title")).put("rows", rows).toString())
    }

    private fun addToCollection(context: Context, top: Entry, collection: String) = async {
        NativeItemExtras.routes(context).handle("/api/media-player/collections/$collection/items", "POST", "", JSONObject().put("ratingKey", top.key).put("serverId", top.serverId ?: ""), setOf("all"))
        android.util.Log.i("PhoneNav", "added ${top.key} to collection $collection")
    }

    /** Create: asks for a name (Android's text box and keyboard), then makes the collection holding this title. */
    private fun createCollection(context: Context, top: Entry) {
        val activity = NativePhoneDetailsPlugin.instance?.activity ?: return
        val t = top.inputs.strings
        activity.runOnUiThread {
            val input = android.widget.EditText(activity)
            input.setSingleLine(true)
            input.hint = t.t("mediaPlayerPage.collectionName", emptyMap())
            input.setTextColor(android.graphics.Color.WHITE)
            input.setHintTextColor(android.graphics.Color.argb(120, 255, 255, 255))
            val box = android.widget.FrameLayout(activity)
            val pad = (24 * activity.resources.displayMetrics.density).toInt()
            box.setPadding(pad, pad / 2, pad, 0)
            box.addView(input)
            val dlg = android.app.AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(t.t("mediaPlayerPage.createCollection", emptyMap()))
                .setView(box)
                .setPositiveButton(t.t("mediaPlayerPage.createCollection", emptyMap())) { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isNotEmpty()) async {
                        NativeItemExtras.routes(context).handle("/api/media-player/collections", "POST", "", JSONObject().put("title", name).put("ratingKey", top.key).put("serverId", top.serverId ?: ""), setOf("all"))
                        android.util.Log.i("PhoneNav", "created collection $name with ${top.key}")
                    }
                }
                .setNegativeButton(t.t("common.cancel", emptyMap()), null)
                .create()
            dlg.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF2A2D33.toInt()))
            dlg.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            dlg.show()
            input.requestFocus()
        }
    }

    /** Manage: the web's sub-list. Refresh and Analyze run here; the edit / artwork / match / history dialogs are not drawn for touch yet. */
    private fun manageSheet(context: Context, top: Entry) {
        trackActs = emptyList()
        val t = top.inputs.strings
        val type = top.inputs.item.optString("type")
        val rows = org.json.JSONArray(); val acts = ArrayList<String>()
        fun row(label: String, act: String, icon: String) { rows.put(JSONObject().put("k", "row").put("id", acts.size).put("label", label).put("icon", NativeTitleMenu.icon(icon))); acts.add(act) }
        row(t.t("mediaPlayerPage.back", emptyMap()), "main", "chevron-left")
        row(t.t("mediaPlayerPage.manageEditMetadata", emptyMap()), "manage-edit", "pencil")
        row(t.t("mediaPlayerPage.manageChangeArtwork", emptyMap()), "manage-artwork", "image")
        if (type == "movie" || type == "show") row(t.t("mediaPlayerPage.manageFixMatch", emptyMap()), "manage-match", "link-2")
        row(t.t("mediaPlayerPage.refreshMetadata", emptyMap()), "refresh", "refresh-cw")
        row(t.t("mediaPlayerPage.manageAnalyze", emptyMap()), "analyze", "activity")
        row(t.t("mediaPlayerPage.managePlayHistory", emptyMap()), "manage-history", "history")
        moreActs = acts
        NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "menu").put("title", top.inputs.item.optString("title")).put("rows", rows).toString())
    }

    private fun analyze(context: Context, top: Entry) = async {
        NativeItemExtras.routes(context).handle("/api/media-player/item/" + top.key + "/manage/analyze", "POST", "", JSONObject().put("serverId", top.serverId ?: ""), setOf("all"))
        android.util.Log.i("PhoneNav", "analyze started for ${top.key}")
    }

    private fun applyPick(context: Context, top: Entry, k: String) {
        trackActs = emptyList()
        if (k.startsWith("v:")) { playKey(context, top.key, top.serverId, null, PlayerLauncher.Picks(k.removePrefix("v:").toIntOrNull(), null, null)); return }
        val prefs = AppPrefs(context)
        val q = top.serverId?.let { "server=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: ""
        val play = NativeItemExtras.routes(context).handle("/api/media-player/play/" + top.key, "GET", q, JSONObject(), setOf("all")) ?: return
        val item = top.inputs.item
        val show = item.optString("grandparentRatingKey").takeIf { it != "null" }.orEmpty().ifEmpty { item.optString("parentRatingKey").takeIf { it != "null" }.orEmpty() }
        val memory = com.servermanagerportal.mediaplayer.data.PlayerMemory(prefs, com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
        val aT = com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("audioTracks"))
        val sT = com.servermanagerportal.mediaplayer.data.PlayerMemory.tracks(play.optJSONArray("subtitles"))
        val resolved = memory.resolve(memory.readAvChoice(show, top.key), aT, sT)
        val audio = if (k.startsWith("a:")) k.removePrefix("a:") else resolved["audioStreamId"] ?: play.optString("audioStreamId")
        val sub = if (k.startsWith("s:")) k.removePrefix("s:") else resolved["subtitleStreamId"] ?: play.optString("subtitleStreamId").let { if (it.isEmpty() || it == "null") "0" else it }
        memory.writeAvChoiceFromTracks(show, top.key, audio, sub, aT, sT)
        android.util.Log.i("PhoneNav", "tracks for ${top.key}: audio=$audio sub=$sub")
        open(context, top.key, top.serverId, replace = true)
    }

    /** Delete: the web's question in the confirm card (Cancel / Delete). */
    private fun deleteSheet(top: Entry) {
        val t = top.inputs.strings
        val title = top.inputs.item.optString("title")
        NativePhoneDetailsPlugin.instance?.sheetNative(JSONObject().put("kind", "confirm").put("title", t.t("mediaPlayerPage.delete", emptyMap())).put("body", t.t("mediaPlayerPage.deleteConfirm", mapOf("title" to title)))
            .put("cancelLabel", t.t("common.cancel", emptyMap())).put("confirmLabel", t.t("common.delete", emptyMap())).toString())
    }

    private fun deleteNow(context: Context, top: Entry) {
        val t = top.inputs.strings
        val title = top.inputs.item.optString("title")
        try {
            NativeItemExtras.routes(context).handle("/api/media-player/item/" + java.net.URLEncoder.encode(top.key, "UTF-8").replace("+", "%20"), "DELETE", serverQ(top), JSONObject(), setOf("all"))
            android.util.Log.i("PhoneNav", "deleted ${top.key}")
            AppToast.show(NativePhoneDetailsPlugin.instance?.activity, t.t("mediaPlayerPage.deletedTitle", mapOf("title" to title)), false)
            NativePhoneDetailsPlugin.instance?.activity?.runOnUiThread { back() }
        } catch (e: Exception) {
            android.util.Log.w("PhoneNav", "delete failed: ${SpLog.msg(e)}")
            AppToast.show(NativePhoneDetailsPlugin.instance?.activity, t.t("mediaPlayerPage.actionError", emptyMap()), true)
        }
    }

    /** Edit metadata / Change artwork / Fix match / Play history: the same Manage dialogs the TV page uses; a change rebuilds this page when they close. */
    @Volatile private var manage: NativeManage? = null

    private fun manageDialog(context: Context, top: Entry, view: String) {
        val item = top.inputs.item
        val m = NativeManage(context, view, top.key, top.serverId, item, item.optString("title"), "") { changed ->
            manage = null
            NativeHomePlugin.interceptor = null
            if (changed) async { Thread.sleep(if (view == "match") 2500 else 300); open(context, top.key, top.serverId, replace = true) }
        }
        manage = m
        // the dialog is the TV one: its taps come back as "manageKey" on the home plugin
        NativeHomePlugin.interceptor = NativeHomePlugin.Interceptor { event, _, key -> if (event == "manageKey") { manage?.onKey(key); true } else false }
        m.open()
    }
}
