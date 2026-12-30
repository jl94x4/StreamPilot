package com.servermanagerportal.mediaplayer.sptv

/**
 * SPTV: the app's own TV guide, built from the owner's Plex library (see virtual-channels-plan.md).
 * Everything in this package is plain Kotlin with no Android types, so the schedule engine is unit-tested with a fake clock and seed.
 */

/** How one track (a show, a season, a pool of films) hands out its next title. */
enum class Order {
    /** Any episode to begin with (chosen once), then the one after it, every time the track comes up. */
    SEQ_RANDOM_START,
    /** From the first title. */
    SEQ_FROM_START,
    /** From the first unwatched title (the first one when all are watched), then in order. */
    SEQ_FROM_UNWATCHED,
    /** Random, none repeated until every title has aired. */
    SHUFFLE_BAG,
    /** Random, repeats allowed (never the same title twice in a row). */
    RANDOM,
    /** In order, newest added first. */
    NEWEST_FIRST,
    /** In order, oldest added first. */
    OLDEST_FIRST,
    /** In order, newest release first. */
    RELEASE_NEWEST,
    /** In order, oldest release first. */
    RELEASE_OLDEST,
    /** In order, by title A to Z. */
    ALPHABETICAL,
    /** In order, best rated first. */
    BEST_RATED,
    /** In order, shortest first. */
    SHORTEST_FIRST,
    /** A show: the latest season first, each season in episode order. */
    LATEST_SEASON_FIRST,
    /** A show: seasons in a random order (fixed per channel), each season in episode order. */
    SEASONS_SHUFFLED,
}

/** How the channel chooses which track comes next. */
enum class PickMode {
    /** Every track once per round, in a new random order each round (weights add copies). */
    ROTATION,
    /** Weighted random each time. */
    RANDOM,
}

/** What a track does after its last title. */
enum class AtEnd { WRAP, DROP }

enum class Kind { PROGRAMME, FILLER }

/** One playable title (an episode, a film, a trailer). [serverId] says which server owns [key]. */
data class Item(
    val key: String,
    val serverId: String,
    val title: String,
    val showTitle: String,
    val season: Int,
    val episode: Int,
    val durationMs: Long,
    val addedAtMs: Long = 0,
    val watched: Boolean = false,
    /** Library paths of the poster and the background (resolved against the item's server when drawn). */
    val thumb: String = "",
    val art: String = "",
    /** Release date as Plex gives it (yyyy-mm-dd), or empty. */
    val released: String = "",
    /** Audience (else critic) rating, 0 when none. */
    val rating: Double = 0.0,
)

enum class SourceKind {
    /** One show: its episodes (specials left out) are the track. */
    SHOW,
    /** A pool of films from a library section narrowed by Plex filters ([SourceRef.query]). */
    MOVIE_FILTER,
    /** A collection of films, as one pool. */
    COLLECTION,
    /** A playlist, as one pool. */
    PLAYLIST,
}

/** Where a track's titles come from: a server and what to ask it for. [key] is a rating key, or a library section for [SourceKind.MOVIE_FILTER]. */
data class SourceRef(
    val kind: SourceKind,
    val serverId: String,
    val key: String = "",
    val title: String = "",
    val query: String = "",
    val thumb: String = "", // the show's poster path on its server, for the pickers (not part of what a track reads)
)

/** One show (or pool of films) in a channel: its own place in its own order. */
data class Track(
    val id: String,
    val order: Order = Order.SEQ_RANDOM_START,
    val weight: Int = 1,
    val atEnd: AtEnd = AtEnd.WRAP,
    val source: SourceRef? = null,
)

/** Days of the week as bits: 1 = Monday ... 64 = Sunday. */
object Days {
    const val ALL = 127
    const val WEEKDAYS = 31
    const val WEEKEND = 96
    fun bit(dayIndexMonday0: Int) = 1 shl dayIndexMonday0
}

/** A block of the day ([startMin] to [endMin] minutes after midnight, 1440 = midnight; an end before the start runs past midnight) on [days], with the shows allowed in it. */
data class Daypart(val days: Int, val startMin: Int, val endMin: Int, val trackIds: List<String>)

/** One show at a set time on [days]: [minute] minutes after midnight. */
data class Pin(val trackId: String, val days: Int, val minute: Int)

data class Channel(
    val id: String,
    val name: String,
    val number: Int,
    val tracks: List<Track>,
    val pick: PickMode = PickMode.ROTATION,
    val fillers: Boolean = true,
    val breakMinMs: Long = 150_000,
    val breakMaxMs: Long = 300_000,
    /** Programmes start on the half hour, the gap before each filled with trailers (falls back to back to back when there are none). */
    val slots: Boolean = false,
    /** Titles Plex marks as watched never play on this channel. */
    val hideWatched: Boolean = false,
    /** Stay on one show for this many episodes in a row (0 = off). */
    val blockEpisodes: Int = 0,
    /** Or for about this many minutes in a row: the episode that crosses it is finished (0 = off). */
    val blockMinutes: Int = 0,
    /** Starred: listed first in the guide. */
    /** Time-of-day blocks: inside one, only its shows play. The first block that fits the time wins; outside every block all shows play. */
    val dayparts: List<Daypart> = emptyList(),
    /** Shows that start at a set time (the next programme change after it). A pinned show plays only then. */
    val pins: List<Pin> = emptyList(),
    /** Every day repeats the same lineup at the same times. */
    val repeatDay: Boolean = false,
    /** When this channel was last changed (epoch ms): the newest change wins when two devices sync. */
    val updatedMs: Long = 0,
    val favorite: Boolean = false,
    /** Left out of the guide (kept, and brought back from the maker). */
    val hidden: Boolean = false,
    val seed: Long,
)

/** One entry in the guide. A filler has no [trackId]. */
data class Programme(
    val channelId: String,
    val startMs: Long,
    val endMs: Long,
    val kind: Kind,
    val key: String,
    val serverId: String,
    val trackId: String,
    val title: String,
    val showTitle: String,
    val season: Int,
    val episode: Int,
    val thumb: String = "",
    val art: String = "",
)

/** A track's place. [lastKey] is the title scheduled last, [index] where it was, [bag] the unaired titles of a shuffle round. */
data class Cursor(
    val lastKey: String? = null,
    val index: Int = -1,
    val bag: List<String> = emptyList(),
    val ended: Boolean = false,
)

/** Everything kept for a channel between runs: the guide and every place in it. */
data class ChannelState(
    val rng: Long,
    val endMs: Long = 0,
    val programmes: List<Programme> = emptyList(),
    val cursors: Map<String, Cursor> = emptyMap(),
    val rotationBag: List<String> = emptyList(),
    val lastTrack: String? = null,
    val recentFillers: List<String> = emptyList(),
    /** For [Channel.repeatDay]: the first full day, kept to copy, and where it starts. */
    val template: List<Programme> = emptyList(),
    val templateStart: Long = 0,
    /** The last time each pin (by its place in the channel's list) was played or skipped over. */
    val pinDone: Map<Int, Long> = emptyMap(),
) {
    companion object {
        fun fresh(channel: Channel) = ChannelState(rng = channel.seed)
    }
}

/** What the engine needs to know about the library. */
interface SptvLibrary {
    /** The track's titles in their natural order (season, episode), with durations. */
    fun items(track: Track): List<Item>

    /** Trailers and extras for the breaks between programmes. */
    fun fillers(channel: Channel): List<Item>
}
