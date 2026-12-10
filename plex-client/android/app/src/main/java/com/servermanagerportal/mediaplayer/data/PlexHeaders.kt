package com.servermanagerportal.mediaplayer.data

/** `plexHeaders()` in plexDirect.ts: every Plex request carries these. */
object PlexHeaders {
    private val clientProfileExtra = listOf(
        "add-direct-play-profile(type=videoProfile&container=*&protocol=http&videoCodec=*&audioCodec=*&subtitleCodec=srt,ass,ssa,pgs,vobsub,dvbsub,mov_text,eia_608,webvtt,tx3g,subrip)",
        "add-direct-play-profile(type=subtitleProfile&container=*&codec=pgs,vobsub,srt,ass,ssa,dvbsub,webvtt,mov_text,tx3g)",
        "add-transcode-target(type=videoProfile&context=streaming&protocol=hls&container=mpegts&videoCodec=h264,hevc&audioCodec=aac,ac3,eac3&subtitleCodec=srt,ass,ssa,webvtt)",
    ).joinToString("+")

    fun build(clientId: String, token: String? = null): Map<String, String> {
        val h = linkedMapOf(
            "Accept" to "application/json",
            "X-Plex-Product" to "StreamPilot",
            "X-Plex-Version" to "1.0.0",
            "X-Plex-Client-Identifier" to clientId,
            "X-Plex-Platform" to "Android",
            "X-Plex-Platform-Version" to "14",
            "X-Plex-Device" to "Android TV",
            "X-Plex-Device-Name" to "StreamPilot",
            "X-Plex-Provides" to "player,controller",
            "X-Plex-Client-Profile-Extra" to clientProfileExtra,
        )
        if (!token.isNullOrEmpty()) h["X-Plex-Token"] = token
        return h
    }
}
