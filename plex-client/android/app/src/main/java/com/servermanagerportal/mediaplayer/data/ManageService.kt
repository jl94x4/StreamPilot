package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64

/** Sends a request with a raw body (the artwork upload). Throws [PlexHttpException] on a non-2xx status. */
fun interface PlexBodySender {
    fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int)
}

class HttpUrlBodySender : PlexBodySender {
    override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray, timeoutMs: Int) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = timeoutMs
            c.readTimeout = timeoutMs
            c.useCaches = false
            c.doOutput = true
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body) }
            val status = c.responseCode
            if (status !in 200..299) {
                val text = (c.errorStream ?: c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
                throw PlexHttpException(status, plexErrorMessage(status, text))
            }
        } finally {
            c.disconnect()
        }
    }
}

/**
 * The Manage menu of plexDirect.ts (`/item/{key}/manage/{action}`): analyze, artwork, edit fields, match / unmatch and
 * play history. Plex refuses all of it for anyone who is not the server's owner or an admin; that refusal is the error.
 */
class ManageService(
    private val client: PlexClient,
    private val state: PlexState,
    private val transport: PlexTransport,
    private val sender: PlexSender,
    private val bodySender: PlexBodySender = HttpUrlBodySender(),
) {
    private val items = ItemService(client, state, transport, { emptyList() })
    private val ok get() = JSONObject().put("ok", true)

    private class Kind(val list: String, val pick: String, val w: Int, val h: Int, val original: Boolean)
    private val kinds = mapOf(
        "poster" to Kind("posters", "poster", 240, 360, false),
        "art" to Kind("arts", "art", 400, 225, false),
        "logo" to Kind("clearLogos", "clearLogo", 360, 140, true),
    )

    private fun fail(message: String): Nothing = throw PlexHttpException(0, message)
    private fun s(v: Any?) = Js.str(v)
    private fun enc(x: String) = URLEncoder.encode(x, "UTF-8").replace("+", "%20")

    private class Call(val server: PlexServer, val base: String, val headers: Map<String, String>)

    private fun url(c: Call, path: String, params: List<Pair<String, String>>): String {
        val query = PlexQuery()
        params.forEach { query.set(it.first, it.second) }
        query.set("X-Plex-Token", c.server.accessToken)
        return "${c.base.trimEnd('/')}$path?$query"
    }

    private fun read(c: Call, path: String, params: List<Pair<String, String>> = emptyList(), timeoutMs: Int = 20000): JSONObject? =
        transport.get(url(c, path, params), c.headers, timeoutMs)?.let { try { JSONObject(it) } catch (_: Exception) { null } }

    private fun write(c: Call, method: String, path: String, params: List<Pair<String, String>> = emptyList()) =
        sender.send(method, url(c, path, params), c.headers, 20000)

    private fun containerList(data: JSONObject?, name: String) = PlexClient.asList(data?.optJSONObject("MediaContainer")?.opt(name))

    private fun img(server: PlexServer, path: String, w: Int, h: Int, crop: Boolean = true, original: Boolean = false) =
        PlexImages.imageUrl(server, path, w, h, crop = crop, original = original) ?: ""

    fun manage(rawKey: String, action: String, method: String, query: Map<String, String>, body: JSONObject): JSONObject {
        val key = URLDecoder.decode(rawKey.replace("+", "%2B"), "UTF-8").replace(Regex("^\\d+::"), "").replace(Regex("\\D"), "")
        if (key.isEmpty()) fail("Invalid title.")
        val wanted = query["server"].orEmpty().ifEmpty { s(body.opt("serverId")) }
        val server = items.resolveServer(wanted, key) ?: fail("No Plex server selected")
        val c = Call(server, if (server.uri.endsWith("/")) server.uri else "${server.uri}/", PlexHeaders.build(state.clientId(), server.accessToken))
        val get = method.uppercase() == "GET"
        when (action) {
            "analyze" -> if (!get) { write(c, "PUT", "/library/metadata/$key/analyze"); HomeLoader.clearCaches(); return ok }
            "artwork" -> return artwork(c, key, get, query, body)
            "fields" -> return fields(c, key, get, body)
            "matches" -> return matches(c, key, query)
            "match" -> if (!get) {
                val guid = s(body.opt("guid")).trim()
                if (guid.isEmpty()) fail("Nothing chosen.")
                val params = arrayListOf("guid" to guid, "name" to s(body.opt("name")))
                if (Regex("^\\d{4}$").matches(s(body.opt("year")))) params.add("year" to s(body.opt("year")))
                write(c, "PUT", "/library/metadata/$key/match", params)
                HomeLoader.clearCaches()
                return ok
            }
            "unmatch" -> if (!get) { write(c, "PUT", "/library/metadata/$key/unmatch"); HomeLoader.clearCaches(); return ok }
            "history" -> return history(c, key)
        }
        fail("Unknown action.")
    }

    private fun artwork(c: Call, key: String, get: Boolean, query: Map<String, String>, body: JSONObject): JSONObject {
        val kind = kinds[query["kind"].orEmpty().ifEmpty { s(Js.first(body.opt("kind")) ?: "poster") }] ?: kinds.getValue("poster")
        if (get) {
            val data = read(c, "/library/metadata/$key/${kind.list}")
            val rows = containerList(data, "Metadata").map { row ->
                val source = s(Js.first(row.opt("thumb"), row.opt("key")) ?: "")
                JSONObject().put("id", s(Js.first(row.opt("ratingKey"), row.opt("key")) ?: ""))
                    .put("thumb", img(c.server, source, kind.w, kind.h, crop = false, original = kind.original))
                    .put("full", img(c.server, source, 0, 0, crop = false, original = true))
                    .put("provider", s(row.opt("provider")))
                    .put("selected", row.opt("selected") == true || s(row.opt("selected")) == "1")
            }.filter { it.getString("id").isNotEmpty() && it.getString("thumb").isNotEmpty() }
            return JSONObject().put("items", JSONArray(rows))
        }
        val pickId = s(body.opt("id")).trim()
        val addUrl = s(body.opt("url")).trim()
        val upload = s(body.opt("data"))
        if (upload.isNotEmpty()) {
            if (upload.length > 14_000_000) fail("That image is too large (8 MB max).")
            val bytes = try { Base64.getMimeDecoder().decode(upload) } catch (_: Exception) { fail("The string to be decoded is not correctly encoded.") }
            val mime = s(body.opt("contentType")).let { if (Regex("^image/(jpeg|png|webp)$").matches(it)) it else "image/jpeg" }
            bodySender.send("POST", url(c, "/library/metadata/$key/${kind.list}", emptyList()), c.headers + ("Content-Type" to mime), bytes, 60000)
        } else if (addUrl.isNotEmpty()) {
            if (!Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(addUrl)) fail("Enter a full web address (https://...).")
            write(c, "POST", "/library/metadata/$key/${kind.list}", listOf("url" to addUrl))
        } else if (pickId.isNotEmpty()) {
            write(c, "PUT", "/library/metadata/$key/${kind.pick}", listOf("url" to pickId))
        } else fail("Nothing chosen.")
        HomeLoader.clearCaches()
        return ok
    }

    private val fieldNames = listOf("title", "titleSort", "originallyAvailableAt", "tagline", "summary", "studio", "contentRating")
    private val typeNumbers = mapOf("movie" to "1", "show" to "2", "season" to "3", "episode" to "4", "artist" to "8", "album" to "9", "track" to "10")

    private fun fields(c: Call, key: String, get: Boolean, body: JSONObject): JSONObject {
        val meta = containerList(read(c, "/library/metadata/$key"), "Metadata").firstOrNull() ?: JSONObject()
        fun text(name: String) = s(Js.first(meta.opt(name)) ?: "")
        if (get) {
            val out = JSONObject()
            for (name in fieldNames) out.put(name, text(name).let { if (name == "originallyAvailableAt") it.take(10) else it })
            return JSONObject().put("type", text("type")).put("fields", out)
        }
        val typeNumber = typeNumbers[text("type")]
        val section = s(meta.opt("librarySectionID")).replace(Regex("\\D"), "")
        if (typeNumber == null || section.isEmpty()) fail("This item cannot be edited.")
        val params = arrayListOf("type" to typeNumber, "id" to key)
        var changed = 0
        val sent = body.optJSONObject("fields")
        for (name in fieldNames) {
            val next = sent?.opt(name) as? String ?: continue
            val current = text(name).let { if (name == "originallyAvailableAt") it.take(10) else it }
            if (next == current) continue
            params.add("$name.value" to next)
            params.add("$name.locked" to "1")
            changed += 1
        }
        if (changed == 0) return ok.put("changed", 0)
        write(c, "PUT", "/library/sections/$section/all", params)
        HomeLoader.clearCaches()
        return ok.put("changed", changed)
    }

    private fun matches(c: Call, key: String, query: Map<String, String>): JSONObject {
        val params = arrayListOf("manual" to "1")
        val title = query["title"].orEmpty().trim()
        val year = query["year"].orEmpty().trim()
        if (title.isNotEmpty()) params.add("title" to title)
        if (Regex("^\\d{4}$").matches(year)) params.add("year" to year)
        val data = read(c, "/library/metadata/$key/matches", params)
        val rows = containerList(data, "SearchResult").map { row ->
            JSONObject().put("guid", s(row.opt("guid"))).put("name", s(row.opt("name")))
                .put("year", if (Js.truthy(row.opt("year"))) s(row.opt("year")) else "")
                .put("score", Js.json(Js.number(Js.first(row.opt("score")) ?: 0)))
                .put("summary", s(row.opt("summary")))
                .put("thumb", if (Js.truthy(row.opt("thumb"))) img(c.server, s(row.opt("thumb")), 120, 180, crop = false) else "")
        }.filter { it.getString("guid").isNotEmpty() && it.getString("name").isNotEmpty() }
        return JSONObject().put("items", JSONArray(rows))
    }

    private fun history(c: Call, key: String): JSONObject {
        val data = read(c, "/status/sessions/history/all", listOf("metadataItemID" to key, "sort" to "viewedAt:desc", "X-Plex-Container-Start" to "0", "X-Plex-Container-Size" to "60"))
        val accounts = try { read(c, "/accounts") } catch (_: Exception) { null }
        val devices = try { read(c, "/devices") } catch (_: Exception) { null }
        val accountNames = containerList(accounts, "Account").associate { s(it.opt("id")) to s(it.opt("name")) }
        val deviceNames = containerList(devices, "Device").associate { s(it.opt("id")) to s(it.opt("name")) }
        val rows = containerList(data, "Metadata").map { row ->
            val title = if (Js.truthy(row.opt("grandparentTitle"))) "${s(row.opt("grandparentTitle"))} · ${s(row.opt("title"))}" else s(row.opt("title"))
            JSONObject().put("title", title)
                .put("viewedAt", Js.json(Js.number(Js.first(row.opt("viewedAt")) ?: 0) * 1000))
                .put("user", accountNames[s(row.opt("accountID"))].orEmpty())
                .put("device", deviceNames[s(row.opt("deviceID"))].orEmpty())
        }
        return JSONObject().put("items", JSONArray(rows))
    }
}
