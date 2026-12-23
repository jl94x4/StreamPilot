package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.security.SecureRandom

/** The player settings `/play` reads (the same keys as Settings > Playback, with the JS defaults). */
class PlaySettings(
    val defaultQualityId: String = "auto",
    val remoteQualityId: String = "",
    val audioLanguage: String = "",
    val subtitleMode: String = "forced",
    val burnSubtitles: String = "auto",
    val audioBoost: Int = 100,
    val audioPassthrough: Boolean = false,
    val boostDialog: Boolean = false,
    val normalizeLoudness: Boolean = false,
) {
    companion object {
        /** From the settings object the web layer keeps (missing or odd values read as the defaults). */
        fun from(o: JSONObject?): PlaySettings {
            fun str(k: String, d: String) = if (o == null || Js.isNullish(o.opt(k))) d else Js.str(o.opt(k))
            val burn = str("burnSubtitles", "auto").lowercase().let { if (it == "always" || it == "image") it else "auto" }
            val boost = Js.number(o?.opt("audioBoost") ?: 100).toInt().let { if (it == 200 || it == 300) it else 100 }
            return PlaySettings(
                defaultQualityId = Js.str(Js.first(o?.opt("defaultQualityId"))), remoteQualityId = Js.str(Js.first(o?.opt("remoteQualityId"))),
                audioLanguage = Js.str(Js.first(o?.opt("audioLanguage"))), subtitleMode = str("subtitleMode", "forced").ifEmpty { "forced" },
                burnSubtitles = burn, audioBoost = boost,
                audioPassthrough = o?.opt("audioPassthrough") == true, boostDialog = o?.opt("boostDialog") == true,
                normalizeLoudness = o?.opt("normalizeLoudness") == true,
            )
        }
    }
}

/**
 * `GET /play/{key}` of plexDirect.ts: pick the media, audio and subtitle track, decide Direct Play or a transcode, build
 * the stream address and the payload the native player starts from. The web layer's settings and connection type come
 * in as [settings] and [mobileData] (native storage replaces them later).
 */
class PlayService(
    private val client: PlexClient,
    private val state: PlexState,
    private val items: ItemService,
    private val transport: PlexTransport,
    private val sender: PlexSender,
    private val settings: PlaySettings,
    private val mobileData: Boolean = false,
    private val newSession: () -> String = { defaultSession() },
    /** Runs the best-effort stream-selection save that Direct Play does not wait for. */
    private val background: (() -> Unit) -> Unit = { Thread(it).apply { isDaemon = true }.start() },
    /** Asks for a URL and reports only the status line and the first words of an error body, never the stream itself (smaller download copies). */
    private val probe: (url: String, headers: Map<String, String>, timeoutMs: Int) -> Pair<Int, String> = { url, headers, timeoutMs -> HttpProbe.status(url, headers, timeoutMs) },
) {
    companion object {
        private class Quality(val id: String, val label: String, val videoResolution: String, val maxVideoBitrate: Int, val videoQuality: Int)
        private val QUALITIES = listOf(
            Quality("original", "Original", "original", 200000, 100),
            Quality("1080-20", "1080p · 20 Mbps", "1080", 20000, 80),
            Quality("1080-12", "1080p · 12 Mbps", "1080", 12000, 70),
            Quality("1080-8", "1080p · 8 Mbps", "1080", 8000, 60),
            Quality("720-4", "720p · 4 Mbps", "720", 4000, 60),
            Quality("720-2", "720p · 2 Mbps", "720", 2000, 50),
            Quality("480-1.5", "480p · 1.5 Mbps", "480", 1500, 40),
            Quality("360-0.7", "360p · 0.7 Mbps", "360", 720, 30),
        )
        private val SESSION_REUSE = Regex("^(?:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|smp-[a-z0-9-]{6,40}|plex-\\d{1,16})$", RegexOption.IGNORE_CASE)
        private val PRIVATE_IPV4 = Regex("^(10\\.|127\\.|192\\.168\\.|172\\.(1[6-9]|2\\d|3[01])\\.|169\\.254\\.)")

        fun defaultSession(): String {
            val bytes = ByteArray(6).also { SecureRandom().nextBytes(it) }
            return "smp-${java.lang.Long.toString(System.currentTimeMillis(), 36)}-${bytes.joinToString("") { "%02x".format(it) }}"
        }

        // ---- direct play rules (directPlayCaps.js, native profile) ----

        private val IMAGE_SUBTITLE = setOf("pgs", "hdmv", "hdmv_pgs_subtitle", "vobsub", "dvd", "dvdsub", "dvd_subtitle", "image", "bluray", "dvbsub", "dvb_subtitle", "xsub")
        private val EXO_DRAWN_IMAGE = setOf("pgs", "hdmv", "hdmv_pgs_subtitle", "vobsub", "dvd", "dvdsub", "dvd_subtitle", "bluray", "dvbsub", "dvb_subtitle")
        private val BROWSER_AC3 = setOf("ac3", "eac3", "ac-3", "ec-3", "eac3_joc", "ec+3")
        private val HEVC = setOf("hevc", "h265", "hev1", "hvc1")
        private val CONTAINERS = setOf(
            "mp4", "mov", "m4v", "mkv", "webm", "m2ts", "mts", "ts", "mpegts", "mpeg", "mpg", "vob", "avi", "asf", "wmv", "flv", "3gp",
            "mp3", "flac", "m4a", "aac", "ogg", "oga", "opus", "wav", "aiff", "wma", "mp2",
        )
        private val VIDEO = setOf("h264", "avc", "avc1", "hevc", "h265", "hev1", "hvc1", "av1", "vp9", "mpeg2video", "mpeg2", "mpeg1video", "mpeg4", "vc1", "wmv3") + HEVC
        private val AUDIO = setOf(
            "aac", "mp3", "mp4a", "mp2", "ac3", "eac3", "ac-3", "ec-3", "eac3_joc", "ec+3", "flac", "alac", "opus", "vorbis",
            "pcm", "pcm_s16le", "pcm_s24le", "pcm_bluray", "lpcm", "wma", "wmav2",
            "truehd", "mlp", "dca", "dts", "dtsc", "dtsh", "dtshd", "dtsma", "dtsl",
        ) + BROWSER_AC3

        fun isImageSubtitleCodec(codec: Any?) = Js.str(codec).trim().lowercase() in IMAGE_SUBTITLE

        /** `subtitleCodecNeedsBurn(codec, mode, native)`. */
        fun subtitleCodecNeedsBurn(codec: Any?, mode: String = "auto", native: Boolean = false): Boolean {
            val raw = Js.str(codec).lowercase()
            if (raw.isEmpty()) return false
            return when (mode.lowercase()) {
                "always" -> true
                "image" -> raw in IMAGE_SUBTITLE
                else -> if (native) raw in IMAGE_SUBTITLE && raw !in EXO_DRAWN_IMAGE else raw in IMAGE_SUBTITLE || raw == "ass" || raw == "ssa"
            }
        }

        fun normalizeAudioCodec(codec: Any?): String {
            val raw = Js.str(codec).trim().lowercase()
            if (raw.isEmpty()) return ""
            if (raw == "eac3_joc" || raw == "ec+3" || (raw.contains("joc") && Regex("eac3|ec-3|atmos|ddp|dd\\+").containsMatchIn(raw))) return "eac3_joc"
            if (raw == "eac3" || raw == "ec-3" || raw == "e-ac-3" || raw == "ddp" || raw == "dd+" || raw.contains("eac3") || raw.contains("ec-3") || raw.contains("e-ac-3")) return "eac3"
            if (raw == "ac3" || raw == "ac-3" || raw == "dd") return "ac3"
            if (raw == "truehd" || raw == "mlp" || raw.contains("truehd")) return "truehd"
            if (raw == "dca" || raw == "dts" || raw.startsWith("dts") || raw == "dtsc") {
                if (raw == "dtshd" || raw == "dtsma" || raw == "dtsh" || raw == "dtsl") return raw
                return if (raw == "dca") "dca" else if (raw.startsWith("dts")) raw else "dts"
            }
            if (raw == "mp4a") return "aac"
            if (raw == "pcm_s16le" || raw == "pcm_s24le" || raw == "pcm_bluray" || raw == "lpcm") return "pcm"
            return raw
        }

        private fun profileAllowsAudio(codec: String): Boolean {
            val raw = codec.trim().lowercase()
            if (raw.isEmpty()) return true
            if (raw in AUDIO) return true
            val norm = normalizeAudioCodec(raw)
            if (norm in AUDIO) return true
            return when (norm) {
                "eac3", "eac3_joc" -> listOf("eac3", "eac3_joc", "ec-3", "ec+3", "e-ac-3").any { it in AUDIO }
                "ac3" -> listOf("ac3", "ac-3").any { it in AUDIO }
                "truehd" -> listOf("truehd", "mlp").any { it in AUDIO }
                "pcm" -> listOf("pcm", "pcm_s16le", "pcm_s24le", "pcm_bluray", "lpcm").any { it in AUDIO }
                else -> false
            }
        }

        /** `canHttpDirectPlay` for the Android client with the passthrough flag on (what `/play` always asks). */
        fun canNativeDirectPlay(meta: JSONObject, mediaIndex: Int, audioStreamId: String, subtitleStreamId: String): Boolean {
            val medias = PlexClient.asList(meta.opt("Media"))
            val media = medias.getOrNull(mediaIndex.coerceAtLeast(0)) ?: medias.firstOrNull() ?: JSONObject()
            val part = PlexClient.asList(media.opt("Part")).firstOrNull() ?: JSONObject()
            if (Js.str(Js.first(part.opt("id"), part.opt("key")) ?: "").trim().isEmpty()) return false
            val streams = PlexClient.asList(part.opt("Stream"))
            val subId = subtitleStreamId.replace(Regex("\\D"), "")
            if (subId.isNotEmpty()) {
                val sub = streams.firstOrNull { Js.str(it.opt("id")) == subId }
                if (sub != null && subtitleCodecNeedsBurn(sub.opt("codec"), "auto", true)) return false
            }
            val container = Js.str(Js.first(part.opt("container"), media.opt("container")) ?: "").lowercase()
            if (container !in CONTAINERS) return false
            val video = streams.firstOrNull { Js.number(it.opt("streamType")) == 1.0 } ?: JSONObject()
            val requested = audioStreamId.replace(Regex("\\D"), "")
            val audioStreams = streams.filter { Js.number(it.opt("streamType")) == 2.0 }
            val audio = (if (requested.isNotEmpty()) audioStreams.firstOrNull { Js.str(it.opt("id")).replace(Regex("\\D"), "") == requested } else null)
                ?: audioStreams.firstOrNull { it.opt("selected") == true || Js.number(it.opt("selected")) == 1.0 }
                ?: audioStreams.firstOrNull() ?: JSONObject()
            val vcodec = Js.str(Js.first(video.opt("codec"), media.opt("videoCodec")) ?: "").lowercase()
            val acodec = normalizeAudioCodec(Js.first(audio.opt("codec"), media.opt("audioCodec")) ?: "")
            val hasVideo = vcodec.isNotEmpty() || streams.any { Js.number(it.opt("streamType")) == 1.0 }
            if (hasVideo && vcodec.isNotEmpty() && vcodec !in VIDEO) return false
            if (acodec.isNotEmpty() && !profileAllowsAudio(acodec)) return false
            return true
        }

        fun clampPlayOffsetMs(offsetMs: Double, durationMs: Double): Long {
            val offset = maxOf(0.0, if (offsetMs.isNaN()) 0.0 else offsetMs)
            val duration = maxOf(0.0, if (durationMs.isNaN()) 0.0 else durationMs)
            if (offset < 5000) return 0
            if (duration != 0.0 && offset > maxOf(0.0, duration - 15000)) return 0
            return Math.floor(offset).toLong()
        }

        fun partStreamSelectionQuery(audioStreamId: String, subtitleStreamId: String): PlexQuery {
            val q = PlexQuery()
            val audio = audioStreamId.replace(Regex("\\D"), "")
            if (audio.isNotEmpty()) q.set("audioStreamID", audio)
            val sub = if (subtitleStreamId.startsWith("os:")) "" else subtitleStreamId.replace(Regex("\\D"), "")
            q.set("subtitleStreamID", sub.ifEmpty { "0" })
            q.set("allParts", "1")
            return q
        }

        fun isSidecarSubtitle(stream: JSONObject): Boolean {
            if (Js.str(stream.opt("location")).lowercase() == "external") return true
            val key = Js.str(stream.opt("key"))
            if (Regex("/library/parts/", RegexOption.IGNORE_CASE).containsMatchIn(key)) return false
            if (!Regex("/library/streams/", RegexOption.IGNORE_CASE).containsMatchIn(key)) return false
            val index = stream.opt("index")
            return Js.isNullish(index) || Js.str(index).trim().isEmpty()
        }
    }

    private val warmup = LiveTvTune(client, state, transport) { _, _, _ -> null }
    private fun s(v: Any?) = Js.str(v)
    private fun fail(m: String): Nothing = throw PlexHttpException(0, m)
    private fun enc(x: String) = URLEncoder.encode(x, "UTF-8").replace("+", "%20")
    private fun nul(v: Any?): Any = v ?: JSONObject.NULL
    private fun digits(v: String) = v.replace(Regex("\\D"), "")
    private fun pms(path: String, server: PlexServer, t: Int = 8000) = try { client.pms(path, server, t) } catch (_: Exception) { null }

    private fun serverIsLocal(server: PlexServer): Boolean {
        server.local?.let { return it }
        return try {
            val host = URI(server.uri).host.lowercase()
            val pd = Regex("^(\\d+-\\d+-\\d+-\\d+)\\.[a-f0-9]+\\.plex\\.direct$").find(host)
            val ip = if (pd != null) pd.groupValues[1].replace('-', '.') else host
            ip == "localhost" || PRIVATE_IPV4.containsMatchIn(ip)
        } catch (_: Exception) { false }
    }

    // ---- track choice ----

    private fun isTextSubtitle(stream: JSONObject) = !subtitleCodecNeedsBurn(stream.opt("codec"), settings.burnSubtitles, true)

    private fun pickAudioId(audio: List<JSONObject>, requested: String, language: String): String {
        val want = digits(requested)
        if (want.isNotEmpty() && audio.any { s(it.opt("id")) == want }) return want
        val lang = language.lowercase().trim()
        val langBase = lang.split(Regex("[-_]"))[0]
        fun matches(stream: JSONObject): Boolean {
            if (lang.isEmpty()) return true
            val blob = s(Js.first(stream.opt("languageTag"), stream.opt("languageCode"), stream.opt("language")) ?: "").lowercase()
            return blob == lang || blob.startsWith(langBase) || blob.contains(langBase)
        }
        val hit = if (lang.isNotEmpty()) audio.firstOrNull { matches(it) } else null
        if (hit != null && Js.truthy(hit.opt("id"))) return s(hit.opt("id"))
        val selected = audio.firstOrNull { it.opt("selected") == true || Js.number(it.opt("selected")) == 1.0 }
        return s(Js.first(selected?.opt("id"), audio.firstOrNull()?.opt("id")) ?: "")
    }

    private fun pickSubtitleId(subs: List<JSONObject>, requested: String?, mode: String): String {
        val text = subs.filter { isTextSubtitle(it) }
        if (requested != null) {
            val raw = requested.trim()
            if (raw.isEmpty() || raw == "0") return ""
            val want = digits(raw)
            if (want.isEmpty() || want == "0") return ""
            return if (subs.any { s(it.opt("id")) == want }) want else ""
        }
        if (mode == "off" || subs.isEmpty()) return ""
        val plexPick = subs.firstOrNull { it.opt("selected") == true || Js.number(it.opt("selected")) == 1.0 }
        if (plexPick != null && Js.truthy(plexPick.opt("id"))) return s(plexPick.opt("id"))
        fun forced(x: JSONObject) = x.opt("forced") == true || Js.number(x.opt("forced")) == 1.0
        if (mode == "forced") {
            val f = text.firstOrNull { forced(it) } ?: subs.firstOrNull { forced(it) }
            return if (f != null && Js.truthy(f.opt("id"))) s(f.opt("id")) else ""
        }
        val full = text.firstOrNull { !forced(it) } ?: subs.firstOrNull { !forced(it) }
        return s(Js.first(full?.opt("id"), text.firstOrNull()?.opt("id"), subs.firstOrNull()?.opt("id")) ?: "")
    }

    // ---- the stream address ----

    private class Chosen(val src: String, val mode: String, val media: JSONObject, val part: JSONObject?, val sessionId: String)

    private fun originUrl(server: PlexServer, pathAndQuery: String): String {
        // `new URL(path, `${server.uri}/`)` with the server address as written.
        val base = "${server.uri}/"
        val path = if (pathAndQuery.startsWith("/")) pathAndQuery else "/$pathAndQuery"
        return URI(base).resolve(path).toString()
    }

    private fun withParams(url: String, set: List<Pair<String, String>>): String {
        val query = PlexQuery.parse(url.substringAfter('?', ""))
        set.forEach { query.set(it.first, it.second) }
        return "${url.substringBefore('?')}?$query"
    }

    private fun playSrc(server: PlexServer, meta: JSONObject, mediaIndex: Int, qualityId: String, audioStreamId: String, subtitleStreamId: String,
                        offsetMs: Long, forceHls: Boolean, reuseSessionId: String): Chosen {
        val mapper = PlexItemMapper(server)
        val medias = PlexClient.asList(meta.opt("Media"))
        val media = medias.getOrNull(mediaIndex) ?: medias.firstOrNull() ?: JSONObject()
        val part = PlexClient.asList(media.opt("Part")).firstOrNull()
        val quality = QUALITIES.firstOrNull { it.id == qualityId }
        var audioId = digits(audioStreamId)
        val rawSub = subtitleStreamId
        val subtitleId = if (rawSub.startsWith("os:")) "" else digits(rawSub)
        val partStreams = PlexClient.asList(part?.opt("Stream"))
        val audioStreams = partStreams.filter { Js.number(it.opt("streamType")) == 2.0 }
        val selectedAudio = audioStreams.firstOrNull { it.opt("selected") == true || Js.number(it.opt("selected")) == 1.0 }
        var chosenAudio = (if (audioId.isNotEmpty()) audioStreams.firstOrNull { s(it.opt("id")) == audioId } else null) ?: selectedAudio ?: audioStreams.firstOrNull() ?: JSONObject()
        val passthrough = settings.audioPassthrough
        val reuse = reuseSessionId.trim()
        val session = if (SESSION_REUSE.matches(reuse)) reuse else newSession()
        val audioOnly = partStreams.none { Js.number(it.opt("streamType")) == 1.0 }
        val mappedSubs = mapper.mapStreams(part ?: JSONObject()).subtitles
        val subStream = if (subtitleId.isNotEmpty()) mappedSubs.firstOrNull { s(it.opt("id")) == subtitleId } else null
        val subCodec = SubtitleLabel.codecFromStream(subStream).ifEmpty { s(subStream?.opt("codec")) }
        val imageSub = subStream != null && isImageSubtitleCodec(subCodec)
        var burn = subtitleId.isNotEmpty() && subStream != null && subtitleCodecNeedsBurn(subCodec, settings.burnSubtitles, true)
        fun capsFor(id: String) = canNativeDirectPlay(meta, mediaIndex, id, subtitleId)
        var capsOk = capsFor(audioId)
        if (!capsOk && !passthrough) {
            val alt = audioStreams.firstOrNull { val id = digits(s(it.opt("id"))); id.isNotEmpty() && capsFor(id) }
            if (alt != null && Js.truthy(alt.opt("id"))) { audioId = digits(s(alt.opt("id"))); chosenAudio = alt; capsOk = true }
        }
        val analysed = s(chosenAudio.opt("canNormalizeLoudness")).lowercase() in listOf("1", "true")
        val dialog = !audioOnly && settings.boostDialog
        val loudness = !audioOnly && settings.normalizeLoudness && analysed
        val enhanced = dialog || loudness
        val direct = !forceHls && !burn && capsOk && Js.truthy(part?.opt("key")) && !enhanced && (audioOnly || quality == null || quality.id == "original")
        if (!direct && imageSub && subtitleId.isNotEmpty()) burn = true
        val metaKey = s(meta.opt("key"))
        val metadataPath = if (metaKey.startsWith("/")) metaKey.substringBefore('?') else "/library/metadata/${enc(s(meta.opt("ratingKey")))}"
        val clientId = state.clientId()
        if (direct && part != null) {
            val rawKey = s(part.opt("key"))
            val identity = listOf("X-Plex-Client-Identifier" to clientId, "X-Plex-Product" to "StreamPilot", "X-Plex-Platform" to "Android",
                "X-Plex-Device" to "Android TV", "X-Plex-Session-Identifier" to session, "session" to session)
            if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(rawKey)) {
                var url = rawKey
                if (PlexQuery.parse(url.substringAfter('?', "")).get("X-Plex-Token").isNullOrEmpty()) url = withParams(url, listOf("X-Plex-Token" to server.accessToken))
                return Chosen(withParams(url, identity), "directPlay", media, part, session)
            }
            val url = withParams(originUrl(server, rawKey), listOf("X-Plex-Token" to server.accessToken) + identity)
            return Chosen(url, "directPlay", media, part, session)
        }
        val offsetSec = maxOf(0L, offsetMs / 1000)
        val mediaIdx = medias.indexOfFirst { it === media }.let { if (it >= 0) it else 0 }
        val params = ArrayList<Pair<String, String>>()
        fun p(k: String, v: String) { params.add(k to v) }
        if (audioOnly) {
            val audioOk = true
            p("hasMDE", "1"); p("path", metadataPath); p("mediaIndex", mediaIdx.toString()); p("partIndex", "0"); p("protocol", "hls"); p("fastSeek", "1")
            p("directPlay", "0"); p("directStream", if (audioOk) "1" else "0"); p("directStreamAudio", if (audioOk) "1" else "0")
            p("audioCodec", if (audioOk) s(Js.first(chosenAudio.opt("codec")) ?: "mp3") else "aac"); p("session", session)
            if (offsetSec > 0) p("offset", offsetSec.toString())
            if (audioId.isNotEmpty()) p("audioStreamID", audioId)
            p("X-Plex-Platform", "Android"); p("X-Plex-Client-Identifier", clientId); p("X-Plex-Product", "StreamPilot"); p("X-Plex-Device", "Android TV")
            p("X-Plex-Session-Identifier", session); p("X-Plex-Token", server.accessToken); p("access_token", server.accessToken)
            return Chosen(withParams(originUrl(server, "/music/:/transcode/universal/start.m3u8"), params), "transcode", media, part ?: JSONObject(), session)
        }
        p("hasMDE", "1"); p("path", metadataPath); p("mediaIndex", mediaIdx.toString()); p("partIndex", "0"); p("protocol", "hls"); p("fastSeek", "1")
        p("directPlay", "0"); p("directStream", if (burn || (quality != null && quality.id != "original")) "0" else "1"); p("directStreamAudio", "1")
        p("audioCodec", if (enhanced) "eac3,ac3,${LiveTvTune.NATIVE_COPY_AUDIO_CODECS}" else LiveTvTune.NATIVE_COPY_AUDIO_CODECS)
        if (dialog) p("boostDialog", "1")
        if (loudness) p("normalizeLoudness", "1")
        p("subtitleSize", if (burn || subtitleId.isNotEmpty()) "100" else "0")
        p("subtitles", if (burn) "burn" else if (subtitleId.isNotEmpty()) "auto" else "none")
        p("advancedSubtitles", if (burn) "burn" else if (subtitleId.isNotEmpty()) "auto" else "none")
        p("session", session)
        if (offsetSec > 0) p("offset", offsetSec.toString())
        if (audioId.isNotEmpty()) p("audioStreamID", audioId)
        p("subtitleStreamID", subtitleId.ifEmpty { "0" }); p("audioBoost", settings.audioBoost.toString())
        p("videoQuality", (quality?.videoQuality ?: 100).toString()); p("videoResolution", quality?.videoResolution ?: "3840x2160")
        p("maxVideoBitrate", (quality?.maxVideoBitrate ?: 200000).toString())
        p("X-Plex-Platform", "Android"); p("X-Plex-Client-Identifier", clientId); p("X-Plex-Product", "StreamPilot"); p("X-Plex-Device", "Android TV")
        p("X-Plex-Session-Identifier", session); p("X-Plex-Token", server.accessToken); p("access_token", server.accessToken)
        return Chosen(withParams(originUrl(server, "/video/:/transcode/universal/start.m3u8"), params), "transcode", media, part ?: JSONObject(), session)
    }

    /** Save the audio / subtitle pick on the part so the transcoder burns the right subtitle; best effort. */
    private fun selectPartStreams(server: PlexServer, part: JSONObject?, audio: String, subtitle: String) {
        val partId = digits(s(part?.opt("id")))
        if (partId.isEmpty()) return
        try {
            val query = partStreamSelectionQuery(audio, subtitle)
            query.set("X-Plex-Token", server.accessToken)
            sender.send("PUT", "${server.uri.trimEnd('/')}/library/parts/$partId?$query", PlexHeaders.build(state.clientId(), server.accessToken), 4000)
        } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
    }

    private fun metadata(key: String, server: PlexServer): JSONObject? = try { items.metadata(key, server) } catch (_: Exception) { null }

    private fun allLeavesFirst(key: String, server: PlexServer): String? {
        val data = pms("/library/metadata/${enc(key)}/allLeaves?includeUserState=1&X-Plex-Container-Size=500", server)
        return PlexItemMapper(server).mapList(data).let { a -> if (a.length() > 0) a.getJSONObject(0) else null }?.opt("ratingKey")?.let { s(it) }?.takeIf { it.isNotEmpty() }
    }

    fun play(key: String, query: Map<String, String>): JSONObject {
        val server = items.resolveServer(query["server"], key) ?: fail("No Plex server selected")
        val mapper = PlexItemMapper(server)
        var meta = metadata(key, server) ?: fail("This title cannot be played.")
        val seed = s(mapper.mapItem(meta).opt("type"))
        if (seed == "show" || seed == "season") {
            items.resolvePlayableEpisode(key, server, seed)?.opt("ratingKey")?.let { rk -> if (Js.truthy(rk)) meta = items.metadata(s(rk), server) }
        } else if (seed == "album" || seed == "artist") {
            allLeavesFirst(key, server)?.let { meta = items.metadata(it, server) }
        }
        val mediaIndex = Js.number(query["mediaIndex"] ?: 0).let { if (it.isNaN()) 0 else it.toInt() }
        val away = !serverIsLocal(server) || mobileData
        val preferred = if (away && settings.remoteQualityId.isNotEmpty()) settings.remoteQualityId else settings.defaultQualityId
        val qualityId = (query["qualityId"].orEmpty().ifEmpty { preferred }).ifEmpty { "original" }
        val medias = PlexClient.asList(meta.opt("Media"))
        val media = medias.getOrNull(mediaIndex) ?: medias.firstOrNull()
        val part = PlexClient.asList(media?.opt("Part")).firstOrNull() ?: JSONObject()
        val streams = mapper.mapStreams(part)
        val requestedAudio = query["audioStreamId"].orEmpty().ifEmpty { query["audioStreamID"].orEmpty() }
        val audioStreamId = pickAudioId(streams.audio, requestedAudio, settings.audioLanguage)
        val requestedSub = if (query.containsKey("subtitleStreamId") || query.containsKey("subtitleStreamID")) (query["subtitleStreamId"] ?: query["subtitleStreamID"] ?: "") else null
        val subtitleStreamId = pickSubtitleId(streams.subtitles, requestedSub, settings.subtitleMode)
        val offsetQuery = query["offsetMs"]
        val duration = Js.number(meta.opt("duration")).let { if (it.isNaN()) 0.0 else it }
        val exactClip = s(meta.opt("type")) == "clip" && offsetQuery != null
        fun num(v: Any?) = Js.number(v).let { if (it.isNaN()) 0.0 else it }
        val viewOffset = num(meta.opt("viewOffset")).takeIf { it != 0.0 } ?: run {
            val raw = Js.first(meta.opt("UserState"), meta.opt("userState"))
            val user = if (raw is JSONArray) raw.optJSONObject(0) else raw as? JSONObject
            num(Js.first(user?.opt("viewOffset"), user?.opt("viewOffsetMs")) ?: 0)
        }
        val offsetMs: Long = if (exactClip) {
            val asked = num(offsetQuery)
            maxOf(0.0, minOf(asked, if (duration > 2000) duration - 2000 else asked)).toLong()
        } else clampPlayOffsetMs((if (offsetQuery != null) num(offsetQuery) else viewOffset)
            .let { if (it == com.servermanagerportal.mediaplayer.PlayerLauncher.ADDED_MARK_MS.toDouble()) 0.0 else it }, duration)
        val playKey = s(Js.first(meta.opt("ratingKey")) ?: key)
        val chosen = playSrc(server, meta, mediaIndex, if (qualityId == "auto") "original" else qualityId, audioStreamId, subtitleStreamId, offsetMs,
            query["delivery"] == "hls", query["sessionId"].orEmpty().trim())
        if (chosen.mode == "transcode") {
            val sent = PlexQuery.parse(chosen.src.substringAfter('?', ""))
            selectPartStreams(server, chosen.part, sent.get("audioStreamID").orEmpty(), sent.get("subtitleStreamID").orEmpty())
            warmup.kickTranscodeStart(server, chosen.src)
        } else {
            background { selectPartStreams(server, chosen.part, audioStreamId, subtitleStreamId) }
        }
        val item = mapper.mapItem(meta)
        if (Js.truthy(item.opt("ratingKey"))) ItemService.remember(s(item.opt("ratingKey")), server.id)
        fun pos(v: Any?) = Js.number(v).let { if (it.isNaN() || it <= 0) JSONObject.NULL else Js.json(it) }
        val m = chosen.media
        val source = JSONObject().put("videoCodec", if (Js.truthy(m.opt("videoCodec"))) s(m.opt("videoCodec")) else JSONObject.NULL)
            .put("audioCodec", if (Js.truthy(m.opt("audioCodec"))) s(m.opt("audioCodec")) else JSONObject.NULL)
            .put("container", if (Js.truthy(m.opt("container"))) s(m.opt("container")) else JSONObject.NULL)
            .put("width", pos(m.opt("width"))).put("height", pos(m.opt("height")))
            .put("videoResolution", if (Js.truthy(m.opt("videoResolution"))) s(m.opt("videoResolution")) else JSONObject.NULL)
            .put("bitrate", pos(m.opt("bitrate")))
        val audioTracks = streams.audio.map { st ->
            JSONObject().put("id", s(st.opt("id")))
                .put("label", s(Js.first(st.opt("displayTitle"), st.opt("language"), st.opt("codec")) ?: "Audio"))
                .put("language", nul(Js.first(st.opt("language")))).put("languageTag", nul(Js.first(st.opt("languageTag"), st.opt("languageCode"))))
                .put("codec", nul(Js.first(st.opt("codec")))).put("channels", if (Js.truthy(st.opt("channels"))) Js.json(num(st.opt("channels"))) else JSONObject.NULL)
                .put("selected", s(st.opt("id")) == audioStreamId)
        }
        val muxed = streams.subtitles.filter { !isSidecarSubtitle(it) }
        val subtitles = streams.subtitles.mapIndexed { i, st ->
            val sidecar = isSidecarSubtitle(st)
            var url = ""
            if (sidecar && Js.truthy(st.opt("key"))) {
                try {
                    val key2 = s(st.opt("key"))
                    val base = if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(key2)) key2 else originUrl(server.copy(uri = server.uri.trimEnd('/')), key2)
                    url = if (PlexQuery.parse(base.substringAfter('?', "")).get("X-Plex-Token").isNullOrEmpty()) withParams(base, listOf("X-Plex-Token" to server.accessToken)) else withParams(base, emptyList())
                } catch (_: Exception) { url = "" }
            }
            JSONObject().put("id", s(Js.first(st.opt("id"), st.opt("index")) ?: "sub-$i")).put("label", SubtitleLabel.trackLabel(st))
                .put("language", nul(Js.first(st.opt("language")))).put("languageTag", nul(Js.first(st.opt("languageTag"), st.opt("languageCode"))))
                .put("codec", nul(Js.first(st.opt("codec")))).put("forced", st.opt("forced") == true || Js.number(st.opt("forced")) == 1.0)
                .put("selected", s(st.opt("id")) == subtitleStreamId)
                .put("embeddedOrdinal", if (sidecar) JSONObject.NULL else muxed.indexOfFirst { it === st })
                .put("url", url)
        }
        val partId = digits(s(part.opt("id")))
        val qualities = JSONArray(QUALITIES.map { JSONObject().put("id", it.id).put("label", it.label).put("videoResolution", it.videoResolution).put("maxVideoBitrate", it.maxVideoBitrate).put("videoQuality", it.videoQuality) })
        return JSONObject().put("sessionId", chosen.sessionId.ifEmpty { "smp-$playKey" }).put("item", item).put("src", chosen.src).put("offsetMs", offsetMs)
            .put("qualities", qualities).put("qualityId", if (qualityId == "auto") "original" else qualityId)
            .put("canDirectPlay", chosen.mode == "directPlay").put("canCopyOriginal", true).put("source", source)
            .put("audioTracks", JSONArray(audioTracks)).put("audioStreamId", if (audioStreamId.isNotEmpty()) audioStreamId else JSONObject.NULL)
            .put("subtitles", JSONArray(subtitles)).put("subtitleStreamId", if (subtitleStreamId.isNotEmpty()) subtitleStreamId else JSONObject.NULL)
            .put("mediaIndex", mediaIndex).put("versions", item.opt("versions")).put("markers", item.opt("markers")).put("playbackMode", chosen.mode)
            .put("previewThumbTemplate", if (partId.isEmpty()) JSONObject.NULL else nul(PlexImages.imageUrl(server, "/library/parts/$partId/indexes/sd/__OFFSET__", 480, 270, original = true)))
            .put("client", "android")
    }

    /**
     * `GET /download-source/{key}`: where a download copy comes from. Original quality is the file's own direct-play address;
     * a smaller one is a progressive transcode PMS has agreed to start (a few parameter mixes are tried, the first that answers
     * 2xx wins). Returns the address, the request headers, the file name and the size the downloader shows.
     */
    fun downloadSource(key: String, query: Map<String, String>): JSONObject {
        val server = items.resolveServer(query["server"], key)
        val mapper = PlexItemMapper(server)
        val meta = metadata(key, server ?: fail("This title cannot be downloaded.")) ?: fail("This title cannot be downloaded.")
        val seed = mapper.mapItem(meta)
        if (s(seed.opt("type")) == "show" || s(seed.opt("type")) == "season") fail("Download an episode, not the whole series.")
        val mediaIndex = Js.number(query["mediaIndex"] ?: 0).let { if (it.isNaN()) 0 else Math.max(0.0, Math.floor(it)).toInt() }
        val medias = PlexClient.asList(meta.opt("Media"))
        val media = medias.getOrNull(mediaIndex) ?: medias.firstOrNull() ?: JSONObject()
        val part = PlexClient.asList(media.opt("Part")).firstOrNull()
        if (part == null || !Js.truthy(part.opt("key"))) fail("No downloadable media file for this title.")
        val smaller = QUALITIES.firstOrNull { it.id == query["quality"].orEmpty() && it.id != "original" }
        val chosen = if (smaller != null) null else playSrc(server, meta, mediaIndex, "original", "", "", 0, false, "")
        if (smaller == null && (chosen!!.mode != "directPlay" || chosen.src.isEmpty())) fail("No downloadable media file for this title.")
        val rawFile = s(Js.first(part.opt("file"), seed.opt("title")) ?: "").ifEmpty { "plex-$key" }
        val baseName = rawFile.split(Regex("[/\\\\]")).lastOrNull().orEmpty().ifEmpty { "plex-$key" }
        val container = s(Js.first(part.opt("container"), media.opt("container")) ?: "").replace(Regex("[^\\w]+"), "").ifEmpty { "bin" }
        var fileName = if (Regex("\\.[a-z0-9]{2,5}$", RegexOption.IGNORE_CASE).containsMatchIn(baseName)) baseName else "$baseName.$container"
        var downloadUrl = chosen?.src ?: ""
        var bytes = Js.number(Js.first(part.opt("size"), media.opt("size")) ?: 0).let { if (it.isNaN()) 0.0 else it }
        if (smaller != null) {
            val session = "smp-dl-${java.lang.Long.toString(System.currentTimeMillis(), 36)}-${java.lang.Long.toString((Math.random() * 2176782336L).toLong(), 36).padStart(6, '0').take(6)}"
            val metaKey = s(meta.opt("key"))
            val metaPath = if (metaKey.startsWith("/")) metaKey.substringBefore('?') else "/library/metadata/${enc(key)}"
            val params = linkedMapOf(
                "hasMDE" to "1", "path" to metaPath, "mediaIndex" to mediaIndex.toString(), "partIndex" to "0", "protocol" to "http",
                "directPlay" to "0", "directStream" to "0", "directStreamAudio" to "0", "videoCodec" to "h264", "audioCodec" to "aac",
                "maxAudioChannels" to "2", "subtitles" to "none", "subtitleSize" to "0", "advancedSubtitles" to "none",
                "videoQuality" to smaller.videoQuality.toString(), "videoResolution" to smaller.videoResolution,
                "maxVideoBitrate" to smaller.maxVideoBitrate.toString(), "session" to session,
                "X-Plex-Platform" to "Chrome", "X-Plex-Client-Identifier" to state.clientId(), "X-Plex-Product" to "StreamPilot",
                "X-Plex-Device" to "Android", "X-Plex-Session-Identifier" to session,
                "X-Plex-Token" to server.accessToken, "access_token" to server.accessToken,
            )
            fun loose(p: Map<String, String>) = p.filterKeys { it !in listOf("hasMDE", "videoCodec", "directStreamAudio", "advancedSubtitles") } + mapOf("directStream" to "1", "fastSeek" to "1")
            val base = server.uri.trimEnd('/')
            val variants = listOf<Pair<String, (Map<String, String>) -> Map<String, String>>>(
                "mkv" to { it }, "mp4" to { it }, "mp4" to ::loose, "mkv" to ::loose,
            )
            var accepted = ""
            var lastReason = ""
            for ((ext, tweak) in variants) {
                val query1 = PlexQuery()
                tweak(params).forEach { (k, v) -> query1.set(k, v) }
                val candidate = "$base/video/:/transcode/universal/start.$ext?$query1"
                try {
                    val decision = PlexQuery()
                    PlexQuery.parse(candidate.substringAfter('?')).let { q -> tweak(params).forEach { (k, v) -> if (k != "X-Plex-Token" && k != "access_token") decision.set(k, v) } }
                    pms("/video/:/transcode/universal/decision?$decision", server, 8000)
                } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
                val (status, text) = try { probe(candidate, mapOf("Accept" to "*/*", "X-Plex-Token" to server.accessToken), 20000) } catch (e: Exception) { 0 to (e.message ?: "No answer from Plex") }
                if (status in 200..299) { accepted = candidate; break }
                lastReason = if (status == 0) lastReason.ifEmpty { text.ifEmpty { "No answer from Plex" } } else "Plex answered $status" + if (text.isNotEmpty()) ": ${text.replace(Regex("<[^>]*>"), " ").trim().take(120)}" else ""
            }
            if (accepted.isEmpty()) fail("Your Plex server would not make a smaller copy (${lastReason.ifEmpty { "no reason given" }}). Try Original quality.")
            downloadUrl = accepted
            fileName = "${baseName.replace(Regex("\\.[a-z0-9]{2,5}$", RegexOption.IGNORE_CASE), "")} (${smaller.id.split("-")[0]}p).mkv"
            val seconds = Js.number(Js.first(media.opt("duration"), meta.opt("duration")) ?: 0).let { if (it.isNaN()) 0.0 else it } / 1000.0
            val estimate = if (seconds > 0) Math.round(seconds * ((smaller.maxVideoBitrate + 128) * 1000.0) / 8).toDouble() else 0.0
            bytes = if (estimate > 0 && bytes > 0) Math.min(estimate, bytes) else estimate
        }
        val headers = JSONObject().put("Accept", "*/*").put("Accept-Encoding", "identity").put("X-Plex-Token", server.accessToken)
            .put("X-Plex-Client-Identifier", state.clientId()).put("X-Plex-Product", "StreamPilot").put("X-Plex-Platform", "Android").put("X-Plex-Device", "Android")
        return JSONObject().put("url", downloadUrl).put("headers", headers).put("fileName", fileName).put("bytes", Js.json(bytes))
            .put("ratingKey", s(Js.first(seed.opt("ratingKey")) ?: key)).put("title", s(Js.first(seed.opt("title")) ?: "").ifEmpty { "Download" })
            .put("type", s(Js.first(seed.opt("type")) ?: "").ifEmpty { "movie" }).put("thumb", nul(Js.first(seed.opt("thumb"))))
            .put("serverId", server.id).put("plexGuid", nul(Js.first(seed.opt("plexGuid"))))
    }
}

/** A GET that reads only the status (and the start of an error body) and then drops the connection, so a transcode that starts is not downloaded. */
object HttpProbe {
    fun status(url: String, headers: Map<String, String>, timeoutMs: Int): Pair<Int, String> {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        try {
            c.requestMethod = "GET"; c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.useCaches = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            val code = c.responseCode
            val text = if (code in 200..299) "" else (c.errorStream?.let { String(it.readBytes().take(200).toByteArray()) } ?: "")
            return code to text
        } finally {
            c.disconnect()
        }
    }
}
