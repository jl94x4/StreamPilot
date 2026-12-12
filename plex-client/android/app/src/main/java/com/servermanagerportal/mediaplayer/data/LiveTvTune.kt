package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** POST that returns the response body (the tune call). Throws [PlexHttpException] on a non-2xx status. */
fun interface PlexPoster {
    fun post(url: String, headers: Map<String, String>, timeoutMs: Int): String?
}

class HttpUrlPoster : PlexPoster {
    override fun post(url: String, headers: Map<String, String>, timeoutMs: Int): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) throw PlexHttpException(status, plexErrorMessage(status, text))
            return if (status == 204) null else text
        } finally {
            c.disconnect()
        }
    }
}

/**
 * Live TV tune and stop (`/livetv/tune`, `/livetv/stop`). Tuning asks PMS for a stream on a DVR channel, then warms
 * the universal transcoder (decision, then start) so the player's own first request is not the first start (a 400).
 * The JS also has a branch for a tune reply with no session; it can never run (a ratingKey always yields a session), so
 * it is not ported.
 */
class LiveTvTune(
    private val client: PlexClient,
    private val state: PlexState,
    private val transport: PlexTransport,
    private val poster: PlexPoster = HttpUrlPoster(),
) {
    companion object {
        const val NATIVE_COPY_AUDIO_CODECS = "aac,mp3,ac3,eac3,eac3_joc,flac,opus,mp4a"
        const val HLS_ACCEPT = "application/vnd.apple.mpegurl, application/x-mpegURL, */*"
        private fun s(v: Any?) = Js.str(v)
        private fun asList(v: Any?) = PlexClient.asList(v)

        /** `findDeep`: the first node (depth-first, up to depth 8) that satisfies [match]. */
        private fun findDeep(value: Any?, match: (JSONObject) -> Boolean, depth: Int = 0): JSONObject? {
            if (value == null || value == JSONObject.NULL || depth > 8) return null
            if (value is JSONObject && match(value)) return value
            val children: List<Any?> = when (value) {
                is JSONArray -> (0 until value.length()).map { value.opt(it) }
                is JSONObject -> value.keys().asSequence().map { value.opt(it) }.toList()
                else -> return null
            }
            for (child in children) findDeep(child, match, depth + 1)?.let { return it }
            return null
        }

        class Tune(val sessionId: String, val ratingKey: String, val path: String, val partKey: String, val durationMs: Double)

        /** `parseLiveTvTune`. */
        fun parseLiveTvTune(data: JSONObject?): Tune {
            val root = PlexClient.containerOf(data)
            val meta = findDeep(root, { node -> asList(node.opt("Media")).any { asList(it.opt("Part")).isNotEmpty() } })
                ?: asList(Js.first(root.opt("Metadata"), root.opt("Video"))).firstOrNull() ?: root
            val media = asList(meta.opt("Media")).firstOrNull() ?: JSONObject()
            val part = asList(media.opt("Part")).firstOrNull() ?: findDeep(root, { Regex("/livetv/sessions/").containsMatchIn(s(it.opt("key"))) }) ?: JSONObject()
            val fromKey = Regex("/livetv/sessions/([^/?]+)").find(s(Js.first(part.opt("key"), meta.opt("key")) ?: ""))?.groupValues?.get(1) ?: ""
            val sessionId = s(Js.first(fromKey, root.opt("session"), meta.opt("session"), media.opt("session"), part.opt("session"), meta.opt("ratingKey")) ?: "").trim()
            val ratingKey = s(meta.opt("ratingKey")).trim()
            fun num(v: Any?) = Js.number(v).let { if (it.isNaN()) 0.0 else it }
            return Tune(
                sessionId.ifEmpty { ratingKey }, ratingKey,
                s(Js.first(meta.opt("key"), part.opt("key")) ?: "").trim(), s(part.opt("key")).trim(),
                (num(meta.opt("duration")).takeIf { it != 0.0 } ?: num(media.opt("duration"))),
            )
        }

        /** `plexServerPath`: a Plex path the client can fetch through its own server address, else "". */
        fun plexServerPath(value: Any?): String {
            val raw = s(value).trim()
            if (raw.isEmpty()) return ""
            if (raw.startsWith("/")) return raw
            return try {
                val u = java.net.URI(raw)
                if (Regex("^/(livetv|library|video|transcode)/").containsMatchIn(u.rawPath ?: "")) "${u.rawPath}${if (u.rawQuery != null) "?" + u.rawQuery else ""}" else ""
            } catch (_: Exception) { "" }
        }

        /** `livePlaybackPath`. */
        fun livePlaybackPath(tune: Tune): String {
            val part = plexServerPath(tune.partKey)
            if (Regex("/livetv/sessions/", RegexOption.IGNORE_CASE).containsMatchIn(part) && Regex("\\.m3u8", RegexOption.IGNORE_CASE).containsMatchIn(part)) return part.substringBefore('?')
            val session = tune.sessionId.trim()
            val folder = Regex("/livetv/sessions/[^/?]+").find(part.ifEmpty { plexServerPath(tune.path) })?.value
            if (folder != null) return if (Regex("\\.m3u8", RegexOption.IGNORE_CASE).containsMatchIn(folder)) folder else "$folder/0/index.m3u8"
            if (session.isNotEmpty()) return "/livetv/sessions/$session/0/index.m3u8"
            if (tune.ratingKey.isNotEmpty()) return "/library/metadata/${tune.ratingKey}"
            return ""
        }

        /** The universal transcoder pointed at the tuned session folder, copying video and audio. */
        fun liveSessionTranscodePath(sessionFolder: String, session: String, clientId: String): String {
            val q = PlexQuery()
            listOf(
                "hasMDE" to "1", "path" to sessionFolder, "mediaIndex" to "0", "partIndex" to "0", "protocol" to "hls", "fastSeek" to "1",
                "directPlay" to "0", "directStream" to "1", "directStreamAudio" to "1", "audioCodec" to NATIVE_COPY_AUDIO_CODECS,
                "subtitles" to "none", "session" to session, "X-Plex-Platform" to "Android", "X-Plex-Product" to "StreamPilot",
                "X-Plex-Device" to "Android TV", "X-Plex-Client-Identifier" to clientId,
            ).forEach { q.set(it.first, it.second) }
            return "/video/:/transcode/universal/start.m3u8?$q"
        }
    }

    private val resolver = ItemService(client, state, transport, { emptyList() })
    private fun enc(x: String) = URLEncoder.encode(x, "UTF-8").replace("+", "%20")
    private fun base(server: PlexServer) = server.uri.trimEnd('/')
    private fun s(v: Any?) = Js.str(v)
    private fun fail(message: String): Nothing = throw PlexHttpException(0, message)

    /** `new URL(path, base)` with the token added last when the path has none. */
    private fun tokenUrl(server: PlexServer, pathAndQuery: String): String {
        val path = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
        val query = PlexQuery.parse(path.substringAfter('?', ""))
        if (query.get("X-Plex-Token").isNullOrEmpty()) query.set("X-Plex-Token", server.accessToken)
        return "${base(server)}${path.substringBefore('?')}?$query"
    }

    private fun get(server: PlexServer, path: String, timeoutMs: Int, extra: Map<String, String> = emptyMap()): String? =
        transport.get(tokenUrl(server, path), PlexHeaders.build(state.clientId(), server.accessToken) + extra, timeoutMs)

    private fun getJson(server: PlexServer, path: String, timeoutMs: Int): JSONObject? =
        try { get(server, path, timeoutMs)?.let { JSONObject(it) } } catch (_: Exception) { null }

    private fun isUniversalStart(pathname: String): Boolean {
        val decoded = try { java.net.URLDecoder.decode(pathname.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { pathname }
        return Regex("/transcode/universal/start\\.m3u8$", RegexOption.IGNORE_CASE).containsMatchIn(decoded)
    }

    /** The src's path and query without the token, or null when it is not a universal start. */
    private fun startParts(src: String): Pair<String, PlexQuery>? {
        // `new URL(src, base)`: a full address keeps only its path and query.
        val rooted = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(src)) "/" + src.substringAfter("://").substringAfter('/', "")
        else if (src.startsWith("/")) src else "/$src"
        val path = rooted.substringBefore('?')
        if (!isUniversalStart(path)) return null
        val query = PlexQuery.parse(rooted.substringAfter('?', ""))
        query.remove("X-Plex-Token"); query.remove("access_token")
        return path to query
    }

    private fun withQuery(path: String, query: PlexQuery) = if (query.isEmpty) path else "$path?$query"

    private fun ensureTranscodeDecision(server: PlexServer, src: String) {
        val (path, query) = startParts(src) ?: return
        try { get(server, withQuery(path.replace(Regex("start\\.m3u8$", RegexOption.IGNORE_CASE), "decision"), query), 8000) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
    }

    /** Decision, then start (retrying once on a 400), so the player's own first request is not the first start. */
    fun kickTranscodeStart(server: PlexServer, src: String) {
        ensureTranscodeDecision(server, src)
        val (path, query) = startParts(src) ?: return
        val target = withQuery(path, query)
        fun load() = get(server, target, 15000, mapOf("Accept" to HLS_ACCEPT))
        try { load() } catch (e: PlexHttpException) {
            if (e.status != 400) return
            ensureTranscodeDecision(server, src)
            try { load() } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
        } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
    }

    private fun num(v: Any?) = Js.number(v).let { if (it.isNaN()) 0.0 else it }
    private fun numOrNull(v: Any?): Any = num(v).let { if (it == 0.0) JSONObject.NULL else Js.json(it) }

    /** `POST /livetv/tune`. */
    fun tune(body: JSONObject, serverQuery: String?): JSONObject {
        val server = resolver.resolveServer(s(Js.first(body.opt("serverId")) ?: serverQuery ?: ""), "") ?: fail("No Plex server selected")
        val dvrId = s(body.opt("dvrId")).trim()
        val channel = s(Js.first(body.opt("channelId"), body.opt("channelKey")) ?: "").trim()
        if (dvrId.isEmpty() || channel.isEmpty()) fail("Pick a channel.")
        val detail = getJson(server, "/livetv/dvrs/${enc(dvrId)}", 12000)
        val container = detail?.optJSONObject("MediaContainer")
        val mappings = PlexClient.asList(Js.first(container?.opt("Dvr"), container?.opt("DVR")))
            .flatMap { PlexClient.asList(it.opt("Device")) }.flatMap { PlexClient.asList(it.opt("ChannelMapping")) }
        fun ids(row: JSONObject) = listOf("lineupIdentifier", "deviceIdentifier", "channelKey", "key")
            .map { row.opt(it) }.map { if (Js.isNullish(it)) "" else s(it).trim() }.filter { it.isNotEmpty() }
        val item = body.optJSONObject("item")
        val extra = listOf(body.opt("channelNumber"), item?.opt("liveChannelNumber"), item?.opt("liveChannelId"), item?.opt("liveChannelTitle"))
            .map { if (Js.isNullish(it)) "" else s(it).trim() }.filter { it.isNotEmpty() }
        val mapping = mappings.firstOrNull { row -> ids(row).contains(channel) || extra.any { ids(row).contains(it) } }
        val candidates = (listOf(channel) + extra + (mapping?.let { ids(it) } ?: emptyList())).distinct()
        var parsed = parseLiveTvTune(null)
        var playPath = ""
        var lastError = ""
        for (candidate in candidates) {
            val tuned: JSONObject? = try {
                val text = poster.post(tokenUrl(server, "/livetv/dvrs/${enc(dvrId)}/channels/${enc(candidate)}/tune"),
                    PlexHeaders.build(state.clientId(), server.accessToken) + ("Accept" to "application/json"), 25000)
                if (text == null) null else try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            } catch (e: Exception) { lastError = e.message ?: ""; null }
            if (tuned == null) continue
            parsed = parseLiveTvTune(tuned)
            playPath = livePlaybackPath(parsed)
            if (playPath.isNotEmpty()) break
        }
        if (playPath.isEmpty()) fail(if (lastError.isNotEmpty()) "Could not tune that channel: $lastError" else "Plex did not return a live stream. The tuner may be busy.")
        val folder = Regex("/livetv/sessions/[^/?]+").find(s(Js.first(parsed.path, parsed.partKey) ?: ""))?.value
            ?: (if (parsed.sessionId.isNotEmpty()) "/livetv/sessions/${parsed.sessionId}" else "")
        if (folder.isEmpty()) fail("Plex did not return a live stream. The tuner may be busy.")
        // The transcode session is named after this client: PMS registered the tune's consumer under the client id.
        val session = state.clientId()
        val startPath = liveSessionTranscodePath(folder, session, state.clientId())
        kickTranscodeStart(server, startPath)
        val out = JSONObject(item?.toString() ?: "{}")
        out.put("ratingKey", parsed.ratingKey.ifEmpty { "live:$dvrId:$channel" })
            .put("title", s(Js.first(item?.opt("title"), body.opt("title")) ?: "Live TV"))
            .put("type", "liveAiring").put("canPlay", true).put("serverId", server.id)
            .put("liveDvrId", dvrId).put("liveChannelId", channel).put("liveSessionId", session)
            .put("liveStartsAt", numOrNull(item?.opt("liveStartsAt"))).put("liveEndsAt", numOrNull(item?.opt("liveEndsAt")))
            .put("durationMs", Js.first(Js.json(parsed.durationMs).takeIf { parsed.durationMs != 0.0 }, Js.json(num(item?.opt("durationMs"))).takeIf { num(item?.opt("durationMs")) != 0.0 }) ?: JSONObject.NULL)
        // liveHlsSrc: the start path on this server, token last, session set.
        val srcQuery = PlexQuery.parse(startPath.substringAfter('?'))
        srcQuery.set("X-Plex-Token", server.accessToken)
        srcQuery.set("session", session)
        return JSONObject().put("sessionId", session).put("item", out)
            .put("src", "${base(server)}${startPath.substringBefore('?')}?$srcQuery")
            .put("offsetMs", 0).put("live", true).put("canDirectPlay", false).put("playbackMode", "transcode")
            .put("client", "android").put("qualities", JSONArray()).put("liveDebug", "path=$folder (universal)")
    }

    /**
     * `POST /stop`: stop one playback session's transcode (and the tuned session for a live one). A session id that is not
     * 6-80 word characters, dots or dashes, or an unknown server, stops nothing; every failure is ignored.
     */
    fun stopSession(body: JSONObject): JSONObject {
        val sessionId = s(body.opt("sessionId")).trim()
        val safe = if (Regex("^[\\w.-]{6,80}\$").matches(sessionId)) sessionId else ""
        val ratingKey = s(body.opt("ratingKey"))
        val server = resolver.resolveServer(s(body.opt("serverId")), ratingKey)
        if (safe.isNotEmpty() && server != null) {
            try { get(server, "/video/:/transcode/universal/stop?session=${enc(safe)}&X-Plex-Session-Identifier=${enc(safe)}", 5000, mapOf("X-Plex-Session-Identifier" to safe)) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            if (Js.truthy(body.opt("live")) || ratingKey.startsWith("live:")) {
                try { get(server, "/livetv/sessions/${enc(safe)}/stop", 5000) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
                try { poster.post(tokenUrl(server, "/livetv/sessions/${enc(safe)}/stop"), PlexHeaders.build(state.clientId(), server.accessToken) + ("Accept" to "application/json"), 5000) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            }
        }
        return JSONObject().put("ok", true)
    }

    /** `POST /livetv/stop`: stop the transcode and the tuned session, ignoring every failure. */
    fun stop(body: JSONObject, serverQuery: String?): JSONObject {
        val server = resolver.resolveServer(s(Js.first(body.opt("serverId")) ?: serverQuery ?: ""), "")
        val sessionId = s(body.opt("sessionId")).trim()
        if (server != null && sessionId.isNotEmpty()) {
            try { get(server, "/video/:/transcode/universal/stop?session=${enc(sessionId)}", 5000) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            try { get(server, "/livetv/sessions/${enc(sessionId)}/stop", 5000) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
            try { poster.post(tokenUrl(server, "/livetv/sessions/${enc(sessionId)}/stop"), PlexHeaders.build(state.clientId(), server.accessToken) + ("Accept" to "application/json"), 5000) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
        }
        return JSONObject().put("ok", true)
    }
}
