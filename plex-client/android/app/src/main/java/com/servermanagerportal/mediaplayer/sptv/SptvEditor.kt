package com.servermanagerportal.mediaplayer.sptv

import org.json.JSONObject
import java.net.URLEncoder

/** A library on one server that SPTV can draw from. [type] is "show" or "movie". */
data class Library(val serverId: String, val serverName: String, val key: String, val title: String, val type: String)

/** A genre or a collection in a library. */
data class Choice(val key: String, val title: String)

/** How a channel starts in the editor: each one is a short path to a first channel. */
enum class Start { ONE_SHOW, SEVERAL_SHOWS, SHOWS_BY_GENRE, SHOW_COLLECTION, MOVIES, RECENT_SHOWS }

/** What the editor holds while a channel is being made or changed. */
data class Draft(
    val name: String,
    val number: Int,
    val sources: List<SourceRef>,
    val order: Order,
    val fillers: Boolean = false,
    val slots: Boolean = false,
    val pick: PickMode = PickMode.ROTATION,
    val hideWatched: Boolean = false,
    val blockEpisodes: Int = 0,
    val blockMinutes: Int = 0,
    /** How often each show plays, by track id (1 when a show is not listed). */
    val weights: Map<String, Int> = emptyMap(),
    val dayparts: List<Daypart> = emptyList(),
    val pins: List<Pin> = emptyList(),
    val repeatDay: Boolean = false,
)

/** Reading the answers the editor's pickers need. Pure parsing, so it is tested without a server. */
object SptvBrowse {
    private fun list(data: JSONObject?, name: String): List<JSONObject> {
        val c = data?.optJSONObject("MediaContainer") ?: data ?: return emptyList()
        val a = c.optJSONArray(name) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    /** The show and film libraries of a server (music and photos are left out). */
    fun libraries(data: JSONObject?, serverId: String, serverName: String): List<Library> = list(data, "Directory")
        .filter { it.optString("type") == "show" || it.optString("type") == "movie" }
        .filter { it.optString("key").isNotEmpty() }
        .map { Library(serverId, serverName, it.optString("key"), it.optString("title"), it.optString("type")) }

    /** Genres of a library: the key is what a `genre=` filter wants. */
    fun genres(data: JSONObject?): List<Choice> = list(data, "Directory")
        .filter { it.optString("key").isNotEmpty() && it.optString("title").isNotEmpty() }
        .map { Choice(it.optString("key"), it.optString("title")) }

    /** The video playlists of a server. */
    fun playlists(data: JSONObject?): List<Choice> = list(data, "Metadata")
        .filter { it.optString("ratingKey").isNotEmpty() && it.optString("title").isNotEmpty() && it.optString("playlistType").ifEmpty { "video" } == "video" }
        .map { Choice(it.optString("ratingKey"), it.optString("title")) }

    /** Collections of a library, as shown in Plex. */
    fun collections(data: JSONObject?): List<Choice> = list(data, "Metadata")
        .filter { it.optString("ratingKey").isNotEmpty() && it.optString("title").isNotEmpty() }
        .map { Choice(it.optString("ratingKey"), it.optString("title")) }

    /** The shows a server's search found (people, films and episodes are left out). */
    fun hubShows(data: JSONObject?, serverId: String): List<SourceRef> {
        val out = ArrayList<SourceRef>()
        for (hub in list(data, "Hub")) {
            val a = hub.optJSONArray("Metadata") ?: continue
            for (i in 0 until a.length()) {
                val m = a.optJSONObject(i) ?: continue
                if (m.optString("type") == "show" && m.optString("ratingKey").isNotEmpty())
                    out.add(SourceRef(SourceKind.SHOW, serverId, m.optString("ratingKey"), m.optString("title"), thumb = m.optString("thumb")))
            }
        }
        return out.distinctBy { it.key }
    }
}

/** Reads from Plex for the editor's pickers: libraries, genres, collections, searches and counts. Few small requests, each by itself. */
class SptvBrowser(private val api: SptvPlexApi, private val reader: SptvReader) {
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun libraries(servers: List<Pair<String, String>>): List<Library> = servers.flatMap { (id, name) ->
        SptvBrowse.libraries(api.get(id, "/library/sections"), id, name)
    }

    fun genres(lib: Library): List<Choice> = SptvBrowse.genres(api.get(lib.serverId, "/library/sections/${enc(lib.key)}/genre"))
    fun collections(lib: Library): List<Choice> = SptvBrowse.collections(api.get(lib.serverId, "/library/sections/${enc(lib.key)}/collections"))
    /** Studios (for shows, the network) of a library: the key is what a `studio=` filter wants. */
    fun studios(lib: Library): List<Choice> = SptvBrowse.genres(api.get(lib.serverId, "/library/sections/${enc(lib.key)}/studio"))
    /** Age ratings in use in a library (PG, 15, TV-MA...). */
    fun certificates(lib: Library): List<Choice> = SptvBrowse.genres(api.get(lib.serverId, "/library/sections/${enc(lib.key)}/contentRating"))
    fun playlists(serverId: String): List<Choice> = SptvBrowse.playlists(api.get(serverId, "/playlists?playlistType=video&smart=0"))

    /** Shows matching [q] on every given server, in server order. */
    fun searchShows(serverIds: List<String>, q: String): List<SourceRef> = serverIds.flatMap { id ->
        SptvBrowse.hubShows(api.get(id, "/hubs/search?query=${enc(q)}&limit=12"), id)
    }

    /** How many titles a source holds, for the "about N" line. Null when the server did not say. */
    fun count(ref: SourceRef, shows: Boolean): Int? {
        val path = when (ref.kind) {
            SourceKind.MOVIE_FILTER -> "/library/sections/${enc(ref.key)}/all?type=${if (shows) 2 else 1}${if (ref.query.isNotEmpty()) "&${ref.query}" else ""}&X-Plex-Container-Start=0&X-Plex-Container-Size=0"
            SourceKind.COLLECTION -> "/library/collections/${enc(ref.key)}/children?X-Plex-Container-Start=0&X-Plex-Container-Size=0"
            SourceKind.PLAYLIST -> "/playlists/${enc(ref.key)}/items?X-Plex-Container-Start=0&X-Plex-Container-Size=0"
            SourceKind.SHOW -> return 1
        }
        val data = api.get(ref.serverId, path) ?: return null
        return SptvParse.total(data)
    }

    /** The shows behind a filter or collection, as one source each: [max] of them, picked at random (or the first ones) when there are more. */
    fun showsFor(ref: SourceRef, max: Int, seed: Long, random: Boolean = true): List<SourceRef>? {
        val all = reader.showsIn(ref) ?: return null
        return if (all.size <= max) all else if (random) all.shuffled(java.util.Random(seed)).take(max) else all.take(max)
    }
}

object SptvEditor {
    const val MAX_SHOWS = 30

    /** The plain-language orders offered for shows (every show keeps its own place) and for a pool of films. */
    fun orderChoices(films: Boolean, playlist: Boolean = false): List<Pair<Order, String>> = if (films) (if (playlist) listOf(Order.SEQ_FROM_START to "In the playlist's order") else emptyList()) + listOf(
        Order.SHUFFLE_BAG to "Random, no repeats until all have played",
        Order.RANDOM to "Random, repeats allowed",
        Order.NEWEST_FIRST to "Newest added first",
        Order.OLDEST_FIRST to "Oldest added first",
        Order.RELEASE_NEWEST to "Newest release first",
        Order.RELEASE_OLDEST to "Oldest release first",
        Order.ALPHABETICAL to "A to Z",
        Order.BEST_RATED to "Best rated first",
        Order.SHORTEST_FIRST to "Shortest first",
    ) else listOf(
        Order.SEQ_RANDOM_START to "In order, starting at a random episode",
        Order.SEQ_FROM_START to "In order, from the first episode",
        Order.SEQ_FROM_UNWATCHED to "In order, from the first one I have not watched",
        Order.LATEST_SEASON_FIRST to "Latest season first, each in order",
        Order.SEASONS_SHUFFLED to "Seasons in a random order, each in order",
        Order.SHUFFLE_BAG to "Random episodes, no repeats until all have played",
        Order.RANDOM to "Random episodes, repeats allowed",
    )

    fun orderLabel(order: Order, films: Boolean): String = orderChoices(films).firstOrNull { it.first == order }?.second ?: order.name

    fun defaultOrder(films: Boolean) = if (films) Order.SHUFFLE_BAG else Order.SEQ_RANDOM_START

    /** True when the channel is one pool of films (not shows). */
    fun isFilms(sources: List<SourceRef>) = sources.isNotEmpty() && sources.all { it.kind != SourceKind.SHOW }

    /** The channel number a new channel gets: one above the highest in use (1 when there are none). */
    fun nextNumber(existing: List<Channel>): Int = (existing.maxOfOrNull { it.number } ?: 0) + 1

    /** A ready-made way to narrow a library: what it is called, one line about it, the Plex filter and the name a channel made from it gets. */
    class Preset(val title: String, val desc: String, val query: String, val name: String)

    /** Starting points for a film channel (all Plex data: ratings, runtimes, resolutions, years). [year] is the current year. */
    fun filmPresets(year: Int): List<Preset> = listOf(
        Preset("Any film", "Everything in the library.", "", "Movie night"),
        Preset("Films I have not watched", "Only what is still unseen.", filterQuery(null, true, null), "Unwatched films"),
        Preset("Added in the last 30 days", "New arrivals.", filterQuery(null, false, 30), "New films"),
        Preset("Top rated", "Audience rating of 7.5 or more.", "audienceRating%3E%3E=7.5", "Top rated films"),
        Preset("Recent releases", "Out in the last two years.", "year%3E%3E=${year - 2}", "Recent films"),
        Preset("Short films", "Under 90 minutes.", "duration%3C%3C=5400000", "Short films"),
        Preset("4K films", "Only the 4K ones.", "resolution=4k", "4K films"),
        Preset("1080p films", "Full HD ones.", "resolution=1080", "1080p films"),
        Preset("Long films", "Over two hours.", "duration%3E%3E=7200000", "Long films"),
        Preset("Classics", "Made before 1980.", "year%3C%3C=1979", "Classic films"),
        Preset("Critics' favourites", "Critic rating of 8 or more.", "rating%3E%3E=8", "Critics' favourites"),
    )

    /** Starting points for a mix of shows. */
    fun showPresets(): List<Preset> = listOf(
        Preset("Shows I have not finished", "Shows with episodes you have not watched.", filterQuery(null, true, null), "Unwatched shows"),
        Preset("Top rated", "Audience rating of 8 or more.", "audienceRating%3E%3E=8", "Top rated shows"),
        Preset("Added in the last 30 days", "New shows in your library.", filterQuery(null, false, 30), "New shows"),
        Preset("Recently added", "The newest shows first.", "sort=addedAt%3Adesc", "Recently added"),
    )

    /** The decades offered, newest first, for [year] the current year. */
    fun decades(year: Int): List<Int> = ((year / 10) * 10 downTo 1950 step 10).toList()

    fun decadeQuery(decade: Int) = "decade=$decade"

    fun decadeLabel(decade: Int) = "${decade}s"

    /** A Plex filter for films: a genre, unwatched only, and/or added within so many days. Empty when there is nothing to narrow by. */
    fun filterQuery(genreKey: String?, unwatched: Boolean, addedWithinDays: Int?): String = listOfNotNull(
        genreKey?.takeIf { it.isNotEmpty() }?.let { "genre=${URLEncoder.encode(it, "UTF-8")}" },
        if (unwatched) "unwatched=1" else null,
        addedWithinDays?.takeIf { it > 0 }?.let { "addedAt%3E%3E=-${it}d" },
    ).joinToString("&")

    fun certificateQuery(key: String) = "contentRating=${URLEncoder.encode(key, "UTF-8")}"
    /** Time blocks and pins only name shows still in the channel (a removed show drops out of them; a block left with none is dropped). */
    fun cleanParts(d: Draft): List<Daypart> {
        val ids = d.sources.map { trackId(it) }.toSet()
        return d.dayparts.map { p -> p.copy(trackIds = p.trackIds.filter { it in ids }) }.filter { it.trackIds.isNotEmpty() }
    }
    fun cleanPins(d: Draft): List<Pin> { val ids = d.sources.map { trackId(it) }.toSet(); return d.pins.filter { it.trackId in ids } }

    /** "Mon to Fri", "Weekends", "Every day" or a list of day names. */
    fun daysLabel(days: Int): String {
        val names = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
        return when (days) {
            Days.ALL -> "Every day"; Days.WEEKDAYS -> "Mon to Fri"; Days.WEEKEND -> "Weekends"
            else -> names.filterIndexed { i, _ -> days and Days.bit(i) != 0 }.joinToString(" ")
        }
    }

    fun minuteLabel(m: Int) = "%02d:%02d".format(m / 60 % 24, m % 60)

    /** The order a source plays in: the channel's order for shows; films mixed into a show channel shuffle, a playlist keeps its own order. */
    fun orderFor(s: SourceRef, d: Draft): Order = when {
        isFilms(d.sources) || s.kind == SourceKind.SHOW -> d.order
        s.kind == SourceKind.PLAYLIST -> Order.SEQ_FROM_START
        else -> Order.SHUFFLE_BAG
    }

    private val GENRE_FIRST = listOf("comedy", "drama", "crime", "action", "adventure", "animation", "documentary", "fantasy", "horror", "mystery", "romance", "science fiction", "thriller", "family", "history", "reality", "western")

    /** The genres worth a channel each: the well-known ones in a sensible order, no near-duplicates, at most [max]. */
    fun autoGenres(all: List<Choice>, max: Int = 12): List<Choice> {
        val picked = GENRE_FIRST.mapNotNull { g -> all.firstOrNull { it.title.equals(g, ignoreCase = true) } }
        val rest = all.filter { it !in picked && GENRE_FIRST.none { g -> it.title.contains(g, ignoreCase = true) || g.contains(it.title, ignoreCase = true) } }.sortedBy { it.title.lowercase() }
        return (picked + rest).take(max)
    }

    /** The channels with [id] moved one place up (-1) or down (+1) the number order: it swaps numbers with its neighbour. Unchanged at an end. */
    fun moved(channels: List<Channel>, id: String, by: Int): List<Channel> {
        val sorted = channels.sortedBy { it.number }
        val i = sorted.indexOfFirst { it.id == id }
        val j = i + by
        if (i < 0 || j !in sorted.indices) return sorted
        return sorted.mapIndexed { k, c -> when (k) { i -> c.copy(number = sorted[j].number); j -> c.copy(number = sorted[i].number); else -> c } }
    }

    /** A copy of a channel: new id, the next free number, "copy" in its name, its own random start. Hidden and starred are not copied. */
    fun duplicate(c: Channel, id: String, number: Int, seed: Long) = c.copy(id = id, number = number, name = c.name + " copy", seed = seed, favorite = false, hidden = false)

    fun studioQuery(key: String) = "studio=${URLEncoder.encode(key, "UTF-8")}"

    fun trackId(s: SourceRef) = "${s.serverId}:${s.kind.name}:${s.key}:${s.query}"

    /** A name for a channel that has none: the one source's title, or the first with how many more. */
    fun defaultName(sources: List<SourceRef>): String {
        val titles = sources.map { it.title }.filter { it.isNotBlank() }.distinct()
        return when {
            titles.isEmpty() -> "My channel"
            titles.size == 1 -> titles[0]
            titles.size == 2 -> titles[0] + " & " + titles[1]
            else -> titles[0] + " & " + (titles.size - 1) + " more"
        }
    }

    /** A new channel from a finished draft. */
    fun channel(d: Draft, id: String, seed: Long): Channel = Channel(
        id = id,
        name = d.name.ifBlank { defaultName(d.sources) },
        number = d.number,
        tracks = d.sources.distinctBy { trackId(it) }.map { Track(trackId(it), orderFor(it, d), d.weights[trackId(it)] ?: 1, AtEnd.WRAP, it) },
        pick = d.pick,
        hideWatched = d.hideWatched,
        blockEpisodes = d.blockEpisodes,
        blockMinutes = d.blockMinutes,
        dayparts = cleanParts(d), pins = cleanPins(d), repeatDay = d.repeatDay,
        fillers = false, // programmes play back to back
        slots = false,
        seed = seed,
    )

    /** The draft of an existing channel, for editing. */
    fun draft(c: Channel): Draft = Draft(c.name, c.number, c.tracks.mapNotNull { it.source }, c.tracks.firstOrNull()?.order ?: Order.SEQ_RANDOM_START, c.fillers, c.slots, c.pick, c.hideWatched, c.blockEpisodes, c.blockMinutes, c.tracks.associate { it.id to it.weight }, c.dayparts, c.pins, c.repeatDay)

    /**
     * The channel after an edit. Tracks already there keep their id (so their place in the guide stays); a new source gets a new track; a source
     * left out drops its track. The order applies to every track.
     */
    fun apply(c: Channel, d: Draft): Channel {
        val old = c.tracks.associateBy { it.id }
        val tracks = d.sources.distinctBy { trackId(it) }.map { s -> old[trackId(s)]?.copy(order = orderFor(s, d), weight = d.weights[trackId(s)] ?: old[trackId(s)]!!.weight) ?: Track(trackId(s), orderFor(s, d), d.weights[trackId(s)] ?: 1, AtEnd.WRAP, s) }
        return c.copy(name = d.name.ifBlank { defaultName(d.sources) }, number = d.number, tracks = tracks, pick = d.pick, hideWatched = d.hideWatched, blockEpisodes = d.blockEpisodes, blockMinutes = d.blockMinutes, dayparts = cleanParts(d), pins = cleanPins(d), repeatDay = d.repeatDay, fillers = false, slots = false)
    }

    /** True when an edit changes what the guide was built from (so the guide made so far no longer fits and starts again). */
    fun needsRebuild(before: Channel, after: Channel): Boolean {
        val b = before.tracks.associateBy { it.id }; val a = after.tracks.associateBy { it.id }
        return before.slots != after.slots || before.hideWatched != after.hideWatched || before.blockEpisodes != after.blockEpisodes || before.blockMinutes != after.blockMinutes || before.dayparts != after.dayparts || before.pins != after.pins || before.repeatDay != after.repeatDay || before.pick != after.pick || b.keys.any { it !in a } || a.any { (id, t) -> b[id]?.order != null && (b[id]?.order != t.order || b[id]?.weight != t.weight) }
    }
}
