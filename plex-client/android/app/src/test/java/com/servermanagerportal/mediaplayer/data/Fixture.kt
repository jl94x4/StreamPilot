package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.fail

/**
 * A recording taken from the JS client on a device (see scratchpad/rec.sh): the PMS responses it saw and the JSON it
 * returned for one route. Server hosts and ids are anonymised; the token is "TOKEN".
 */
class Fixture(name: String) {
    private val json = JSONObject(
        Fixture::class.java.getResourceAsStream("/fixtures/$name.json")!!.bufferedReader().use { it.readText() },
    )
    val route: String = json.getString("route")
    /** When the JS client made the recording (epoch ms), for routes that depend on the clock. */
    val at: Long = json.optLong("at")
    val expected: JSONObject = json.getJSONObject("result")
    val servers: List<PlexServer> = json.getJSONArray("servers").let { a ->
        (0 until a.length()).map {
            val s = a.getJSONObject(it)
            PlexServer(s.getString("id"), s.getString("name"), s.getString("uri"), "TOKEN", if (s.isNull("local")) null else s.getBoolean("local"))
        }
    }
    private val recorded: Map<String, String> = json.getJSONArray("requests").let { a ->
        (0 until a.length()).associate { a.getJSONObject(it).getString("url") to a.getJSONObject(it).getString("body") }
    }

    private val ids: List<String> = json.optJSONArray("enabledIds")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()

    val state = object : PlexState {
        override fun clientId() = "fixture"
        override fun enabledServers() = enabledOf(servers, ids)
        override fun allServers() = servers
        override fun enabledIds() = ids
    }

    /** Replays the recorded responses; a request the JS client never made fails the test. */
    val transport = PlexTransport { url, _, _ ->
        recorded[url] ?: providerMatch(url) ?: laterAdded(url) ?: fail("Kotlin requested a URL the JS client did not: $url\nRecorded:\n${recorded.keys.joinToString("\n")}").let { null }
    }

    /** Requests the native side makes that the JS client never did (Plex's free channel list): an empty answer, so the recorded output is unchanged. */
    private fun laterAdded(url: String): String? = if (url.startsWith("https://")) "{\"MediaContainer\":{\"size\":0,\"Channel\":[]}}" else null

    /** plex.tv URLs carry the device's client headers as query, so match them on the path alone. */
    private fun providerMatch(url: String): String? {
        val host = url.substringAfter("https://", "").substringBefore('/')
        if (!host.endsWith(".plex.tv") && host != "plex.tv") return null
        val path = url.substringBefore('?')
        return recorded.entries.firstOrNull { it.key.substringBefore('?') == path }?.value
    }

    companion object {
        /** Fields the native side added after the JS client was recorded (the IMDb id a title carries, the server-icon setting): present on one side only is not a difference. */
        private val KOTLIN_ONLY = setOf("preferredVersion", "imdbId", "tvdbId", "producerPeople", "showServerIcon", "trailerOnUp", "popcorn", "rottenTomatoes", "glassTabs", "colourBrandLogos", "screensaverWeatherShowCity", "criticRating", "birthdayMonth", "editionTitle")

        /** JSON equality that ignores key order and treats 1 and 1.0 as equal. */
        fun same(a: Any?, b: Any?, path: String = "$", skip: Set<String> = emptySet(), ignoreNew: Boolean = false): String? = when {
            a is JSONObject && b is JSONObject -> {
                val keys = (a.keys().asSequence() + b.keys().asSequence()).toSet()
                keys.filter { it !in KOTLIN_ONLY && it !in skip }.firstNotNullOfOrNull { k ->
                    when {
                        !a.has(k) -> if (ignoreNew) null else "$path.$k missing in Kotlin output"
                        !b.has(k) -> "$path.$k extra in Kotlin output"
                        else -> same(a.get(k), b.get(k), "$path.$k", skip, ignoreNew)
                    }
                }
            }
            a is JSONArray && b is JSONArray -> if (a.length() != b.length()) "$path length ${a.length()} vs ${b.length()}"
            else (0 until a.length()).firstNotNullOfOrNull { same(a.get(it), b.get(it), "$path[$it]", skip, ignoreNew) }
            a is Number && b is Number -> if (a.toDouble() == b.toDouble()) null else "$path $a vs $b"
            a == b || (a == JSONObject.NULL && b == JSONObject.NULL) -> null
            else -> "$path ${a} vs ${b}"
        }
    }
}

/** A recorded raw Plex metadata row and what the JS `mapItem` made of it. */
class ItemFixture(name: String) {
    private val json = JSONObject(
        ItemFixture::class.java.getResourceAsStream("/fixtures/$name.json")!!.bufferedReader().use { it.readText() },
    )
    val meta: JSONObject = json.getJSONObject("meta")
    val expected: JSONObject = json.getJSONObject("result")
    val server: PlexServer = json.getJSONObject("server").let {
        PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN", if (it.isNull("local")) null else it.getBoolean("local"))
    }
}

/** A recorded raw Plex hubs response and the rows the JS `hubsFrom` made of it. */
class HubsFixture(name: String) {
    private val json = JSONObject(
        HubsFixture::class.java.getResourceAsStream("/fixtures/$name.json")!!.bufferedReader().use { it.readText() },
    )
    val data: JSONObject = json.getJSONObject("data")
    val expected: JSONArray = json.optJSONArray("result") ?: JSONArray()
    /** The whole `result`, for recordings whose result is an object. */
    val result: JSONObject? = json.optJSONObject("result")
    val many: Boolean = json.getBoolean("many")
    val seasonPoster: Boolean = json.getBoolean("seasonPoster")
    val server: PlexServer = json.getJSONObject("server").let {
        PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN", if (it.isNull("local")) null else it.getBoolean("local"))
    }
}

/** A recorded fill: the input hubs / sections, every Plex request the JS client then made, and its resulting rows. */
class FillFixture(name: String) {
    private val json = JSONObject(
        FillFixture::class.java.getResourceAsStream("/fixtures/$name.json")!!.bufferedReader().use { it.readText() },
    )
    val input: JSONObject = json.getJSONObject("input")
    val expected: JSONArray = json.optJSONArray("result") ?: JSONArray()
    /** The whole `result`, for recordings whose result is an object. */
    val result: JSONObject? = json.optJSONObject("result")
    val many: Boolean = json.getBoolean("many")
    /** When the JS ran (epoch ms), for time-dependent rules. */
    val at: Long = json.optLong("at", 0L)
    val seasonPoster: Boolean = json.getBoolean("seasonPoster")
    val server: PlexServer = json.getJSONObject("server").let {
        PlexServer(it.getString("id"), it.getString("name"), it.getString("uri"), "TOKEN", if (it.isNull("local")) null else it.getBoolean("local"))
    }
    private val recorded: Map<String, String> = json.getJSONArray("requests").let { a ->
        (0 until a.length()).associate { a.getJSONObject(it).getString("url") to a.getJSONObject(it).getString("body") }
    }
    private val statuses: Map<String, Int> = json.getJSONArray("requests").let { a ->
        (0 until a.length()).associate { a.getJSONObject(it).getString("url") to a.getJSONObject(it).optInt("status", 200) }
    }
    val asked = java.util.concurrent.ConcurrentLinkedQueue<String>()

    private val state = object : PlexState {
        override fun clientId() = "fixture"
        override fun enabledServers() = listOf(server)
    }
    private val transport = PlexTransport { url, _, _ ->
        asked.add(url)
        val status = statuses[url] ?: 404
        if (status >= 400) throw PlexHttpException(status, "recorded status $status: $url")
        recorded[url] ?: throw PlexHttpException(404, "not recorded: $url")
    }
    val filler = HomeHubFiller(PlexClient(state, transport), server, many, seasonPoster) { it }
    val client = PlexClient(state, transport)
    val continueWatching = ContinueWatching(client, server, many, seasonPoster)

    /** Requests the JS made that Kotlin did not. */
    fun unasked(): List<String> = recorded.keys.filter { it !in asked }
}
