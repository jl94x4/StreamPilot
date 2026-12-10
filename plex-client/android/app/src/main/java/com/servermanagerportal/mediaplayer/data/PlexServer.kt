package com.servermanagerportal.mediaplayer.data

/** A Plex server the app talks to (`PlexServer` in plexDirect.ts). [local] is null on servers saved before the flag existed. */
data class PlexServer(
    val id: String,
    val name: String,
    val uri: String,
    val accessToken: String,
    val local: Boolean? = null,
)
