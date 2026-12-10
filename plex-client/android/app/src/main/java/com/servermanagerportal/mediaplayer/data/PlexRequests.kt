package com.servermanagerportal.mediaplayer.data

/** Request-shape rules from plexDirect.ts that protect the server. */
object PlexRequests {
    /**
     * `guardSectionAll`: a library /all with no type, or type 3/4, makes PMS walk every season or episode
     * (that has crashed the server). Only movie (1), show (2), artist (8) and collection (18) lists pass;
     * tracks (10) only for one artist. Returns null for a blocked request. Page size is clamped.
     */
    fun guardSectionAll(pathAndQuery: String): String? {
        val cut = pathAndQuery.indexOf('?')
        val path = (if (cut >= 0) pathAndQuery.substring(0, cut) else pathAndQuery).trimEnd('/')
        if (!Regex("/library/sections/[^/]+/all$").containsMatchIn(path)) {
            if (Regex("/library/sections/[^/]+/allLeaves$").containsMatchIn(path)) return null
            return pathAndQuery
        }
        val params = PlexQuery.parse(if (cut >= 0) pathAndQuery.substring(cut + 1) else "")
        val type = params.get("type") ?: ""
        val oneArtistTracks = type == "10" && !params.get("artist.id").isNullOrEmpty()
        if (type != "1" && type != "2" && type != "8" && type != "18" && !oneArtistTracks) return null
        val sizeRaw = params.get("X-Plex-Container-Size").takeUnless { it.isNullOrEmpty() } ?: params.get("count")
        val size = sizeRaw?.toDoubleOrNull() ?: 0.0
        val maxSize = if (type == "18") 200 else 80
        if (!size.isFinite() || size <= 0) params.set("X-Plex-Container-Size", "50")
        else if (size > maxSize) params.set("X-Plex-Container-Size", maxSize.toString())
        return "$path?$params"
    }
}
