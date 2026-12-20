package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Hero cover art found so far (`heroCoverCache` / `heroCoverMisses`), shared by every Home load in the process. */
class HeroCoverStore {
    val covers = ConcurrentHashMap<String, String>()
    val misses: MutableSet<String> = ConcurrentHashMap.newKeySet()
}

/**
 * The hero part of the full Home pass, ported from plexDirect.ts: `stampHeroRows` (collection labels, random order and
 * library, cached per collection) and `attachHeroCoverArt` (Plex's coverArt for titles in hero rows). The cache is
 * kept in memory only; the JS also persisted it to localStorage.
 */
class HeroEnrichment(
    private val client: PlexClient,
    private val server: PlexServer,
    private val many: Boolean,
    private val heroCache: HeroRowCache,
    private val covers: HeroCoverStore,
    private val transport: PlexTransport,
    private val clientId: () -> String,
    /** Tokens to try against metadata.provider.plex.tv, in order (owner, account, server). */
    private val providerTokens: () -> List<String>,
    seasonPoster: Boolean = false,
    shuffler: (List<JSONObject>) -> List<JSONObject> = { it.shuffled() },
    private val budgetMs: Long = 2500,
    private val providerTimeoutMs: Int = 4000,
) : HomeEnrichment {
    private val filler = HomeHubFiller(client, server, many, seasonPoster, shuffler)
    private val builder = HomeHubBuilder(server, many, seasonPoster, shuffler)
    private val mapper = PlexItemMapper(server)
    private val shuffle = shuffler
    private val heroLabelRe = Regex("^(hero|heros|heroes)$", RegexOption.IGNORE_CASE)

    override fun fillThinRecentFromCache(hubs: List<JSONObject>): List<JSONObject> = filler.fillThinRecentFromCache(hubs)

    override fun enrichThinRecentHubs(hubs: List<JSONObject>, sections: List<JSONObject>): List<JSONObject> =
        filler.enrichThinRecentHubs(hubs, sections)

    private fun pms(path: String, timeoutMs: Int): JSONObject? = try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }
    private fun digits(v: Any?) = Js.str(v).replace(Regex("\\D"), "")

    // ---- stampHeroRows ------------------------------------------------------------------------------------

    /** `collectionLabelsFromMeta`: distinct label tags, first spelling kept. */
    fun labelsFromMeta(meta: JSONObject?): List<String> {
        val seen = HashSet<String>()
        val out = mutableListOf<String>()
        val raw = meta?.opt("Label")
        val rows: List<Any?> = when (raw) {
            is JSONArray -> (0 until raw.length()).map { raw.opt(it) }
            null, JSONObject.NULL -> emptyList()
            else -> listOf(raw)
        }
        for (row in rows) {
            val tag = (if (row is JSONObject) Js.str(Js.first(row.opt("tag"), row.opt("title"))) else Js.str(row)).trim()
            if (tag.isEmpty() || !seen.add(tag.lowercase())) continue
            out.add(tag)
        }
        return out
    }

    /** `stampHeroRows` (the fetching half): learn each collection's labels, order and library once. */
    override fun fillHeroCaches(hubs: List<JSONObject>) {
        val ids = hubs.map { Js.str(it.opt("collectionRatingKey")) }.filter { it.isNotEmpty() }.distinct()
        val missing = ids.filter { id ->
            val key = "${server.id}:$id"
            !(heroCache.hero.containsKey(key) && heroCache.random.containsKey(key) && heroCache.labels.containsKey(key) && heroCache.section.containsKey(key))
        }
        filler.mapPool(missing, 4) { id ->
            val key = "${server.id}:$id"
            val data = pms("/library/collections/${java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")}", 6000)
            if (data == null) {
                heroCache.hero[key] = false; heroCache.random[key] = false; heroCache.labels[key] = emptyList(); heroCache.section[key] = ""
                return@mapPool
            }
            val container = PlexClient.containerOf(data)
            val meta = PlexClient.asList(container.opt("Metadata")).firstOrNull() ?: PlexClient.asList(container.opt("Directory")).firstOrNull()
            val labels = labelsFromMeta(meta)
            heroCache.hero[key] = labels.any { heroLabelRe.matches(it.trim()) }
            heroCache.random[key] = builder.isRandomOrderSource(meta)
            heroCache.labels[key] = labels
            heroCache.section[key] = builder.bareSectionId(Js.first(meta?.opt("librarySectionID"), meta?.opt("librarySectionId")) ?: "")
        }
    }

    // ---- because you watched ------------------------------------------------------------------------------

    /** `pickRelatedHubForBecause`: the related hub most like "similar / recommended", fullest first. */
    fun pickRelatedHub(hubs: List<JSONObject>): JSONObject? {
        val similar = Regex("similar|related|recommend|because\\s+you", RegexOption.IGNORE_CASE)
        val crew = Regex("cast|crew|director|writer|genre|from\\s+the\\s+same", RegexOption.IGNORE_CASE)
        data class Scored(val hub: JSONObject, val score: Int, val count: Int)
        val scored = hubs.map { hub ->
            val blob = "${Js.str(hub.opt("title"))} ${Js.str(hub.opt("hubIdentifier"))} ${Js.str(hub.opt("key"))}"
            val count = PlexClient.asList(hub.opt("Metadata")).size
            var score = count
            if (similar.containsMatchIn(blob)) score += 100
            if (crew.containsMatchIn(blob)) score -= 40
            Scored(hub, score, count)
        }.filter { it.count > 0 }
        return scored.sortedWith(compareByDescending<Scored> { it.score }.thenByDescending { it.count }).firstOrNull()?.hub
    }

    /** `attachBecauseYouWatched`: up to three "Because you watched X" rows seeded from random Continue Watching titles. */
    fun attachBecauseYouWatched(hubs: List<JSONObject>, continueItems: List<JSONObject>): List<JSONObject> {
        data class Seed(val key: String, val title: String)
        val candidates = mutableListOf<Seed>()
        for (item in continueItems) {
            val tvChild = Js.str(item.opt("type")).let { it == "episode" || it == "season" }
            val key = if (tvChild) Js.str(Js.first(item.opt("grandparentRatingKey"), item.opt("parentRatingKey"), item.opt("ratingKey")) ?: "") else Js.str(item.opt("ratingKey"))
            val title = if (tvChild) Js.str(Js.first(item.opt("showTitle"), item.opt("title")) ?: "") else Js.str(item.opt("title"))
            val clean = key.replace(Regex("^\\d+::"), "").replace(Regex("\\D"), "").ifEmpty { key.trim() }
            if (clean.isEmpty() || title.isEmpty() || candidates.any { it.key == clean }) continue
            candidates.add(Seed(clean, title))
        }
        val seeds = shuffle(candidates.map { JSONObject().put("key", it.key).put("title", it.title) }).take(3)
        if (seeds.isEmpty()) return hubs
        val built = filler.mapPool(seeds, 3) { seed ->
            val key = seed.getString("key")
            val data = pms("/hubs/metadata/${java.net.URLEncoder.encode(key, "UTF-8").replace("+", "%20")}/related?count=16&includeMeta=1&includeGuids=1", 10000)
            val hub = pickRelatedHub(PlexClient.asList(PlexClient.containerOf(data).opt("Hub"))) ?: return@mapPool null
            val rows = mapper.mapList(JSONObject().put("MediaContainer", JSONObject().put("Metadata", JSONArray(PlexClient.asList(hub.opt("Metadata"))))))
            val items = (0 until rows.length()).map { rows.getJSONObject(it) }.filter { Js.str(it.opt("ratingKey")) != key }.take(16)
            if (items.isEmpty()) return@mapPool null
            JSONObject().put("title", "Because you watched ${seed.getString("title")}").put("identifier", "because:$key")
                .put("items", JSONArray(items)).put("hubKey", Js.first(hub.opt("key"))?.let { Js.str(it) } ?: JSONObject.NULL)
                .put("serverId", server.id)
        }.filterNotNull()
        if (built.isEmpty()) return hubs
        val seen = hubs.filter { HomeHubs.becauseHub(it) }.map { Js.str(it.opt("identifier")) }.toHashSet()
        val unique = built.filter { seen.add(Js.str(it.opt("identifier"))) }
        return if (unique.isEmpty()) hubs else hubs + unique
    }

    // ---- network / studio / TMDB ids on cards -----------------------------------------------------------------

    private fun hasTmdb(item: JSONObject): Boolean {
        val tvChild = Js.str(item.opt("type")).let { it == "episode" || it == "season" }
        val ext = item.optJSONObject("externalIds")
        val own = Js.number(if (tvChild) item.opt("showTmdbId") else item.opt("tmdbId"))
        return (!own.isNaN() && own > 0) || Js.number(ext?.opt("tmdb")).let { !it.isNaN() && it > 0 }
    }

    private fun nonEmpty(v: Any?) = v is JSONArray && v.length() > 0
    private fun or(a: Any?, b: Any?): Any = if (Js.truthy(a)) a!! else (b ?: JSONObject.NULL)

    /** `hydrateHubsBrandMeta`: fill in network, studio and TMDB ids Plex's hub rows leave out, from the title's own metadata. */
    fun hydrateBrandMeta(hubs: List<JSONObject>): List<JSONObject> {
        val showKeys = LinkedHashSet<String>()
        val directKeys = LinkedHashSet<String>()
        for (hub in hubs) for (item in Js.list(hub.opt("items"))) {
            val type = Js.str(item.opt("type"))
            val isTv = type == "show" || type == "season" || type == "episode"
            // a season or episode with no text of its own (every episode added at once) borrows the show's
            val bare = (type == "season" || type == "episode") && !Js.truthy(item.opt("summary"))
            if (!bare && hasTmdb(item) && (!isTv || nonEmpty(item.opt("networkLabels")))) continue
            when (type) {
                "episode" -> digits(item.opt("grandparentRatingKey")).takeIf { it.isNotEmpty() }?.let { showKeys.add(it) }
                "season" -> digits(item.opt("parentRatingKey")).takeIf { it.isNotEmpty() }?.let { showKeys.add(it) }
                "show", "movie" -> digits(item.opt("ratingKey")).takeIf { it.isNotEmpty() }?.let { directKeys.add(it) }
            }
        }
        val allKeys = (showKeys + directKeys).toList()
        if (allKeys.isEmpty()) return hubs
        val byKey = HashMap<String, JSONObject>()
        allKeys.chunked(40).forEach { chunk ->
            val data = pms("/library/metadata/${chunk.joinToString(",")}?includeGuids=1", 8000)
            for (meta in PlexClient.asList(PlexClient.containerOf(data).opt("Metadata"))) {
                val id = digits(meta.opt("ratingKey"))
                if (id.isEmpty()) continue
                val mapped = mapper.mapItem(meta)
                if (!Js.truthy(mapped.opt("summary")) && !Js.truthy(mapped.opt("studio")) && !nonEmpty(mapped.opt("networkLabels")) && !nonEmpty(mapped.opt("studioLabels")) && !Js.truthy(mapped.opt("tmdbId"))) continue
                byKey[id] = mapped
            }
        }
        if (byKey.isEmpty()) return hubs
        return hubs.map { hub ->
            val out = JSONObject(hub.toString())
            out.put("items", JSONArray(Js.list(hub.opt("items")).map { item ->
                val type = Js.str(item.opt("type"))
                val brand = byKey[digits(when (type) { "episode" -> item.opt("grandparentRatingKey"); "season" -> item.opt("parentRatingKey"); else -> item.opt("ratingKey") })]
                    ?: return@map item
                val tvChild = type == "episode" || type == "season"
                val next = JSONObject(item.toString())
                next.put("studio", or(item.opt("studio"), brand.opt("studio") ?: ""))
                next.put("studioLabels", if (nonEmpty(item.opt("studioLabels"))) item.opt("studioLabels") else if (nonEmpty(brand.opt("studioLabels"))) brand.opt("studioLabels") else item.opt("studioLabels") ?: JSONObject.NULL)
                next.put("networkLabels", if (nonEmpty(item.opt("networkLabels"))) item.opt("networkLabels") else if (nonEmpty(brand.opt("networkLabels"))) brand.opt("networkLabels") else item.opt("networkLabels") ?: JSONObject.NULL)
                if (tvChild && !Js.truthy(item.opt("summary")) && Js.truthy(brand.opt("summary"))) {
                    for (k in listOf("summary", "tagline", "year", "contentRating", "genres", "ratings", "cast", "directors")) {
                        val v = brand.opt(k)
                        val have = item.opt(k)
                        if (v != null && v != JSONObject.NULL && !Js.truthy(have) && !nonEmpty(have)) next.put(k, v)
                    }
                }
                if (tvChild) next.put("showTmdbId", or(item.opt("showTmdbId"), Js.first(brand.opt("tmdbId")) ?: JSONObject.NULL))
                if (type == "show" || type == "movie") next.put("tmdbId", or(item.opt("tmdbId"), brand.opt("tmdbId")))
                val ie = item.optJSONObject("externalIds")
                val be = brand.optJSONObject("externalIds")
                fun pick(vararg v: Any?): Any = Js.first(*v) ?: JSONObject.NULL
                next.put("externalIds", JSONObject()
                    .put("imdb", pick(ie?.opt("imdb"), be?.opt("imdb")))
                    .put("tmdb", if (tvChild) pick(ie?.opt("tmdb"), item.opt("showTmdbId"), be?.opt("tmdb"), brand.opt("tmdbId")) else pick(ie?.opt("tmdb"), item.opt("tmdbId"), be?.opt("tmdb"), brand.opt("tmdbId")))
                    .put("tvdb", pick(ie?.opt("tvdb"), be?.opt("tvdb"))))
                next
            }))
            out
        }
    }

    /** The background half of the full pass: because-you-watched, then brand metadata; the result replaces the cached pins. */
    override fun backgroundRows(pinHubs: List<JSONObject>, continueItems: List<JSONObject>, onDone: (List<JSONObject>) -> Unit) {
        Thread {
            try {
                val withBecause = attachBecauseYouWatched(pinHubs, continueItems)
                val next = try { hydrateBrandMeta(withBecause) } catch (_: Exception) { withBecause }
                onDone(next)
            } catch (_: Exception) { /* background only */ }
        }.start()
    }

    // ---- attachHeroCoverArt -------------------------------------------------------------------------------

    /** `plexHeroRef`: the `plex://movie|show/<id>` a title is known by at Plex, if any. */
    fun heroRef(meta: JSONObject): Pair<String, String>? {
        val episodeLike = Js.str(meta.opt("type")).lowercase().let { it == "episode" || it == "season" }
        val preferred = if (episodeLike) listOf(meta.opt("grandparentGuid"), meta.opt("parentGuid"), meta.opt("guid"))
        else listOf(meta.opt("guid"), meta.opt("grandparentGuid"), meta.opt("parentGuid"))
        val tagged = PlexClient.asList(meta.opt("Guid")).map { it.opt("id") }
        val re = Regex("plex://(movie|show)/([a-z0-9]+)", RegexOption.IGNORE_CASE)
        for (raw in preferred + tagged) {
            val m = re.find(Js.str(raw)) ?: continue
            return m.groupValues[1].lowercase() to m.groupValues[2]
        }
        return null
    }

    private fun largestProviderImage(images: List<JSONObject>, type: String): String {
        val rows = images.filter { Js.str(it.opt("type")).lowercase() == type.lowercase() && Js.str(it.opt("url")).trim().isNotEmpty() }
            .sortedByDescending { r -> Js.number(r.opt("width")).takeIf { !it.isNaN() && it != 0.0 } ?: Js.number(r.opt("height")).takeIf { !it.isNaN() } ?: 0.0 }
        var url = Js.str(rows.firstOrNull()?.opt("url")).trim()
        if (url.startsWith("//")) url = "https:$url"
        return if (url.startsWith("https://")) url else ""
    }

    /** `heroAssetsFromProvider`: the coverArt file itself, or "". */
    fun coverFromProvider(data: JSONObject?): String {
        val container = PlexClient.containerOf(data)
        val meta = PlexClient.asList(container.opt("Metadata")).firstOrNull() ?: PlexClient.asList(container.opt("Directory")).firstOrNull()
        val still = largestProviderImage(PlexClient.asList(meta?.opt("Image")), "coverArt")
            .ifEmpty { largestProviderImage(PlexClient.asList(container.opt("Image")), "coverArt") }
            .ifEmpty { PlexMapping.coverArtUrl(meta) }
        return if (still.startsWith("https://")) still else ""
    }

    /** Set by [provider] when a request failed for a reason that says nothing about the title (no connection, a timeout, Plex busy), so the title is asked again next time instead of being written off. */
    private val lookupFailed = ThreadLocal<Boolean>()

    private fun provider(url: String, token: String): JSONObject? = try {
        val full = if (token.isEmpty()) url else url + (if (url.contains('?')) "&" else "?") + "X-Plex-Token=" + token
        transport.get(full, PlexHeaders.build(clientId(), token), providerTimeoutMs)?.let { JSONObject(it) }
    } catch (e: PlexHttpException) {
        // 404 and the like: Plex answered, it has nothing; 408 / 429 / 5xx: it could not answer now
        if (e.status == 408 || e.status == 429 || e.status >= 500) lookupFailed.set(true)
        null
    } catch (_: Exception) { lookupFailed.set(true); null }

    private fun lookupCover(kind: String, id: String): String {
        lookupFailed.set(false)
        val tokens = providerTokens().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        for (token in tokens) {
            for (path in listOf("$kind/$id", id)) {
                var still = coverFromProvider(provider("https://metadata.provider.plex.tv/library/metadata/$path?includeImages=1", token))
                if (still.isEmpty()) still = coverFromProvider(provider("https://metadata.provider.plex.tv/library/metadata/$path/images", token))
                if (still.isNotEmpty()) { covers.covers[id] = still; return still }
            }
        }
        if (lookupFailed.get() != true) covers.misses.add(id) // a lookup that could not reach Plex is tried again on the next Home
        return ""
    }

    private fun fetchCover(kind: String, id: String): String {
        covers.covers[id]?.let { return it }
        if (id in covers.misses) return ""
        return lookupCover(kind, id)
    }

    /** `attachHeroCoverArt`: `heroArt` on every title of a hero row, waiting at most [budgetMs] for the provider. */
    override fun heroArt(hubs: List<JSONObject>): List<JSONObject> {
        val keys = hubs.filter { Js.truthy(it.opt("heroRow")) }.flatMap { Js.list(it.opt("items")) }
            .map { Js.str(it.opt("ratingKey")) }.filter { it.isNotEmpty() }.distinct()
        if (keys.isEmpty()) return hubs
        val refByKey = LinkedHashMap<String, Pair<String, String>>()
        keys.chunked(40).forEach { chunk ->
            val data = pms("/library/metadata/${chunk.joinToString(",")}?includeGuids=1&includeImages=1", 8000)
            for (meta in PlexClient.asList(PlexClient.containerOf(data).opt("Metadata"))) {
                val ref = heroRef(meta) ?: continue
                refByKey[Js.str(meta.opt("ratingKey"))] = ref
                val inline = PlexMapping.coverArtUrl(meta)
                if (inline.isNotEmpty()) covers.covers[ref.second] = inline
            }
        }
        val refs = refByKey.values.distinctBy { it.second }
        val pool = Executors.newSingleThreadExecutor()
        try {
            val work = pool.submit { filler.mapPool(refs, 6) { (kind, id) -> fetchCover(kind, id) } }
            try { work.get(budgetMs, TimeUnit.MILLISECONDS) } catch (_: Exception) { /* stragglers land in the cache */ }
        } finally {
            pool.shutdown()
        }
        return hubs.map { hub ->
            if (!Js.truthy(hub.opt("heroRow"))) return@map hub
            val out = JSONObject(hub.toString())
            out.put("items", JSONArray(Js.list(hub.opt("items")).map { item ->
                val ref = refByKey[Js.str(item.opt("ratingKey"))]
                val still = (ref?.let { covers.covers[it.second] } ?: Js.str(item.opt("heroArt")).trim())
                if (still.isNotEmpty()) JSONObject(item.toString()).put("heroArt", still) else item
            }))
            out
        }
    }
}
