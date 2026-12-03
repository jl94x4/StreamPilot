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
    private val heroLabelRe = Regex("^(hero|heros|heroes)$", RegexOption.IGNORE_CASE)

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

    private fun provider(url: String, token: String): JSONObject? = try {
        val full = if (token.isEmpty()) url else url + (if (url.contains('?')) "&" else "?") + "X-Plex-Token=" + token
        transport.get(full, PlexHeaders.build(clientId(), token), providerTimeoutMs)?.let { JSONObject(it) }
    } catch (_: Exception) { null }

    private fun lookupCover(kind: String, id: String): String {
        val tokens = providerTokens().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        for (token in tokens) {
            for (path in listOf("$kind/$id", id)) {
                var still = coverFromProvider(provider("https://metadata.provider.plex.tv/library/metadata/$path?includeImages=1", token))
                if (still.isEmpty()) still = coverFromProvider(provider("https://metadata.provider.plex.tv/library/metadata/$path/images", token))
                if (still.isNotEmpty()) { covers.covers[id] = still; return still }
            }
        }
        covers.misses.add(id)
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
