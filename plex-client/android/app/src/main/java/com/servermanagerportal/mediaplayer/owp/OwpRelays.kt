package com.servermanagerportal.mediaplayer.owp

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.FutureTask

/** One relay of a relay list (SPEC.md 5.2): which room codes it owns and where its WebSocket is. */
class RelayInfo(val id: String, val name: String, val url: String, val prefixes: String) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("prefixes", prefixes)
}

/** Reading and checking a relay list (a Kotlin port of relaylist.js and public-relays.js, SDK 1.1.0). */
object OwpRelayList {
    /** The list compiled into the SDK (a copy of openwatch.party/relays.json). */
    const val PUBLIC_JSON = """{"relays":[
        {"id":"na","name":"North America","url":"wss://na.relay.openwatch.party/v1/ws","prefixes":"2345678"},
        {"id":"eu","name":"Europe","url":"wss://eu.relay.openwatch.party/v1/ws","prefixes":"9ABCDEF"},
        {"id":"asia","name":"Asia","url":"wss://asia.relay.openwatch.party/v1/ws","prefixes":"GHJKMNP"}]}"""

    private val ID = Regex("[a-z0-9][a-z0-9-]{0,31}")

    /** The relays of a list document, or null when it is invalid (an invalid list is rejected whole; unknown members are ignored). */
    fun parse(doc: Any?): List<RelayInfo>? {
        if (doc !is JSONObject) return null
        val items = doc.opt("relays") as? JSONArray ?: return null
        if (items.length() == 0) return null
        val ids = HashSet<String>()
        val owned = HashSet<Int>()
        val out = ArrayList<RelayInfo>()
        for (n in 0 until items.length()) {
            val item = items.opt(n) as? JSONObject ?: return null
            val id = item.opt("id") as? String ?: return null
            if (!ID.matches(id) || !ids.add(id)) return null
            val name = item.opt("name") as? String ?: return null
            if (OwpText.check(name, 64) != null) return null
            val url = item.opt("url") as? String ?: return null
            if (!validUrl(url, false)) return null
            val prefixes = item.opt("prefixes") as? String ?: return null
            if (prefixes.isEmpty()) return null
            var i = 0
            while (i < prefixes.length) {
                val cp = prefixes.codePointAt(i)
                i += Character.charCount(cp)
                if (cp > 0xFFFF || RoomCode.ALPHABET.indexOf(cp.toChar()) < 0 || !owned.add(cp)) return null
            }
            out.add(RelayInfo(id, name, url, prefixes))
        }
        return out
    }

    /** A relay `url` (SDK.md 3.2): `wss://` (or `ws://` when allowed), a non-empty host, a path ending in `/v1/ws`, only printable ASCII besides `?` and `#`. */
    fun validUrl(url: String, allowWs: Boolean): Boolean {
        val rest = when {
            url.startsWith("wss://") -> url.substring(6)
            allowWs && url.startsWith("ws://") -> url.substring(5)
            else -> return false
        }
        for (ch in rest) if (ch < '!' || ch > '~' || ch == '?' || ch == '#') return false
        return rest.endsWith("/v1/ws") && rest.indexOf('/') > 0
    }
}

/**
 * One relay list and its refresh schedule (relays.js): [public] starts from the compiled-in list and refreshes from
 * `https://openwatch.party/relays.json` only; [at] is one self-hosted relay that is never fetched.
 */
class OwpRelays private constructor(
    list: List<RelayInfo>,
    private val httpGet: ((String) -> String)?,
    private val clock: () -> Long,
    private val runner: (() -> Unit) -> Unit = { work -> Thread(work, "owp-relays").apply { isDaemon = true; start() } },
) {
    @Volatile var list: List<RelayInfo> = list
        private set
    private var lastRefresh: Long? = null
    private var background = false

    /** The relay that owns a room code, or null for an invalid code or a first symbol no relay owns. */
    fun relayFor(code: String): RelayInfo? = try {
        RoomCode.route(RoomCode.normalize(code), list) { it.prefixes }
    } catch (e: PartyException) { null }

    /** One GET of the public source. False when it gave no valid list (the list then stays as it was); true and nothing done on [at]. Blocks: call it off the main thread. */
    fun refresh(): Boolean {
        val get = httpGet ?: return true
        val parsed = try { OwpRelayList.parse(OwpJson.parse(guarded(get, SOURCE))) } catch (e: Exception) { return false } ?: return false
        synchronized(this) { list = parsed; lastRefresh = clock() }
        return true
    }

    /** [refresh] on [runner] (a thread by default), then [done] with its answer. */
    fun refreshAsync(done: (Boolean) -> Unit) { runner { done(refresh()) } }

    /** A party connected: refresh in the background once per process, then daily. */
    fun connected() {
        if (httpGet == null) return
        synchronized(this) {
            val last = lastRefresh
            val due = last == null || clock() - last >= REFRESH_AFTER_MS
            if (!due || background) return
            background = true
        }
        runner { try { refresh() } finally { synchronized(this) { background = false } } }
    }

    companion object {
        const val SOURCE = "https://openwatch.party/relays.json"
        const val HTTP_TIMEOUT_MS = 5000L
        const val MAX_BODY_BYTES = 65_536
        const val REFRESH_AFTER_MS = 24L * 60 * 60 * 1000

        private fun monotonicMs() = System.nanoTime() / 1_000_000

        fun public(httpGet: (String) -> String = ::fetchText, clock: () -> Long = ::monotonicMs, runner: ((() -> Unit) -> Unit)? = null): OwpRelays {
            val list = OwpRelayList.parse(OwpJson.parse(OwpRelayList.PUBLIC_JSON))!!
            return if (runner == null) OwpRelays(list, httpGet, clock) else OwpRelays(list, httpGet, clock, runner)
        }

        /** One self-hosted relay by its base URL (`https://relay.example.com`, `http://192.168.1.5:8080/owp`). Throws `invalid_message`. */
        fun at(baseUrl: String): OwpRelays {
            var base = baseUrl
            while (base.endsWith("/")) base = base.dropLast(1)
            val secure = base.startsWith("https://")
            val hostAt = if (secure) 8 else if (base.startsWith("http://")) 7 else -1
            if (hostAt < 0 || hostAt >= base.length || base[hostAt] in "/?#") throw PartyException("invalid_message", "not an http(s) base URL: $baseUrl")
            val url = (if (secure) "wss://" + base.substring(8) else "ws://" + base.substring(7)) + "/v1/ws"
            if (!OwpRelayList.validUrl(url, !secure)) throw PartyException("invalid_message", "not a relay base URL: $baseUrl")
            return OwpRelays(listOf(RelayInfo("custom", base, url, RoomCode.ALPHABET)), null, ::monotonicMs)
        }

        /** The GET of SDK.md 3.4: given up after 5 s even when [get] ignores its deadline, at most 65536 bytes of body. Throws on any failure. */
        internal fun guarded(get: (String) -> String, url: String): String {
            val task = FutureTask<String> { get(url) }
            Thread(task, "owp-http").apply { isDaemon = true; start() }
            val body = try { task.get(HTTP_TIMEOUT_MS, TimeUnit.MILLISECONDS) } catch (e: TimeoutException) { task.cancel(true); throw IOException("no answer from $url in $HTTP_TIMEOUT_MS ms") }
            if (body.length > MAX_BODY_BYTES || body.toByteArray(Charsets.UTF_8).size > MAX_BODY_BYTES) throw IOException("the answer from $url is over $MAX_BODY_BYTES bytes")
            return body
        }

        /** The default fetcher: no redirects, 200 only, body read up to the limit, strict UTF-8. */
        fun fetchText(url: String): String {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = HTTP_TIMEOUT_MS.toInt()
                c.readTimeout = HTTP_TIMEOUT_MS.toInt()
                if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode} from $url")
                val out = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                c.inputStream.use { ins ->
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        if (out.size() > MAX_BODY_BYTES) throw IOException("the answer from $url is over $MAX_BODY_BYTES bytes")
                    }
                }
                return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(out.toByteArray())).toString()
            } finally { c.disconnect() }
        }
    }
}
