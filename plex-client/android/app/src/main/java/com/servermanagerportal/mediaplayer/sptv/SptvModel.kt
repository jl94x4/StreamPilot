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
)

/** One show (or pool of films) in a channel: its own place in its own order. */
data class Track(
    val id: String,
    val order: Order = Order.SEQ_RANDOM_START,
    val weight: Int = 1,
    val atEnd: AtEnd = AtEnd.WRAP,
    val source: SourceRef? = null,
)

data class Channel(
    val id: String,
    val name: String,
    val number: Int,
    val tracks: List<Track>,
    val pick: PickMode = PickMode.ROTATION,
    val fillers: Boolean = true,
    val breakMinMs: Long = 150_000,
    val breakMaxMs: Long = 300_000,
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
