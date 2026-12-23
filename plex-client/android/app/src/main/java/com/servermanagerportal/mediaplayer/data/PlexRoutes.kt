package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import java.net.URLDecoder

/**
 * Maps media-player API requests onto the Kotlin services, so the web layer (while it exists) and later the native
 * screens read the same answers. [handle] returns null for a route the Kotlin side does not own (the caller then falls
 * back to the JS client): routes outside the enabled groups, and the ones with no Kotlin port yet (server changes, settings).
 *
 * Groups: browse, item, search, pages (studio / collection), activity (history, insights, watchlist read), playlists,
 * livetv, writes, manage, play, account (me, saved servers, server status), settings (the Home billboard config; a write answers with the key change in `_writes` for the JS to store), auth (session status and Home profile list, read only; no saved server = not handled, the JS finds one) and authwrites (PIN login, profile switch, logout, server selection; answers carry the key changes in `_writes` for the JS to store), discovery (Portal find / service logos). `all` turns every group on.
 */
class PlexRoutes(
    private val client: PlexClient,
    private val state: PlexState,
    private val transport: PlexTransport,
    private val sender: PlexSender,
    private val bodySender: PlexBodySender,
    private val poster: PlexPoster,
    private val tokens: PlexTokens,
    private val searchExcluded: () -> Set<String> = { emptySet() },
    /** The settings exported from the WebView (see [NativeSettings]); the web layer's own `context.settings` wins when present. */
    private val nativeSettings: NativeSettings? = null,
    /** The mirrored auth keys, read only here: the JS owns every sign-in write while the WebView exists. */
    private val authStore: KeyValueStore? = null,
) {
    /** The two account-level tokens the services need (both empty when signed out). */
    class PlexTokens(val session: () -> String, val owner: () -> String, val homeUser: () -> String = { "" }, val portal: () -> String = { "" })

    private val items by lazy {
        ItemService(client, state, transport, { server -> listOf(tokens.owner(), tokens.session(), server.accessToken).filter { it.isNotEmpty() } },
            accountToken = { server -> tokens.session().ifEmpty { server.accessToken } }, tmdbKey = { nativeSettings?.tmdbApiKey().orEmpty() })
    }
    private val sub by lazy { ItemSubRoutes(client, state, items, transport = transport, sender = sender) }
    private val activity by lazy { ActivityPages(client, state, transport, accountToken = tokens.session) }
    private val writes by lazy { PlexWrites(client, state, transport, sender, accountToken = tokens.session) }
    private val plexFree by lazy { PlexFreeTv.create(transport, state::clientId, { tokens.session().ifEmpty { tokens.owner() } }, { authStore?.let { PlexFreeTv.readFavorites(it) } ?: emptySet() }) { nativeSettings } }
    private val pluto by lazy { PlutoTv(transport, { nativeSettings?.player()?.optBoolean("showPlutoChannels", true) != false }, { authStore?.let { PlexFreeTv.readFavorites(it) } ?: emptySet() }) }
    private val samsung by lazy { SamsungTv(transport, { nativeSettings?.player()?.optBoolean("showSamsungChannels", true) != false }, { authStore?.let { PlexFreeTv.readFavorites(it) } ?: emptySet() }) }
    private val iptv by lazy {
        com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.forStore(authStore ?: KeyValueStore { null }, com.servermanagerportal.mediaplayer.data.iptv.KeystoreCipher(), transport,
            { authStore?.get(com.servermanagerportal.mediaplayer.data.iptv.DevMode.KEY) == "1" }, { authStore?.let { PlexFreeTv.readFavorites(it) } ?: emptySet() })
    }
    private val freeSources: List<FreeTvSource> by lazy { listOf(plexFree, pluto, samsung, iptv) }
    private val live by lazy { LiveTvService(client, state, free = freeSources) }
    private val manage by lazy { ManageService(client, state, transport, sender, bodySender) }
    private val people by lazy { PersonProfiles(transport, state::clientId, tokens.session) }
    private val portalClient by lazy { PortalClient(tokens.portal, tokens.session, transport) }
    private val discoveryFacts by lazy { DiscoveryFacts(transport, portalClient, { nativeSettings?.tmdbApiKey().orEmpty() }, people::wikiText) }
    private val backdrops by lazy { LiveBackdrop(transport, state::clientId, { tokens.session().ifEmpty { tokens.owner() } }, portalClient) }
    /** Sign-in answers over the mirrored keys: reads see what the JS mirrored plus this call's own writes; the writes are only recorded and handed back (`_writes`) for the JS to store. */
    private class Recording(private val base: KeyValueStore) : KeyValueWriter {
        val writes = LinkedHashMap<String, String?>()
        override fun get(key: String): String? = if (writes.containsKey(key)) writes[key] else base.get(key)
        override fun put(key: String, value: String) { writes[key] = value }
        override fun remove(key: String) { writes[key] = null }
    }

    /** See [ServerDiscovery.preferLocal]. Blocking. */
    fun preferLocalConnections(store: KeyValueWriter): Boolean {
        val state = MirroredPlexState(store)
        val token = state.ownerToken().ifEmpty { state.sessionToken() }
        if (token.isEmpty()) return false
        return ServerDiscovery(state, transport, { uri, tok, timeout ->
            try { transport.get(uri.trimEnd('/') + "/identity", PlexHeaders.build(state.clientId(), tok), timeout); true } catch (_: Exception) { false }
        }, save = { ServerStore(store).write(it.servers, it.enabledIds) }).preferLocal(token)
    }

    private fun authService(store: KeyValueWriter, writable: Boolean): PlexAuthService {
        val state = MirroredPlexState(store)
        val select: (String) -> Unit = if (!writable) { _ -> } else { token ->
            val found = ServerDiscovery(state, transport, { uri, tok, timeout ->
                try { transport.get(uri.trimEnd('/') + "/identity", PlexHeaders.build(state.clientId(), tok), timeout); true } catch (_: Exception) { false }
            }).discover(token)
            if (found.servers.isEmpty()) throw PlexHttpException(0, "Signed in, but no Plex server was reachable from this device.")
            ServerStore(store).write(found.servers, found.enabledIds)
        }
        return PlexAuthService(store, transport, poster, select)
    }

    /** `POST /servers` (which saved servers are on): the key changes come back in `_writes`, as for the sign-in writes. */
    private fun serverSelection(body: JSONObject): JSONObject? {
        val base = authStore ?: return null
        val rec = Recording(base)
        val result = ServerSelection(rec).save(body)
        val out = JSONObject()
        rec.writes.forEach { (k, v) -> out.put(k, v ?: JSONObject.NULL) }
        return result.put("_writes", out)
    }

    /** `GET /libraries/{key}/home`: the library's Recommended rows (see [LibraryHome]). */
    private fun libraryHome(libraryKey: String, fast: Boolean): JSONObject {
        val (server, section) = LibraryBrowse(client, state).splitKey(libraryKey)
        server ?: throw PlexHttpException(0, "No Plex server")
        val many = state.enabledServers().size > 1
        val seasonPoster = nativeSettings?.heroConfig()?.optBoolean("continueWatchingSeasonPoster", false) == true
        val settings = HomeSettings(continueWatchingSeasonPoster = seasonPoster)
        val enrichment = HeroEnrichment(client, server, many, HeroShared.cache, HeroShared.covers, transport, state::clientId,
            { listOf(tokens.owner(), tokens.session(), server.accessToken).filter { it.isNotEmpty() } }, seasonPoster)
        return LibraryHome(client, server, many, settings, HeroShared.cache, enrichment).load(section, fast)
    }

    /** `GET /hero-art?keys=a,b&server=`: title-art covers for a Heroes row's View more page (the lookup Home's hero rows use). */
    private fun heroArt(q: Map<String, String>): JSONObject {
        val keys = q["keys"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(80)
        val server = items.resolveServer(q["server"], keys.firstOrNull().orEmpty())
        val art = JSONObject()
        if (server == null || keys.isEmpty()) return JSONObject().put("art", art)
        val seasonPoster = nativeSettings?.heroConfig()?.optBoolean("continueWatchingSeasonPoster", false) == true
        val enrichment = HeroEnrichment(client, server, state.enabledServers().size > 1, HeroShared.cache, HeroShared.covers, transport, state::clientId,
            { listOf(tokens.owner(), tokens.session(), server.accessToken).filter { it.isNotEmpty() } }, seasonPoster)
        val hub = JSONObject().put("heroRow", true).put("items", org.json.JSONArray(keys.map { JSONObject().put("ratingKey", it).put("heroArt", JSONObject.NULL) }))
        for (row in Js.list(enrichment.heroArt(listOf(hub)).firstOrNull()?.opt("items"))) {
            val still = Js.str(row.opt("heroArt"))
            if (still.isNotEmpty()) art.put(Js.str(row.opt("ratingKey")), still)
        }
        return JSONObject().put("art", art)
    }

    /** `session` / `home-profiles` read only (nothing recorded, no server search); the write routes answer with the key changes in `_writes`. */
    private fun auth(path: String, method: String, body: JSONObject, groups: Set<String>): JSONObject? {
        val base = authStore ?: return null
        val m = method.uppercase()
        if (m == "GET" && ("all" in groups || "auth" in groups)) {
            val readOnly = object : KeyValueWriter { override fun get(key: String) = base.get(key); override fun put(key: String, value: String) {}; override fun remove(key: String) {} }
            val svc = authService(readOnly, false)
            return when (path) { "/api/auth/session" -> if (MirroredPlexState(base).primaryServer() == null) null else svc.sessionStatus(); "/api/auth/plex/home-profiles" -> svc.homeProfiles(); else -> null }
        }
        if ("all" !in groups && "authwrites" !in groups) return null
        val rec = Recording(base)
        val svc = authService(rec, true)
        val result = when {
            m == "POST" && path == "/api/auth/plex/login" -> svc.login(body)
            m == "POST" && path == "/api/auth/plex/callback" -> svc.callback(body)
            m == "POST" && (path == "/api/auth/plex/home-profiles/switch" || path == "/api/auth/plex/home-switch") -> svc.switchProfile(body)
            path == "/api/auth/logout" -> svc.logout()
            else -> return null
        }
        val out = JSONObject()
        rec.writes.forEach { (k, v) -> out.put(k, v ?: JSONObject.NULL) }
        return result.put("_writes", out)
    }
    private val account by lazy { AccountService(state, transport, tokens.session, tokens.owner, tokens.homeUser) }

    /** The plugin builds a router per call, so the 45 s cache has to outlive it. */
    companion object {
        private val getCache = PlayerGetCache()
        fun clearCaches() = getCache.clear()
    }

    /**
     * The Portal-backed discovery routes: external id to TMDB ids, and a title's service logos. Null when the Portal
     * has no answer, so the web layer carries on with its own next source (the optional TMDB key).
     */
    private fun discovery(path: String, rawQuery: String): JSONObject? {
        val route = path.removePrefix("/api/discovery/proxy/")
        Regex("^find/([^/]+)$").matchEntire(route)?.let { m ->
            val id = decode(m.groupValues[1]).trim()
            if (id.isEmpty()) return JSONObject().put("movie_results", org.json.JSONArray()).put("tv_results", org.json.JSONArray()).put("person_results", org.json.JSONArray())
            return portalClient.find(id, parseQuery(rawQuery).first["external_source"].orEmpty().trim())
        }
        Regex("^(movie|tv)/([0-9]+)$").matchEntire(route)?.let { m ->
            return portalClient.serviceLogos(m.groupValues[1], m.groupValues[2])
                ?: portalClient.tmdbServiceLogos(m.groupValues[1], m.groupValues[2], nativeSettings?.tmdbApiKey().orEmpty())
        }
        return null
    }

    /** First value per name, and every value per name (`alt` repeats). */
    private fun parseQuery(raw: String): Pair<Map<String, String>, Map<String, List<String>>> {
        val all = LinkedHashMap<String, MutableList<String>>()
        for (part in raw.removePrefix("?").split('&')) {
            if (part.isEmpty()) continue
            all.getOrPut(URLDecoder.decode(part.substringBefore('='), "UTF-8")) { mutableListOf() }
                .add(URLDecoder.decode(part.substringAfter('=', ""), "UTF-8"))
        }
        return all.mapValues { it.value.first() } to all
    }

    private fun decode(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

    /** [context] carries what the web layer knows first-hand: `settings` (player settings, else the exported ones) and `mobileData`. */
    fun handle(path: String, method: String, rawQuery: String, body: JSONObject, groups: Set<String>, context: JSONObject = JSONObject()): JSONObject? {
        val query = parseQuery(rawQuery).first
        if (getCache.clears(path, method)) getCache.clear()
        if (!method.equals("GET", true) && (path.contains("/watchlist") || getCache.clears(path, method))) ActivityPages.clearWatchlist()
        val cacheKey = if (!context.optBoolean("webCache", false) && getCache.cacheable(path, method, query)) PlayerGetCache.key(path, rawQuery) else null
        if (cacheKey != null) getCache.read(cacheKey)?.let { return it }
        val result = handleUncached(path, method, rawQuery, body, groups, context)
        if (cacheKey != null && result != null) getCache.write(cacheKey, result)
        return result
    }

    private fun handleUncached(path: String, method: String, rawQuery: String, body: JSONObject, groups: Set<String>, context: JSONObject): JSONObject? {
        val on = { g: String -> "all" in groups || g in groups }
        if (on("discovery") && method.equals("GET", true) && path.startsWith("/api/discovery/proxy/")) return discovery(path, rawQuery)
        if (on("discovery") && method.equals("GET", true) && path == "/api/discovery/fact") return discoveryFacts.load(parseQuery(rawQuery).first)
        if (path.startsWith("/api/auth/")) return auth(path, method, body, groups)
        if (path == "/api/media-player/servers" && method.equals("POST", true) && ("all" in groups || "authwrites" in groups)) return serverSelection(body)
        val prefix = "/api/media-player"
        if (!path.startsWith("$prefix/")) return null
        val rest = path.removePrefix(prefix)
        val m = method.uppercase()
        val (q, multi) = parseQuery(rawQuery)
        val seg = rest.trim('/').split('/')
        val get = m == "GET"
        val server = q["server"]
        fun key(i: Int) = decode(seg[i])
        val bodyServer = q["server"].orEmpty().ifEmpty { Js.str(body.opt("serverId")) }.ifEmpty { null }

        if (on("browse") && get && seg[0] == "libraries") {
            if (seg.size == 1) return client.libraries()
            if (seg.size == 2) return LibraryBrowse(client, state).browse(key(1), q)
            if (seg.size == 3 && seg[2] == "filters") return LibraryFacets(client, state, sub).filters(key(1))
            if (seg.size == 4 && seg[2] == "filters") return LibraryFacets(client, state, sub).facetRows(key(1), key(3))
            if (seg.size == 3 && seg[2] == "collections") return LibraryFacets(client, state, sub).collections(key(1))
            if (seg.size == 3 && seg[2] == "studios") return LibraryStudios(client, state, sub).load(key(1))
            if (seg.size == 3 && seg[2] == "home") return libraryHome(key(1), q["fast"] == "1")
        }
        if (on("item") && get && seg.size == 2 && seg[0] == "neighbors") return sub.neighbors(key(1), server)
        if (on("item") && get && seg.size == 3 && seg[0] == "queue" && seg[1] == "row") return sub.queueRow(key(2), server) ?: JSONObject()
        if (on("item") && get && seg.size == 3 && seg[0] == "queue" && seg[1] == "shuffle") return sub.queueShuffle(key(2), server)
        if (on("item") && get && seg.size == 3 && seg[0] == "queue" && seg[1] == "from") return sub.queueFrom(key(2), server)
        if (on("item") && get && seg.size == 2 && seg[0] == "next") return sub.next(key(1), server)
        if (on("item") && get && seg == listOf("watch-together", "resolve")) return activity.watchTogetherResolve(q)
        if (seg[0] == "item" && seg.size >= 2) {
            val k = key(1)
            val tail = seg.drop(2)
            if (on("item") && get) when (tail) {
                emptyList<String>() -> return items.item(k, server, q["light"] == "1")
                listOf("more") -> return sub.more(k, server)
                listOf("cast") -> return sub.cast(k, server)
                listOf("popular-tracks") -> return sub.popularTracks(k, server)
                listOf("radio") -> return sub.radio(k, server)
                listOf("artist-facts") -> return sub.artistFacts(k, server)
                listOf("voice-activity") -> return sub.voiceActivity(k, server)
                listOf("subtitles") -> return sub.subtitleSearch(k, server, q["language"])
            }
            if (on("item") && m == "POST" && tail == listOf("subtitles", "download")) return sub.downloadSubtitle(k, bodyServer, Js.str(body.opt("key")))
            if (on("writes") && m == "POST" && tail == listOf("rate")) return writes.rate(seg[1], body, bodyServer)
            if (on("writes") && m == "DELETE" && tail.isEmpty()) return writes.deleteItem(seg[1], bodyServer)
            if (on("writes") && (m == "POST" || m == "PUT") && tail == listOf("refresh")) return writes.refreshItem(seg[1], bodyServer)
            if (on("manage") && tail.size == 2 && tail[0] == "manage" && Regex("^[a-z]+$").matches(tail[1])) return manage.manage(seg[1], tail[1], m, q, body)
            return null
        }
        if (on("play") && get && seg[0] == "play" && seg.size == 2) {
            val settings = PlaySettings.from(context.optJSONObject("settings") ?: nativeSettings?.forPlay())
            return PlayService(client, state, items, transport, sender, settings, context.optBoolean("mobileData", false)).play(key(1), q)
        }
        if (on("play") && get && seg[0] == "download-source" && seg.size == 2) {
            val settings = PlaySettings.from(context.optJSONObject("settings") ?: nativeSettings?.forPlay())
            return PlayService(client, state, items, transport, sender, settings, context.optBoolean("mobileData", false)).downloadSource(key(1), q)
        }
        // The Home billboard config (read only here; the page and the settings save own the writes).
        if (on("pages") && get && rest == "/hero-art") return heroArt(q)
        if (on("settings") && get && rest == "/home-hero-config") return nativeSettings?.heroConfig()
        if (on("settings") && (m == "PUT" || m == "POST") && rest == "/home-hero-config") return nativeSettings?.writeHeroConfig(body)
        if (on("account") && get) when (rest) {
            "/me" -> return account.me()
            "/servers" -> return account.servers()
            "/servers/status" -> return account.serversStatus()
        }
        if (on("search") && get && rest == "/search") return SearchService(client, state, searchExcluded).search(q["q"].orEmpty())
        if (on("pages") && get && seg.size == 2) when (seg[0]) {
            "studio" -> return LibraryPages(client, state).studio(key(1), q, multi["alt"] ?: emptyList())
            "collection" -> return LibraryPages(client, state).collection(key(1), q)
            "person" -> return LibraryPages(client, state, profileFor = people::discoverPerson).person(key(1), q)
        }
        if (on("pages") && get && rest == "/hub") return HubPage(client, state).hub(q)
        if (on("activity") && get) when (rest) {
            "/history" -> return activity.history()
            "/insights" -> return activity.insights(q["quick"] == "1" || q["depth"] == "quick")
            "/watchlist" -> return activity.watchlist()
            "/watchlist/state" -> return JSONObject().also { o -> activity.watchlistState(q["guid"].orEmpty())?.let { o.put("on", it) } }
            "/watchlist/signature" -> return JSONObject().put("sig", activity.watchlistSignature() ?: "")
        }
        if (on("playlists") && get) {
            if (rest == "/playlists") return Playlists(client, state).list()
            if (seg[0] == "playlists" && seg.size == 2) return Playlists(client, state).playlist(key(1))
        }
        if (on("livetv") && seg[0] == "livetv") {
            when {
                get && seg.getOrNull(1) == "sources" -> return live.sources()
                get && seg.getOrNull(1) == "guide" -> return live.guide(q)
                get && seg.getOrNull(1) == "onnow" -> return live.onNow(q)
                get && seg.getOrNull(1) == "nownext" -> return live.nowNext(q)
                get && seg.getOrNull(1) == "backdrop" -> return backdrops.backdrop(q)
                m == "POST" && seg.getOrNull(1) == "tune" && freeSources.any { it.id == body.optString("dvrId") } -> return freeSources.first { it.id == body.optString("dvrId") }.tune(body)
                m == "POST" && seg.getOrNull(1) == "tune" -> return LiveTvTune(client, state, transport, poster).tune(body, server)
                m == "POST" && seg.getOrNull(1) == "stop" -> return LiveTvTune(client, state, transport, poster).stop(body, server)
            }
        }
        if (on("livetv") && m == "POST" && rest == "/stop") return LiveTvTune(client, state, transport, poster).stopSession(body)
        if (on("writes")) {
            when {
                m == "POST" && rest == "/timeline" -> return writes.timeline(body)
                m == "POST" && seg[0] in listOf("scrobble", "unscrobble") && seg.size == 2 -> return writes.scrobble(seg[0], seg[1], server)
                m == "DELETE" && seg[0] == "progress" && seg.size == 2 -> return writes.removeProgress(seg[1], server)
                m == "POST" && seg[0] == "progress" && seg.size == 2 -> return writes.addToContinueWatching(seg[1], server)
                m == "POST" && seg[0] == "library" && seg.size == 3 && seg[2] == "scan" -> return writes.scanLibrary(key(1), body.optBoolean("refresh", false))
                get && rest == "/collection-targets" -> return writes.collectionTargets(q["ratingKey"].orEmpty(), q["serverId"])
                m == "POST" && rest == "/collections" -> return writes.createCollection(body)
                m == "POST" && seg[0] == "collections" && seg.size == 3 && seg[2] == "items" -> return writes.addToCollection(seg[1], body)
                rest == "/watchlist" && (m == "POST" || m == "PUT" || m == "DELETE") -> return writes.watchlistChange(m, body, q)
            }
        }
        return null
    }
}
