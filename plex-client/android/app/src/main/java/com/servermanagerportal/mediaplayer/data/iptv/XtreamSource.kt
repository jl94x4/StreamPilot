package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.FreeTvSource
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.KeyValueStore
import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import com.servermanagerportal.mediaplayer.data.LiveTv
import com.servermanagerportal.mediaplayer.data.PlexFreeTv
import com.servermanagerportal.mediaplayer.data.PlexHttpException
import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * The user's own Xtream Codes account as a Live TV source (developer mode). A provider can list tens of thousands of channels, so
 * the guide shows one **category** at a time (the one picked in the chips above it; [KEY_CATEGORY] remembers it) and loads each
 * channel's now / next from the provider only for the rows being drawn. A stream is only opened when a channel is tuned, so the
 * account's connection limit is never used up by the guide, the banner or its preloading.
 */
class XtreamSource(
    private val account: () -> XtreamAccount?,
    private val transport: PlexTransport,
    private val enabled: () -> Boolean,
    private val category: () -> String,
    private val favorites: () -> Set<String> = { emptySet() },
    private val rules: () -> String = { "" },
    private val userLists: () -> Map<String, Set<Long>> = { emptyMap() },
    private val now: () -> Long = System::currentTimeMillis,
    /** Reads an XMLTV address into the programmes between two times (epoch seconds); the app passes [XmltvFetch], tests pass a stub. */
    private val guideLoader: (String, String, Long, Long) -> XmltvGuide? = { u, ua, f, t -> XmltvFetch.load(u, ua, 60_000, f, t) },
) : FreeTvSource {
    override val id = SOURCE_ID
    override val name = SOURCE_NAME

    companion object {
        const val SOURCE_ID = "iptv"
        const val SOURCE_NAME = "IPTV"
        const val KEY_CATEGORY = "iptv.liveCategory"
        /** Most channels one category shows (the guide draws at most this many rows anyway). */
        const val MAX_CHANNELS = 480
        /** How long channel lists and the guide are kept before they are fetched again; set from Settings > IPTV (every time IPTV opens = 5 minutes, then 1, 2, 3 or 6 hours). */
        @Volatile var refreshMs = 60 * 60_000L
        const val KEY_REFRESH = "iptv.refreshMin"
        val REFRESH_MINUTES = listOf(5L, 60L, 120L, 180L, 360L)
        fun refreshMinutes(store: KeyValueStore): Long = store.get(KEY_REFRESH)?.toLongOrNull()?.takeIf { it in REFRESH_MINUTES } ?: 60L
        fun refreshLabel(m: Long) = when (m) { 5L -> "each time IPTV is opened"; 60L -> "every hour"; else -> "every " + (m / 60) + " hours" }
        private const val EPG_TTL_MS = 10 * 60_000L
        private const val EPG_EMPTY_TTL_MS = 2 * 60_000L

        private class Lists(val at: Long, val accountId: String, val rawCategories: List<LiveCategory>, val rawChannels: List<LiveChannel>) {
            var rulesRaw: String? = null; var view: SortedLists? = null
        }
        private class Epg(val at: Long, val entries: List<EpgEntry>)

        @Volatile private var lists: Lists? = null
        private val epg = java.util.concurrent.ConcurrentHashMap<String, Epg>()
        private val pool = Executors.newFixedThreadPool(4) { r -> Thread(r, "iptv-epg").also { it.isDaemon = true } }
        private class GuideState(val accountId: String, val at: Long, val guide: XmltvGuide?)
        @Volatile private var guideState: GuideState? = null
        @Volatile private var guideLoading = false
        @Volatile private var sportsDone: Triple<String, Long, Sports>? = null // account, when, result: the matched page is kept 5 minutes
        private const val GUIDE_RETRY_MS = 90_000L
        @Volatile private var fixturesDone: Pair<Long, Sports>? = null
        fun clearCaches() { sportsDone = null; fixturesDone = null; lists = null; epg.clear(); guideState = null; XmltvFetch.clear(); IptvVod.clearCaches() }

        /** What the cache holds, for Settings > IPTV > Cache. */
        fun cacheInfo(): String {
            val l = lists; val g = guideState
            return (if (l == null) "Channel lists: not loaded" else "Channel lists: " + l.rawChannels.size + " channels in " + l.rawCategories.size + " categories") + "\n" +
                (if (g?.guide == null) "Guide file (XMLTV): not loaded" else "Guide file (XMLTV): " + g.guide.channelCount + " channels")
        }

        fun forStore(store: KeyValueStore, cipher: SecretCipher, transport: PlexTransport, enabled: () -> Boolean, favorites: () -> Set<String>): XtreamSource {
            refreshMs = refreshMinutes(store) * 60_000L; XmltvFetch.freshMs = refreshMs
            val ruleKey = { IptvAccounts(object : KeyValueWriter { override fun get(key: String) = store.get(key); override fun put(key: String, value: String) {}; override fun remove(key: String) {} }, cipher).active()?.id?.let { "iptv.rules.$it" } }
            val readOnly = object : KeyValueWriter {
                override fun get(key: String) = store.get(key)
                override fun put(key: String, value: String) {}
                override fun remove(key: String) {}
            }
            return XtreamSource({ IptvAccounts(readOnly, cipher).active() }, transport, enabled, { store.get(KEY_CATEGORY).orEmpty() }, favorites, { IptvAdult.withFilter(ruleKey()?.let { store.get(it) }.orEmpty(), IptvAdult.shown(store)) }, { activeLists(store, cipher) })
        }

        private fun activeLists(store: KeyValueStore, cipher: SecretCipher): Map<String, Set<Long>> {
            val ro = object : KeyValueWriter { override fun get(key: String) = store.get(key); override fun put(key: String, value: String) {}; override fun remove(key: String) {} }
            val id = IptvAccounts(ro, cipher).active()?.id ?: return emptyMap()
            val l = IptvLists(ro, id)
            return l.names().associateWith { l.ids(it).toSet() }
        }

        const val LIST_PREFIX = "list:"

        private fun s(v: Any?) = Js.str(v).let { if (it == "null") "" else it }
    }

    private var clientFor: Pair<String, XtreamClient>? = null

    private fun client(a: XtreamAccount): XtreamClient {
        val cached = clientFor
        if (cached != null && cached.first == a.id + a.servers.joinToString() + a.userAgent) return cached.second
        return XtreamClient(a, transport, now).also { clientFor = (a.id + a.servers.joinToString() + a.userAgent) to it }
    }

    private fun on(): XtreamAccount? = if (enabled()) account() else null

    private fun load(a: XtreamAccount): Lists? {
        val cached = lists
        if (cached != null && cached.accountId == a.id && now() - cached.at < refreshMs) return cached
        return try {
            val c = client(a)
            Lists(now(), a.id, c.liveCategories(), c.liveChannels()).also { lists = it }
        } catch (_: Exception) { cached?.takeIf { it.accountId == a.id } } // a failed refresh keeps the last list
    }

    /** The provider's lists after the user's sorter rules (kept until the rules or the lists change). Without a sort rule categories go biggest first. */
    private fun view(l: Lists): SortedLists {
        val raw = rules()
        l.view?.let { if (l.rulesRaw == raw) return it }
        val user = IptvRule.listFromJson(raw)
        val all = if (user.any { it.enabled && it.type == IptvRule.SORT_CATEGORIES }) user else listOf(IptvRule(IptvRule.SORT_CATEGORIES, JSONObject().put("by", "count"))) + user
        return IptvRules.apply(l.rawCategories, l.rawChannels, all).also { l.view = it; l.rulesRaw = raw }
    }

    /** The provider's untouched lists, for the sorter's preview. Null when the account did not answer. */
    fun rawLists(): Pair<List<LiveCategory>, List<LiveChannel>>? { val a = on() ?: return null; val l = load(a) ?: return null; return l.rawCategories to l.rawChannels }

    /** What the Sports section shows: [state] is "ready", "loading" (the guide file is still being read) or "none" (the account has no guide file). */
    class Sports(val state: String, val leagues: List<SportsLeague>)

    /** Games found in the guide, by league (after the sorter's hides and renames). Reads the guide in the background the first time, so call again while it says loading. */
    fun sports(): Sports? {
        val a = on() ?: return null
        val l = load(a) ?: return null
        val v = view(l)
        val c = client(a)
        val guide = guideFor(a, c)
        if (guide == null) { val g = guideState; return Sports(if (g != null && g.accountId == a.id) "none" else "loading", emptyList()) }
        val raw = l.rawChannels.associate { it.streamId to it.name }
        val t = now() / 1000
        sportsDone?.let { if (it.first == a.id && t - it.second < 300) return it.third }
        // real fixtures first (leagues, clubs and crests come from the sports feed); when the feed cannot be reached the guide's own titles are used
        val fixtures = try { SportsFeed(transport).fixtures(t) } catch (_: Exception) { null }
        val uk = try { UkListings(transport).listings(t) } catch (_: Exception) { emptyList() }
        if (fixtures != null) return Sports("ready", IptvSports.matchFeed(fixtures, v.channels, { guide.forChannel(it.epgId) }, t, v.categories, uk) { raw[it.streamId] ?: it.name }).also { sportsDone = Triple(a.id, t, it) }
        return Sports("ready", IptvSports.build(v.categories, v.channels, { guide.forChannel(it.epgId) }, t, { raw[it.streamId] ?: it.name }))
    }

    /** The tracker page: every fixture of the next days with its UK channel names; no guide is read. State "offline" when the sports feed cannot be reached. */
    fun sportsFixtures(): Sports? {
        on() ?: return null
        val t = now() / 1000
        fixturesDone?.let { if (t - it.first < 300) return it.second }
        val fixtures = try { SportsFeed(transport).fixtures(t) } catch (_: Exception) { null } ?: return Sports("offline", emptyList())
        val uk = try { UkListings(transport).listings(t) } catch (_: Exception) { emptyList() }
        return Sports("ready", IptvSports.fromFixtures(fixtures, uk, t)).also { fixturesDone = t to it }
    }

    /** Starts reading the guide file in the background (it is only needed to find a game's channels). */
    fun warmGuide() { val a = on() ?: return; load(a); guideFor(a, client(a)) }

    /** The playlist's channels for one game, found when it is opened: UK listing, then the guide around kick-off (when it has been read), then sports channels by name. */
    fun channelsFor(g: SportsGame): SportsGame? {
        val f = g.fixture ?: return g
        val a = on() ?: return null
        val l = load(a) ?: return null
        val v = view(l)
        var guide = guideFor(a, client(a))
        // the guide is what links a game to the playlist's channels: while it is still being read (first look after the app starts) wait for it, up to five minutes, rather than answer with almost nothing
        var waited = 0
        while (guide == null && guideLoading && waited < 300) { try { Thread.sleep(1000) } catch (_: Exception) { break }; waited++; guide = guideFor(a, client(a)) }
        val raw = l.rawChannels.associate { it.streamId to it.name }
        val t = now() / 1000
        val uk = try { UkListings(transport).listings(t) } catch (_: Exception) { emptyList() }
        return IptvSports.matchFeed(listOf(f), v.channels, { c -> guide?.forChannel(c.epgId).orEmpty() }, t, v.categories, uk, true) { raw[it.streamId] ?: it.name }.firstOrNull()?.games?.firstOrNull()?.copy(ukChannels = g.ukChannels)
    }

    /** Forgets what was sorted so the next look applies the saved rules. */
    fun resort() { lists?.view = null }

    /** The category being shown: the remembered one, else the first (the biggest unless a rule says otherwise). */
    private fun selected(l: Lists): LiveCategory? {
        val want = category(); val cats = view(l).categories
        return listCategories(l).firstOrNull { it.id == want } ?: cats.firstOrNull { it.id == want } ?: cats.firstOrNull()
    }

    /** "My lists" as chips (only those with a channel still in the account after the rules). */
    private fun listCategories(l: Lists): List<LiveCategory> {
        val all = view(l).channels.map { it.streamId }.toSet()
        return userLists().filter { (_, ids) -> ids.any { it in all } }.keys.sortedBy { it.lowercase() }.map { LiveCategory(LIST_PREFIX + it, "\u2605 " + it) }
    }

    private fun inCategory(l: Lists, cat: LiveCategory?): List<LiveChannel> =
        view(l).channels.let { all ->
            when {
                cat == null -> all.take(MAX_CHANNELS)
                cat.id.startsWith(LIST_PREFIX) -> { val ids = userLists()[cat.id.removePrefix(LIST_PREFIX)].orEmpty(); all.filter { it.streamId in ids }.take(MAX_CHANNELS) }
                else -> all.filter { it.categoryId == cat.id }.take(MAX_CHANNELS)
            }
        }

    private fun ordered(l: Lists, cat: LiveCategory?): List<LiveChannel> {
        val fav = favorites()
        val list = inCategory(l, cat)
        return list.filter { FreeTv_key(it) in fav } + list.filter { FreeTv_key(it) !in fav }
    }

    private fun FreeTv_key(c: LiveChannel) = com.servermanagerportal.mediaplayer.data.FreeTv.favoriteKey(SOURCE_ID, c.streamId.toString())

    private fun json(c: LiveChannel, number: Int, catName: String, fav: Boolean): JSONObject {
        val id = c.streamId.toString()
        return JSONObject().put("id", id).put("channelKey", id).put("number", number.toString()).put("callSign", c.name).put("title", c.name)
            .put("thumb", c.icon.ifEmpty { null } ?: JSONObject.NULL).put("summary", "").put("group", catName)
            .put("dvrId", SOURCE_ID).put("serverId", SOURCE_ID).put("enabled", true).put("favorite", fav)
    }

    override fun channels(numberFrom: Int): List<JSONObject> {
        val a = on() ?: return emptyList()
        val l = load(a) ?: return emptyList()
        val cat = selected(l)
        val fav = favorites()
        return ordered(l, cat).mapIndexed { i, c -> json(c, numberFrom + i, cat?.name.orEmpty(), FreeTv_key(c) in fav) }
    }

    override fun channelCount(): Int {
        val a = on() ?: return 0
        val l = load(a) ?: return 0
        return inCategory(l, selected(l)).size
    }

    /** The categories (with how many channels each) and the one in view, for the chips above the guide. */
    fun categoryInfo(): JSONObject? {
        val a = on() ?: return null
        val l = load(a) ?: return null
        val sel = selected(l)
        val v = view(l)
        val counts = v.channels.groupingBy { it.categoryId }.eachCount()
        val present = v.channels.map { it.streamId }.toSet()
        val rows = listCategories(l).map { c -> JSONObject().put("id", c.id).put("name", c.name).put("count", userLists()[c.id.removePrefix(LIST_PREFIX)]?.count { it in present } ?: 0) } +
            v.categories.map { JSONObject().put("id", it.id).put("name", it.name).put("count", counts[it.id] ?: 0) }
        return JSONObject().put("category", sel?.id.orEmpty()).put("categoryName", sel?.name.orEmpty())
            .put("categories", JSONArray(rows))
    }

    override fun source(numberFrom: Int): JSONObject? {
        val channels = channels(numberFrom)
        if (channels.isEmpty()) return null
        return JSONObject().put("id", SOURCE_ID).put("serverId", SOURCE_ID).put("serverName", SOURCE_NAME).put("free", true)
            .put("tuners", JSONObject.NULL).put("epgPrefix", "").put("epgPrefixes", JSONArray()).put("channels", JSONArray(channels))
    }

    /** One channel's coming programmes from the provider (cached; an empty answer is remembered for a short while). */
    /** The XMLTV guide, read once in the background (a first look shows the provider's short guide, or nothing, until it is in). */
    private fun guideFor(a: XtreamAccount, c: XtreamClient): XmltvGuide? {
        val g = guideState
        if (g != null && g.accountId == a.id && now() - g.at < (if (g.guide == null) GUIDE_RETRY_MS else refreshMs)) return g.guide
        if (!guideLoading) {
            guideLoading = true
            Thread {
                try {
                    val url = try { c.guideUrl() } catch (_: Exception) { "" }
                    val t = now() / 1000
                    val got = if (url.isEmpty()) null else try { guideLoader(url, a.userAgent, t - 2 * 3600, t + 72 * 3600) } catch (_: Exception) { null }
                    guideState = GuideState(a.id, now(), got)
                } finally { guideLoading = false }
            }.also { it.isDaemon = true; it.name = "iptv-xmltv" }.start()
        }
        return if (g != null && g.accountId == a.id) g.guide else null
    }

    private fun epgOf(c: XtreamClient, streamId: Long): List<EpgEntry> {
        val key = streamId.toString()
        val hit = epg[key]
        if (hit != null && now() - hit.at < (if (hit.entries.isEmpty()) EPG_EMPTY_TTL_MS else EPG_TTL_MS)) return hit.entries
        val got = try { c.shortEpg(streamId, 8) } catch (_: Exception) { emptyList() }
        epg[key] = Epg(now(), got)
        return got
    }

    private fun airings(channel: JSONObject, entries: List<EpgEntry>, startsAt: Long, endsAt: Long): List<JSONObject> =
        entries.filter { it.start < endsAt && it.end > startsAt }.sortedBy { it.start }.map { e ->
            val raw = JSONObject().put("beginsAt", e.start).put("endsAt", e.end).put("ratingKey", "${s(channel.opt("id"))}:${e.start}")
                .put("title", e.title).put("summary", e.description)
            LiveTv.mapLiveTvAiring(raw, channel, LiveTv.Extras(dvrId = SOURCE_ID, serverId = SOURCE_ID))
        }

    override fun guideRows(startsAt: Long, endsAt: Long, numberFrom: Int, skip: Int, take: Int): List<JSONObject> {
        val a = on() ?: return emptyList()
        val page = channels(numberFrom).drop(skip).take(take)
        if (page.isEmpty()) return emptyList()
        val c = client(a)
        // The provider is asked for the visible rows only, four at a time.
        val jobs = page.map { ch -> pool.submit(Callable { epgOf(c, s(ch.opt("id")).toLong()) }) }
        val guide = guideFor(a, c)
        val epgIds = if (guide == null) emptyMap() else (load(a)?.let { l -> view(l).channels.associate { it.streamId.toString() to it.epgId } } ?: emptyMap())
        return page.mapIndexed { i, ch ->
            var entries = try { jobs[i].get() } catch (_: Exception) { emptyList() }
            if (entries.isEmpty() && guide != null) entries = guide.forChannel(epgIds[s(ch.opt("id"))].orEmpty())
            JSONObject().put("channel", ch).put("airings", JSONArray(airings(ch, entries, startsAt, endsAt)))
        }
    }

    /** Not listed on On Now: that needs every channel's guide, which a provider's list is too big for. */
    override fun onNow(numberFrom: Int): List<JSONObject> = emptyList()

    override fun tune(body: JSONObject): JSONObject {
        val a = on() ?: throw PlexHttpException(0, "No IPTV account.")
        val wanted = listOf(body.opt("channelId"), body.opt("channelKey"), body.optJSONObject("item")?.opt("liveChannelId")).map { s(it).trim() }.firstOrNull { it.isNotEmpty() }
            ?: throw PlexHttpException(0, "Pick a channel.")
        val l = load(a) ?: throw PlexHttpException(0, "The IPTV server did not answer.")
        val ch = view(l).channels.firstOrNull { it.streamId.toString() == wanted } ?: l.rawChannels.firstOrNull { it.streamId.toString() == wanted }
            ?: throw PlexHttpException(0, "That channel is not in the account.")
        val c = client(a)
        val given = body.optJSONObject("item")
        val item = JSONObject(given?.toString() ?: "{}")
        val number = s(given?.opt("liveChannelNumber")).ifEmpty { s(body.opt("channelNumber")) }
        item.put("ratingKey", "live:$SOURCE_ID:${ch.streamId}").put("title", s(Js.first(given?.opt("title"), body.opt("title"))).ifEmpty { ch.name })
            .put("type", "liveAiring").put("canPlay", true).put("serverId", SOURCE_ID).put("liveDvrId", SOURCE_ID)
            .put("liveChannelId", ch.streamId.toString()).put("liveChannelNumber", number).put("liveChannelTitle", ch.name)
        if (s(item.opt("thumb")).isEmpty() && ch.icon.isNotEmpty()) item.put("thumb", ch.icon)
        return JSONObject().put("sessionId", "").put("item", item).put("src", c.liveUrl(ch)).put("offsetMs", 0).put("live", true).put("free", true)
            .put("canDirectPlay", true).put("playbackMode", "direct").put("client", "android").put("qualities", JSONArray())
            .put("liveDebug", "iptv channel " + ch.streamId)
    }
}
