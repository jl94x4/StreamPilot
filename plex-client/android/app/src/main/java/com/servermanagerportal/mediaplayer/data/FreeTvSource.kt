package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject

/**
 * A free, ad-supported live TV service shown in Live TV after the DVR's own channels: Plex's channels and Pluto TV today.
 * Each one is addressed as a DVR with dvrId [id], so the DVR's source / guide / On Now / tune plumbing carries it, and gets
 * its own tab in the TV guide. A service whose region has no channels (or that refuses this connection) answers with no
 * channels and simply does not show.
 */
interface FreeTvSource {
    /** The dvrId and serverId of the source's channels. */
    val id: String

    /** The tab label. */
    val name: String

    /** The channels for this region and connection, favourites first, numbered from [numberFrom]; empty when switched off or unavailable. */
    fun channels(numberFrom: Int = 1): List<JSONObject>

    fun channelCount(): Int

    /** The source as `/livetv/sources` lists a DVR; null when there are no channels. */
    fun source(numberFrom: Int = 1): JSONObject?

    /** Guide rows for channels [skip] until [skip] + [take] in the window. */
    fun guideRows(startsAt: Long, endsAt: Long, numberFrom: Int = 1, skip: Int = 0, take: Int = 60): List<JSONObject>

    fun onNow(numberFrom: Int = 1): List<JSONObject>

    /** `POST /livetv/tune`: the playable address and the item the player shows. */
    fun tune(body: JSONObject): JSONObject
}

object FreeTv {
    /** Channels that have no ids of their own across services are starred by `<source id>:<channel id>`. */
    fun favoriteKey(sourceId: String, channelId: String) = "$sourceId:$channelId"

    /** Whether an address is one of the free services' streams (no headers go with it, nothing is reported back). */
    fun isFreeSrc(src: String): Boolean = PlexFreeTv.isFreeSrc(src) || PlutoTv.isFreeSrc(src) || SamsungTv.isFreeSrc(src)

    /** The app's free sources, in tab order; each has its own Settings switch. */
    fun forApp(prefs: AppPrefs): List<FreeTvSource> = listOf(PlexFreeTv.forApp(prefs), PlutoTv.forApp(prefs), SamsungTv.forApp(prefs),
        com.servermanagerportal.mediaplayer.data.iptv.XtreamSource.forStore(prefs, com.servermanagerportal.mediaplayer.data.iptv.KeystoreCipher(), HttpUrlTransport(),
            { prefs.get(com.servermanagerportal.mediaplayer.data.iptv.DevMode.KEY) == "1" }, { PlexFreeTv.readFavorites(prefs) }))
}
