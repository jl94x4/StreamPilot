package com.servermanagerportal.mediaplayer

import android.content.Context
import android.content.Intent
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.PlayerMemory
import com.servermanagerportal.mediaplayer.data.PlayerSessionPayload
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Starts playback of a title with no page involved: the Kotlin `/play` route picks the stream and the tracks, `PlayerSessionPayload`
 * builds the session, the neighbours come from the Kotlin `/neighbors` route, and the intent is the one the plugin's `open` makes.
 * Gaps against the page's launch (it does the rest of `MediaPlayerVideo`): no Up Next hand-over when the player closes (the player
 * ends instead), no related strip, no cast, no logo / poster pictures, no A/V memory. Timeline reporting is the player's own.
 */
object PlayerLauncher {
        /** `resizePlexArtUrl`: a PMS photo-transcode URL at another size and quality; anything else is returned as it is. */
    @JvmStatic
    fun resize(url: String?, width: Int, height: Int, quality: Int? = null): String {
        val v = url.orEmpty().trim()
        if (v.isEmpty() || !v.contains("/photo/:/transcode")) return v
        fun set(u: String, k: String, value: String): String {
            val re = Regex("([?&])$k=[^&]*")
            return if (re.containsMatchIn(u)) re.replace(u, "$1$k=$value") else u + (if (u.contains('?')) "&" else "?") + "$k=$value"
        }
        var out = set(set(v, "width", width.toString()), "height", height.toString())
        if (quality != null) out = set(out, "quality", quality.coerceIn(1, 100).toString())
        return out
    }

    /** `artistDiscImage`: the track's picture URL with the artist's thumb path swapped in, for the CD print. */
    @JvmStatic
    fun discImage(thumbUrl: String?, artistThumbPath: String?): String {
        val path = artistThumbPath.orEmpty().trim()
        val base = resize(thumbUrl, 600, 600, 70)
        if (path.isEmpty() || !base.contains("url=")) return ""
        return Regex("([?&])url=[^&]*").replace(base, "$1url=" + enc(path))
    }

    /** `nativeCastPayload`: up to [max] people with a name; the photos are already full URLs. */
    @JvmStatic
    fun castPayload(cast: org.json.JSONArray?, max: Int): org.json.JSONArray {
        val out = org.json.JSONArray()
        for (i in 0 until (cast?.length() ?: 0)) {
            val r = cast?.optJSONObject(i) ?: continue
            val name = r.optString("name", "")
            if (name.isEmpty()) continue
            if (out.length() >= max) break
            out.put(JSONObject().put("id", r.optString("id", "").ifEmpty { name }).put("name", name).put("role", r.optString("role", "")).put("thumb", r.optString("thumb", "")))
        }
        return out
    }

    /** `nativeNextItemPayload` sizes: the Up Next / previous picture at 480 x 270. */
    private fun sizedItem(item: JSONObject?): JSONObject? = item?.let { JSONObject(it.toString()) }?.also { c -> if (c.optString("thumb", "").isNotEmpty()) c.put("thumb", resize(c.optString("thumb"), 480, 270, 90)) }

    /** The Android TV home "Continue Watching" card for a film or an episode: 16:9 art at 640 x 360. */
    @JvmStatic
    fun watchNext(item: JSONObject?): JSONObject? {
        val type = item?.optString("type", "") ?: return null
        if (type != "movie" && type != "episode") return null
        val episode = type == "episode"
        val art = resize(if (episode) item.optString("episodeThumb", "").ifEmpty { item.optString("thumb", "") } else item.optString("art", "").ifEmpty { item.optString("thumb", "") }, 640, 360, 75)
        return JSONObject().put("type", type)
            .put("title", if (episode) item.optString("showTitle", "").ifEmpty { item.optString("title", "") } else item.optString("title", ""))
            .apply {
                item.optString("serverId", "").takeIf { it.isNotEmpty() }?.let { put("serverId", it) }
                if (episode) {
                    put("episodeTitle", item.optString("title", ""))
                    if (item.optInt("parentIndex", 0) > 0) put("seasonNumber", item.optInt("parentIndex"))
                    if (item.optInt("index", 0) > 0) put("episodeNumber", item.optInt("index"))
                }
                if (art.isNotEmpty()) put("artUrl", art)
            }
    }

    /** A few seconds after the player opens: the "More like this" strip for the credits, pushed into the open player (the page fetched it near the end). */
    @JvmStatic
    fun prefetchRelated(context: Context, intent: Intent) {
        val session = try { JSONObject(intent.getStringExtra(PlayerActivity.EXTRA_SESSION_JSON).orEmpty()) } catch (e: Exception) { return }
        val key = session.optString("showKey", "").ifEmpty { session.optString("ratingKey", "") }
        val own = session.optString("ratingKey", "")
        if (key.isEmpty() || session.optBoolean("music")) return
        Thread {
            try {
                Thread.sleep(6000)
                val more = playerRoutes(context).handle("/api/media-player/item/${enc(key)}/more", "GET", "", JSONObject(), setOf("all")) ?: return@Thread
                val rows = mutableListOf<JSONObject>()
                val hubs = more.optJSONArray("related")
                for (h in 0 until (hubs?.length() ?: 0)) {
                    val items = hubs?.optJSONObject(h)?.optJSONArray("items") ?: continue
                    for (i in 0 until items.length()) items.optJSONObject(i)?.let { if (it.optString("ratingKey", "").isNotEmpty() && it.optString("ratingKey") != own) rows += it }
                }
                if (rows.isEmpty()) return@Thread
                val update = JSONObject().put("ratingKey", own).put("relatedItems", org.json.JSONArray(rows.take(5).map {
                    JSONObject().put("ratingKey", it.optString("ratingKey")).put("title", it.optString("title")).apply { it.optString("thumb", "").takeIf { t -> t.isNotEmpty() }?.let { t -> put("thumb", t) } }
                })).toString()
                val activity = PlayerBridge.get().activity() ?: return@Thread
                if (activity.isStaleSessionUpdate(update)) return@Thread
                activity.runOnUiThread { activity.applySessionJson(update) }
            } catch (ex: Exception) { SpLog.swallowed(ex) }
        }.start()
    }

    /** Asks the person; blocking, called off the UI thread. */
    interface Chooser {
        /** 0 resume, 1 start over, anything else cancels. */
        fun resume(title: String, offsetMs: Long, durationMs: Long): Int
        /** The index into [labels], or -1 to cancel. */
        fun version(title: String, labels: List<String>): Int
        /** The same two questions with the title's item (art, logo, episode lines) for the styled dialogs; the plain ones above are the fallback. */
        fun resumeItem(item: JSONObject?, offsetMs: Long, durationMs: Long): Int = resume(item?.optString("title", "").orEmpty(), offsetMs, durationMs)
        /** [versions] are the play route's rows; [current] the remembered index. Returns the chosen mediaIndex or -1. */
        fun versionItem(item: JSONObject?, versions: JSONArray, current: Int?): Int =
            version(item?.optString("title", "").orEmpty(), (0 until versions.length()).map { versions.optJSONObject(it)?.optString("label", "").orEmpty().ifEmpty { "Version ${it + 1}" } })
    }

    /**
     * The resume point "Add to Continue Watching" writes: Plex keeps none under a minute, so this is just over. A title
     * sitting exactly here has been added, not watched: this app starts it from the beginning.
     */
    const val ADDED_MARK_MS = 61_000L

    /** `shouldOfferResume` + `isPlaybackFinished`: a started, unwatched title that is neither at the very start nor nearly done. */
    @JvmStatic
    fun shouldOfferResume(offsetMs: Long, durationMs: Long, watched: Boolean): Boolean {
        if (watched || offsetMs < 5000 || offsetMs == ADDED_MARK_MS) return false
        if (durationMs > 0 && (offsetMs >= durationMs * 0.9 || offsetMs > maxOf(0L, durationMs - 15_000))) return false
        return true
    }

    /** `formatClock`: 5:07 or 1:05:07. */
    @JvmStatic
    fun clock(ms: Long): String {
        val total = maxOf(0L, ms / 1000)
        val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** The `/play` query for a first start: the app's capability flags, the server, and the resume point unless an offset is asked for. */
    @JvmStatic
    fun playQuery(serverId: String?, offsetMs: Long?, sessionId: String?): String {
        val parts = mutableListOf("client=android", "textSubs=1", "hevc=1", "ac3=1", "audioPassthrough=1", "canPlayHevc=1", "canPlayAc3=1", "canPlayNativeHls=1")
        if (offsetMs != null) parts += "offsetMs=$offsetMs"
        if (!serverId.isNullOrBlank()) parts += "server=${enc(serverId)}"
        if (!sessionId.isNullOrBlank()) parts += "sessionId=${enc(sessionId)}"
        return parts.joinToString("&")
    }

    /** `timelineFromPlaybackUrl`: the direct PMS credentials the player reports Now Playing with; null for a portal URL or no token. */
    @JvmStatic
    fun timeline(src: String, fallbackSession: String, clientIdFallback: String): JSONObject? = try {
        val uri = URI(src)
        if (uri.path.orEmpty().contains("/api/media-player/")) null else {
            val q = (uri.rawQuery ?: "").split('&').filter { it.contains('=') }.associate {
                URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            val token = q["X-Plex-Token"].orEmpty().ifEmpty { q["access_token"].orEmpty() }
            if (token.isEmpty()) null else JSONObject()
                .put("origin", "${uri.scheme}://${uri.authority}").put("token", token)
                .put("clientId", q["X-Plex-Client-Identifier"].orEmpty().ifEmpty { clientIdFallback })
                .put("product", q["X-Plex-Product"] ?: "StreamPilot").put("version", q["X-Plex-Version"] ?: "1.0.0")
                .put("platform", q["X-Plex-Platform"] ?: "Android").put("device", q["X-Plex-Device"] ?: "Android TV")
                .put("deviceName", q["X-Plex-Device-Name"] ?: "StreamPilot")
                .put("sessionId", q["X-Plex-Session-Identifier"].orEmpty().ifEmpty { q["session"].orEmpty() }.ifEmpty { fallbackSession })
        }
    } catch (e: Exception) {
        null
    }

    /** The headers `absoluteWithAuth` gave a direct PMS URL. */
    @JvmStatic
    fun headers(src: String, clientId: String): JSONObject {
        val token = Regex("[?&](?:X-Plex-Token|access_token)=([^&]+)").find(src)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }.orEmpty()
        return JSONObject().put("X-Plex-Product", "StreamPilot").put("X-Plex-Platform", "Android").put("X-Plex-Device", "Android TV")
            .put("X-Plex-Client-Identifier", clientId).put("X-Plex-Client-Profile-Extra", com.servermanagerportal.mediaplayer.data.PlexHeaders.clientProfileExtra).apply { if (token.isNotEmpty()) put("X-Plex-Token", token) }
    }

    /**
     * Settings > Playback > Version to play: the version of a title with several files, or null to ask. "best" takes the
     * most pixels, then bitrate; "1080" the best that is not above 1080p, else the smallest there is.
     */
    @JvmStatic
    fun preferredIndex(versions: JSONArray?, preference: String): Int? {
        if (versions == null || versions.length() < 2 || (preference != "best" && preference != "1080")) return null
        val all = (0 until versions.length()).mapNotNull { versions.optJSONObject(it) }
        fun pixels(v: JSONObject) = v.optLong("width") * v.optLong("height")
        // by width first: a widescreen 4K film is 3840 x 1600, a 1080p one 1920 x 800
        fun above1080(v: JSONObject) = if (v.optLong("width") > 0) v.optLong("width") > 2000 else v.optLong("height") > 1100 || v.optString("resolution").startsWith("4K", true)
        val order = compareBy<JSONObject>({ pixels(it) }, { it.optLong("bitrate") })
        val pick = if (preference == "best") all.maxWithOrNull(order)
            else all.filter { !above1080(it) }.maxWithOrNull(order) ?: all.minWithOrNull(order)
        return pick?.optInt("mediaIndex")
    }

    /** Choices made on the page before Play (any may be absent). */
    class Picks(val mediaIndex: Int?, val audioStreamId: String?, val subtitleStreamId: String?)

    /** Builds the launch intent (blocking, network): null when the title cannot be played from a direct server. */
    @JvmStatic
    fun intent(context: Context, ratingKey: String, serverId: String?, offsetMs: Long?, chooser: Chooser? = null, pickVersion: Boolean = true, askResume: Boolean = true, queue: List<String>? = null,
        /** The page's own picks, when it made them: version index, audio stream id, subtitle stream id ("0" = off). They win over what was remembered. */
        pick: Picks? = null): Intent? {
        val routes = playerRoutes(context)
        val settings = NativeSettings(AppPrefs(context)).player()
        // A finished download plays from the device, as the page did.
        offlineIntent(context, ratingKey, serverId, offsetMs, settings, chooser, askResume)?.let { return it }
        // While the page exists it owns the choices; the exporter keeps a copy under this prefix (the native prefix takes over after the WebView).
        val memory = PlayerMemory(AppPrefs(context), com.servermanagerportal.mediaplayer.data.NativeUserData.dataPrefix())
        var play = routes.handle("/api/media-player/play/${enc(ratingKey)}", "GET", playQuery(serverId, offsetMs, null), JSONObject(), setOf("all")) ?: return null
        // What was chosen last time (version per show, audio / subtitle per show, matched by language), as the page did before it started a stream.
        val item0 = play.optJSONObject("item")
        val saved = memory.readAvChoice(Js.str(item0?.opt("grandparentRatingKey")).ifEmpty { Js.str(item0?.opt("parentRatingKey")) }, Js.str(item0?.opt("ratingKey")))
        val versions = play.optJSONArray("versions")?.length() ?: 0
        val wantVersion = memory.readVersionChoice(Js.str(item0?.opt("ratingKey")), Js.str(item0?.opt("type")), Js.str(item0?.opt("grandparentRatingKey")), versions)
        val resolved = memory.resolve(saved, PlayerMemory.tracks(play.optJSONArray("audioTracks")), PlayerMemory.tracks(play.optJSONArray("subtitles")))
        val nextAudio = pick?.audioStreamId ?: resolved["audioStreamId"] ?: play.optString("audioStreamId", "")
        val nextSub = pick?.subtitleStreamId ?: resolved["subtitleStreamId"] ?: play.optString("subtitleStreamId", "")
        val audioDiff = nextAudio.isNotEmpty() && nextAudio != play.optString("audioStreamId", "")
        val subDiff = (pick?.subtitleStreamId != null || resolved.containsKey("subtitleStreamId")) && nextSub != play.optString("subtitleStreamId", "").ifEmpty { "0" } && nextSub != play.optString("subtitleStreamId", "")
        var chosenVersion: Int? = pick?.mediaIndex ?: wantVersion
        var chosenOffset: Long? = null
        // A version picked for this title before still wins; otherwise Settings may pick, so nothing is asked.
        val preferred = if (chosenVersion == null && item0?.optString("type", "") in setOf("movie", "episode"))
            preferredIndex(play.optJSONArray("versions"), settings.optString("preferredVersion", "ask")) else null
        if (preferred != null) chosenVersion = preferred
        val title = item0?.optString("title", "").orEmpty()
        // Several versions and none remembered: ask which (the page's version picker).
        // The page only asks for a film or an episode: a trailer or clip with several files just plays.
        if (chooser != null && pickVersion && wantVersion == null && pick?.mediaIndex == null && preferred == null && versions > 1 && item0?.optString("type", "") in setOf("movie", "episode")) {
            val picked = chooser.versionItem(item0, play.optJSONArray("versions") ?: JSONArray(), wantVersion)
            if (picked < 0) return null
            chosenVersion = picked
        }
        // A title left part way: resume or start over (skipped when the caller gave an offset or the setting says so).
        val resumeAt = play.optLong("offsetMs", 0L)
        if (chooser != null && askResume && offsetMs == null && !settings.optBoolean("skipResumePrompt", false) &&
            shouldOfferResume(resumeAt, item0?.optLong("durationMs", 0L) ?: 0L, item0?.optBoolean("watched", false) ?: false)) {
            when (chooser.resumeItem(item0, resumeAt, item0?.optLong("durationMs", 0L) ?: 0L)) {
                0 -> Unit
                1 -> chosenOffset = 0L
                else -> return null
            }
        }
        val versionDiff = chosenVersion != null && chosenVersion != play.optInt("mediaIndex", 0)
        if (audioDiff || subDiff || versionDiff || chosenOffset != null) {
            // Start again with those choices on the same session id, the way the page did (it stopped the first decision first).
            val firstSession = play.optString("sessionId", "")
            val query = playQuery(serverId, chosenOffset ?: play.optLong("offsetMs", 0L), firstSession) + "&mediaIndex=${chosenVersion ?: play.optInt("mediaIndex", 0)}" +
                (if (nextAudio.isNotEmpty()) "&audioStreamId=${nextAudio.filter { it.isDigit() }}" else "") +
                "&subtitleStreamId=${nextSub.filter { it.isDigit() }.ifEmpty { "0" }}"
            routes.handle("/api/media-player/play/${enc(ratingKey)}", "GET", query, JSONObject(), setOf("all"))?.let { play = it }
        }
        val src = play.optString("src", "")
        if (src.isEmpty() || src.contains("/api/media-player/")) return null
        val neighbors = try {
            if (!queue.isNullOrEmpty()) queueNeighbors(routes, queue, ratingKey, serverId)
            else routes.handle("/api/media-player/neighbors/${enc(ratingKey)}", "GET", if (serverId.isNullOrBlank()) "" else "server=${enc(serverId)}", JSONObject(), setOf("all"))
        } catch (e: Exception) { null }
        val clientId = AppPrefs(context).get("plexClient.plexClientId")?.takeIf { it.isNotEmpty() } ?: "streampilot-android"
        val sessionId = play.optString("sessionId", "")
        val session = PlayerSessionPayload.build(play, settings, PlayerSessionPayload.Extras(
            nextItem = sizedItem(neighbors?.optJSONObject("next")), previousItem = sizedItem(neighbors?.optJSONObject("previous")),
            cast = castPayload(play.optJSONObject("item")?.optJSONArray("cast"), 24), faceCast = castPayload(play.optJSONObject("item")?.optJSONArray("cast"), 100),
            logoUrl = play.optJSONObject("item")?.optString("logo", "").orEmpty(),
            posterUrl = resize(play.optJSONObject("item")?.optString("thumb", ""), 600, 600, 70),
            discUrl = discImage(play.optJSONObject("item")?.optString("thumb", ""), play.optJSONObject("item")?.optString("grandparentThumbPath", "")),
            watchNext = watchNext(play.optJSONObject("item")),
            autoplayNext = settings.optBoolean("autoplayNext", true), audioDelayMs = saved?.audioDelayMs?.toInt(), timeline = timeline(src, sessionId, clientId)))
        if (!serverId.isNullOrBlank()) session.put("serverId", serverId)
        val item = play.optJSONObject("item")
        return makeIntent(context, src, item?.optString("title", "").orEmpty(), play.optLong("offsetMs", 0L), headers(src, clientId).toString(), session, settings)
            .also { if (!queue.isNullOrEmpty()) it.putExtra(PlayerActivity.EXTRA_QUEUE, JSONArray(queue).toString()) }
    }

    /** The queue's own `previous` / `next` around [ratingKey] (as `/neighbors` answers), fetched as items; a key not in the queue has neither. */
    private fun queueNeighbors(routes: com.servermanagerportal.mediaplayer.data.PlexRoutes, queue: List<String>, ratingKey: String, serverId: String?): JSONObject {
        val at = queue.indexOf(ratingKey)
        fun row(i: Int): Any = if (at < 0 || i !in queue.indices) JSONObject.NULL else within(6000) {
            routes.handle("/api/media-player/queue/row/${enc(queue[i])}", "GET", if (serverId.isNullOrBlank()) "" else "server=${enc(serverId)}", JSONObject(), setOf("all"))
        } ?: JSONObject.NULL
        return JSONObject().put("previous", row(at - 1)).put("next", row(at + 1))
    }

    /** The play answer for a finished download, shaped like the server's (the page's offline session). Null when it has no file. */
    fun offlinePlay(row: JSONObject?, localUrl: String, offsetMs: Long): JSONObject? {
        if (row == null || localUrl.isEmpty()) return null
        val key = row.optString("ratingKey", "")
        if (key.isEmpty()) return null
        val item = JSONObject().put("ratingKey", key).put("title", row.optString("title", "")).put("type", row.optString("type", "movie"))
        row.optString("thumbUrl", "").takeIf { it.isNotEmpty() }?.let { item.put("thumb", it) }
        return JSONObject().put("sessionId", "offline-$key").put("item", item).put("src", localUrl).put("offsetMs", offsetMs)
            .put("qualityId", "original").put("canDirectPlay", true).put("playbackMode", "directPlay").put("offlineLocal", true)
    }

    /** Runs [work] with a time limit; null when it fails or is late (a downloaded title must start even with no connection). */
    private fun <T> within(ms: Long, work: () -> T?): T? {
        val task = java.util.concurrent.FutureTask { try { work() } catch (e: Exception) { null } }
        Thread(task).apply { isDaemon = true }.start()
        return try { task.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: Exception) { task.cancel(true); null }
    }

    private fun offlineIntent(context: Context, ratingKey: String, serverId: String?, offsetMs: Long?, settings: JSONObject, chooser: Chooser?, askResume: Boolean): Intent? {
        val row = try { MediaDownloadsStore(context).findByRatingKey(ratingKey) } catch (e: Exception) { null } ?: return null
        if (row.optString("status") != "complete") return null
        val path = row.optString("filePath", "")
        val file = if (path.isEmpty()) null else java.io.File(path)
        if (file == null || !file.exists()) return null
        val play = offlinePlay(row, android.net.Uri.fromFile(file).toString(), offsetMs ?: 0L) ?: return null
        // What the cache or server knows about the title: full item (logo, cast, saved position) and its neighbours. Skipped quickly when offline.
        val routes = playerRoutes(context)
        val query = if (serverId.isNullOrBlank()) "" else "server=${enc(serverId)}"
        val full = within(3000) { routes.handle("/api/media-player/item/${enc(ratingKey)}", "GET", query, JSONObject(), setOf("all"))?.let { it.optJSONObject("item") ?: it } }
        val neighbors = if (full == null) null else within(3000) { routes.handle("/api/media-player/neighbors/${enc(ratingKey)}", "GET", query, JSONObject(), setOf("all")) }
        if (full != null) {
            val item = play.getJSONObject("item")
            for (k in full.keys()) if (!item.has(k) || item.opt(k) == null || item.optString(k) == "") item.put(k, full.get(k))
            // Resume or start over, as for a streamed title.
            val saved = full.optLong("viewOffsetMs", 0L)
            if (chooser != null && askResume && offsetMs == null && !settings.optBoolean("skipResumePrompt", false) &&
                shouldOfferResume(saved, full.optLong("durationMs", 0L), full.optBoolean("watched", false))) {
                when (chooser.resumeItem(full, saved, full.optLong("durationMs", 0L))) {
                    0 -> play.put("offsetMs", saved)
                    1 -> Unit
                    else -> return null
                }
            }
        }
        val item = play.getJSONObject("item")
        val session = PlayerSessionPayload.build(play, settings, PlayerSessionPayload.Extras(
            nextItem = sizedItem(neighbors?.optJSONObject("next")), previousItem = sizedItem(neighbors?.optJSONObject("previous")),
            cast = castPayload(item.optJSONArray("cast"), 24), faceCast = castPayload(item.optJSONArray("cast"), 100),
            logoUrl = item.optString("logo", ""), watchNext = watchNext(item),
            autoplayNext = settings.optBoolean("autoplayNext", true)))
        return makeIntent(context, play.optString("src"), row.optString("title", ""), play.optLong("offsetMs", 0L), "{}", session, settings)
    }

    /** A bare stream address (a Home trailer clip) as a full-screen play. */
    fun streamIntent(context: Context, url: String, title: String): Intent {
        val settings = com.servermanagerportal.mediaplayer.data.NativeSettings(com.servermanagerportal.mediaplayer.data.AppPrefs(context)).player()
        val play = JSONObject().put("src", url).put("offsetMs", 0).put("item", JSONObject().put("title", title).put("type", "movie").put("ratingKey", ""))
        val session = PlayerSessionPayload.build(play, settings, PlayerSessionPayload.Extras(autoplayNext = false))
        return makeIntent(context, url, title, 0L, "{}", session, settings)
    }

    private fun makeIntent(context: Context, src: String, title: String, offsetMs: Long, headersJson: String, session: JSONObject, settings: JSONObject): Intent =
        Intent(context, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, src)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_LOGO_URL, "")
            putExtra(PlayerActivity.EXTRA_OFFSET_MS, offsetMs.toInt())
            putExtra(PlayerActivity.EXTRA_HEADERS_JSON, headersJson)
            putExtra(PlayerActivity.EXTRA_SESSION_JSON, session.toString())
            putExtra(PlayerActivity.EXTRA_SPEED, 1f)
            putExtra(PlayerActivity.EXTRA_AUTOPLAY_NEXT, settings.optBoolean("autoplayNext", true))
            putExtra("stillWatchingAfter", settings.optInt("stillWatchingAfter", 3))
            putExtra(PlayerActivity.EXTRA_AUTO_SKIP_INTRO, settings.optString("skipIntroMode") == "auto")
            putExtra(PlayerActivity.EXTRA_AUTO_SKIP_CREDITS, settings.optString("skipCreditsMode") == "auto")
            putExtra(PlayerActivity.EXTRA_ACCENT, settings.optString("accent", "gold"))
            putExtra(PlayerActivity.EXTRA_SEEK_BACK_SEC, settings.optInt("seekBackSec", 10))
            putExtra(PlayerActivity.EXTRA_SEEK_FORWARD_SEC, settings.optInt("seekForwardSec", 10))
            putExtra(PlayerActivity.EXTRA_CONTROLS_TIMEOUT_SEC, settings.optInt("controlsTimeoutSec", 5))
            putExtra(PlayerActivity.EXTRA_SHOW_CLOCK, settings.optBoolean("showClock", true))
            putExtra("plexPlayerLayout", settings.optBoolean("plexPlayerLayout", false))
            putExtra(PlayerActivity.EXTRA_NATIVE_LAUNCH, true)
        }

    /** The player intent for a plain address (an IPTV film or episode): no Plex session, no headers, nothing reported back. */
    @JvmStatic
    fun directIntent(context: Context, src: String, title: String, ratingKey: String, offsetMs: Long): Intent {
        val settings = NativeSettings(AppPrefs(context)).player()
        val play = JSONObject().put("src", src).put("offsetMs", offsetMs).put("live", false).put("free", true).put("canDirectPlay", true).put("playbackMode", "direct")
            .put("client", "android").put("qualities", JSONArray()).put("item", JSONObject().put("ratingKey", ratingKey).put("title", title).put("type", "movie"))
        val session = PlayerSessionPayload.build(play, settings, PlayerSessionPayload.Extras(autoplayNext = false, timeline = null))
        return makeIntent(context, src, title, offsetMs, "{}", session, settings).putExtra(PlayerActivity.EXTRA_AUTOPLAY_NEXT, false)
    }

    // ---- Live TV ----

    /** What a tuned channel needs to start playing. */
    class Live(val src: String, val headers: String, val session: JSONObject, val item: JSONObject, val best: Int = -1)

    /** The channel `steps` away from the one [item] is on (wrapping round), as a tunable live item; null when there is no channel list. Mirrors the page's `liveChannelStepItem`. */
    fun stepChannel(sources: JSONArray?, item: JSONObject, steps: Int): JSONObject? {
        val list = (0 until (sources?.length() ?: 0)).mapNotNull { sources?.optJSONObject(it) }
        val dvrId = item.optString("liveDvrId", "").trim()
        val serverId = item.optString("serverId", "")
        val source = list.firstOrNull { dvrId.isNotEmpty() && it.optString("id") == dvrId }
            ?: list.firstOrNull { serverId.isEmpty() || it.optString("serverId") == serverId } ?: return null
        val channels = (0 until (source.optJSONArray("channels")?.length() ?: 0)).mapNotNull { source.optJSONArray("channels")?.optJSONObject(it) }
        if (channels.isEmpty()) return null
        val ids = listOf(item.optString("liveChannelId", ""), item.optString("liveChannelNumber", "")).map { it.trim() }.filter { it.isNotEmpty() }
        val index = channels.indexOfFirst { ids.contains(it.optString("id")) || ids.contains(it.optString("number")) }
        val from = if (index >= 0) index else 0
        val channel = channels[((from + steps) % channels.size + channels.size) % channels.size]
        val label = listOf(channel.optString("number", ""), channel.optString("title", "").ifEmpty { channel.optString("callSign", "") }).filter { it.isNotEmpty() }.joinToString(" ")
        val dvr = channel.optString("dvrId", "").ifEmpty { source.optString("id", "") }
        return JSONObject(item.toString())
            .put("ratingKey", "live:$dvr:${channel.optString("id")}").put("title", label.ifEmpty { "Live TV" })
            .put("type", "liveAiring").put("serverId", channel.optString("serverId", "").ifEmpty { source.optString("serverId", "").ifEmpty { serverId } })
            .put("liveDvrId", dvr).put("liveChannelId", channel.optString("id")).put("liveChannelNumber", channel.optString("number"))
            .put("liveChannelTitle", channel.optString("title"))
            .put("liveStartsAt", JSONObject.NULL).put("liveEndsAt", JSONObject.NULL).put("durationMs", JSONObject.NULL)
            .apply { channel.optString("thumb", "").takeIf { it.isNotEmpty() && it != "null" }?.let { put("thumb", it) } }
    }

    /** The body `livetv/tune` takes for a live item. */
    fun tuneBody(item: JSONObject): JSONObject = JSONObject()
        .put("serverId", item.optString("serverId", "")).put("dvrId", item.optString("liveDvrId", ""))
        .put("channelId", item.optString("liveChannelId", "").ifEmpty { item.optString("liveChannelNumber", "") })
        .put("channelNumber", item.optString("liveChannelNumber", "")).put("title", item.optString("title", "")).put("item", item)

    /** The channel [steps] away from [item] as a live item (nothing tuned); null when there is no channel list. */
    @JvmStatic
    fun liveTarget(context: Context, item: JSONObject, steps: Int): JSONObject? = try {
        stepChannel(playerRoutes(context).handle("/api/media-player/livetv/sources", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("sources"), item, steps)
    } catch (ex: Exception) { SpLog.swallowed(ex); null }

    /** The channels up to [span] either side of [item], nearest first (up before down), as live items. */
    @JvmStatic
    fun liveNeighbours(context: Context, item: JSONObject, span: Int): JSONArray? = try {
        val sources = playerRoutes(context).handle("/api/media-player/livetv/sources", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("sources")
        val out = JSONArray()
        for (d in 1..span) for (s in listOf(d, -d)) stepChannel(sources, item, s)?.let { out.put(it) }
        out
    } catch (ex: Exception) { SpLog.swallowed(ex); null }

    /** A live channel's now / next answer (`/livetv/nownext`) for the channel banner; blocking, null when there is none. */
    @JvmStatic
    fun liveNowNext(context: Context, item: JSONObject): JSONObject? = try {
        val q = "dvrId=" + java.net.URLEncoder.encode(item.optString("liveDvrId", ""), "UTF-8") + "&channelId=" + java.net.URLEncoder.encode(item.optString("liveChannelId", ""), "UTF-8")
        playerRoutes(context).handle("/api/media-player/livetv/nownext", "GET", q, JSONObject(), setOf("all"))?.takeIf { it.has("channel") }
    } catch (ex: Exception) { SpLog.swallowed(ex); null }

    /** Frees the tuner an earlier channel holds (a single-tuner DVR refuses a second channel). */
    @JvmStatic
    fun liveStop(context: Context, item: JSONObject) {
        val session = item.optString("liveSessionId", "")
        if (session.isEmpty()) return
        try {
            playerRoutes(context).handle("/api/media-player/livetv/stop", "POST", "", JSONObject().put("sessionId", session).put("serverId", item.optString("serverId", "")).put("ratingKey", item.optString("ratingKey", "")).put("live", true), setOf("all"))
        } catch (ex: Exception) { SpLog.swallowed(ex) }
    }

    /** Tunes [item] (stopping [previous] first) and builds what the player needs; blocking, null when it could not tune. */
    @JvmStatic
    fun liveStart(context: Context, item: JSONObject, previous: JSONObject?): Live? {
        val routes = playerRoutes(context)
        val settings = NativeSettings(AppPrefs(context)).player()
        var target = JSONObject(item.toString())
        if (target.optString("liveDvrId", "").isEmpty() || (target.optString("liveChannelId", "").isEmpty() && target.optString("liveChannelNumber", "").isEmpty())) {
            // Only a programme card: find its channel on the DVR (the page's lookup).
            val sources = routes.handle("/api/media-player/livetv/sources", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("sources")
            target = stepChannel(sources, target, 0) ?: return null
        }
        if (previous != null) liveStop(context, previous)
        val play = routes.handle("/api/media-player/livetv/tune", "POST", "", tuneBody(target), setOf("all")) ?: return null
        val src = play.optString("src", "")
        if (src.isEmpty()) return null
        val clientId = AppPrefs(context).get("plexClient.plexClientId")?.takeIf { it.isNotEmpty() } ?: "streampilot-android"
        // A free channel's playlist carries its own session in the query and its CDN is not Plex: send no headers (the account token stays in the one URL) and report nothing back.
        val free = play.optBoolean("free", false) || com.servermanagerportal.mediaplayer.data.FreeTv.isFreeSrc(src)
        val session = PlayerSessionPayload.build(play, settings, PlayerSessionPayload.Extras(
            autoplayNext = false, live = true, liveDebug = play.optString("liveDebug", ""),
            timeline = if (free) null else timeline(src, play.optString("sessionId", ""), clientId)))
        // 1 / 0: a free channel starts on its best quality (Settings > Live TV) or not; -1: not a free channel
        val best = if (!free) -1 else if (settings.optBoolean("liveTvBestQuality", true)) 1 else 0
        return Live(src, if (free) "{}" else headers(src, clientId).toString(), session, play.optJSONObject("item") ?: target, best)
    }

    /** The player intent for a live airing or channel (tunes it first); null when it cannot be tuned. */
    @JvmStatic
    fun liveIntent(context: Context, item: JSONObject): Intent? {
        val live = liveStart(context, item, null) ?: return null
        return makeIntent(context, live.src, live.item.optString("title", item.optString("title", "Live TV")), 0L, live.headers, live.session, NativeSettings(AppPrefs(context)).player())
            .putExtra(PlayerActivity.EXTRA_LIVE_ITEM, live.item.toString())
            .putExtra(PlayerActivity.EXTRA_LIVE_BEST, live.best)
    }

    /** A channel change from inside the player: [steps] away from [current] (0 = the same channel again). */
    @JvmStatic
    fun liveStep(context: Context, current: JSONObject, steps: Int): Live? {
        val next = if (steps == 0) current else {
            val sources = playerRoutes(context).handle("/api/media-player/livetv/sources", "GET", "", JSONObject(), setOf("all"))?.optJSONArray("sources")
            stepChannel(sources, current, steps)
        }
        return liveStart(context, next ?: current, current)
    }

    /**
     * An SPTV programme (see `sptv/SptvController`): a library title at the offset it is on air, with no resume question, no version question and
     * no Plex neighbours; the player is told the channel, never reports to Plex, and hands control back to the channel when it ends.
     */
    @JvmStatic
    fun sptvIntent(context: Context, ratingKey: String, serverId: String?, offsetMs: Long, channelId: String, label: String, showTitle: String = ""): Intent? =
        intent(context, ratingKey, serverId, offsetMs, chooser = null, pickVersion = false, askResume = false)
            ?.also { i -> sptvNames(context, i, ratingKey, serverId, showTitle) }
            ?.putExtra(PlayerActivity.EXTRA_SPTV_CHANNEL, channelId)?.putExtra(PlayerActivity.EXTRA_SPTV_LABEL, label)?.putExtra(PlayerActivity.EXTRA_AUTOPLAY_NEXT, false)

    /** An episode on an SPTV channel names its show (the page title) and shows the show's clear logo, as when it is played from the show. */
    private fun sptvNames(context: Context, i: Intent, ratingKey: String, serverId: String?, showTitle: String) {
        try {
            val query = if (serverId.isNullOrBlank()) "" else "server=${enc(serverId)}"
            val full = within(3000) { playerRoutes(context).handle("/api/media-player/item/${enc(ratingKey)}", "GET", query, JSONObject(), setOf("all"))?.let { it.optJSONObject("item") ?: it } }
            val show = full?.optString("showTitle", "").orEmpty().takeIf { it.isNotEmpty() && it != "null" } ?: showTitle
            if (show.isNotEmpty()) i.putExtra(PlayerActivity.EXTRA_TITLE, show)
            val logo = full?.optString("logo", "").orEmpty().takeIf { it.isNotEmpty() && it != "null" }
            if (logo != null) i.putExtra(PlayerActivity.EXTRA_LOGO_URL, logo)
        } catch (e: Exception) { SpLog.swallowed(e) }
    }

    /** Starts the next or previous title when a native launch closes into one. Builds on a worker; a title that cannot be started leaves the app showing. */
    @JvmStatic
    fun chain(context: Context, ratingKey: String, queueJson: String? = null) {
        val queue = try { queueJson?.let { j -> JSONArray(j).let { a -> (0 until a.length()).map { a.getString(it) } } } } catch (_: Exception) { null }
        Thread {
            val intent = try { intent(context, ratingKey, null, 0L, queue = queue) } catch (e: Exception) { null }
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                PlayerBridge.get().setPlayerForeground(true)
                context.startActivity(intent)
                prefetchRelated(context, intent)
            } else {
                try { context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (ex: Exception) { SpLog.swallowed(ex) }
            }
        }.start()
    }
}
