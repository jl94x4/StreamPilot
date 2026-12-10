package com.servermanagerportal.mediaplayer.data

import java.net.URI
import java.net.URLEncoder

/**
 * Kotlin port of `libraryImagePath` and `imageUrl` in client/plex-client/plexDirect.ts.
 * Output must stay byte-identical to the JS (parameter order and encoding included).
 */
object PlexImages {
    /** Library-relative path of an image URL, or "" when it is not a /library/ or /hubs/ path. */
    fun libraryImagePath(value: String?): String {
        var raw = (value ?: "").trim()
        if (raw.isEmpty()) return ""
        val libraryIdx = raw.indexOf("/library/")
        val hubsIdx = raw.indexOf("/hubs/")
        val idx = if (libraryIdx >= 0) libraryIdx else hubsIdx
        if (idx > 0) raw = raw.substring(idx)
        if (!raw.startsWith("/library/") && !raw.startsWith("/hubs/")) return ""
        return raw.substringBefore('#').substringBefore('?')
    }

    /** `imageUrl()`: photo-transcoder URL, the original file when [original], or null. */
    fun imageUrl(
        server: PlexServer?,
        path: String?,
        width: Int,
        height: Int,
        crop: Boolean = true,
        quality: Int = 90,
        original: Boolean = false,
    ): String? {
        var value = (path ?: "").trim()
        if (value.isEmpty() || server == null) return null
        if (Regex("^https?://", RegexOption.IGNORE_CASE).containsMatchIn(value)) {
            val library = libraryImagePath(value)
            if (library.isEmpty()) return value
            value = library
        }
        val rooted = if (value.startsWith("/")) value else "/$value"
        val origin = originOf(server.uri)
        if (original) {
            // `new URL(path, base)` + searchParams.set: an existing query is re-serialised, then the token goes last.
            val query = PlexQuery.parse(rooted.substringAfter('?', ""))
            query.set("X-Plex-Token", server.accessToken)
            return "$origin${rooted.substringBefore('?')}?$query"
        }
        val q = StringBuilder()
        q.append("width=").append(width)
        q.append("&height=").append(height)
        if (crop) q.append("&minSize=1")
        q.append("&upscale=0")
        q.append("&quality=").append(quality)
        q.append("&url=").append(enc(rooted))
        q.append("&X-Plex-Token=").append(enc(server.accessToken))
        return "$origin/photo/:/transcode?$q"
    }

    // `new URL('/x', base)` keeps only scheme://host[:port] of the base.
    private fun originOf(uri: String): String {
        val u = URI(uri.trim())
        return "${u.scheme}://${u.rawAuthority}"
    }

    // URLSearchParams form encoding: space -> '+', unreserved = A-Za-z0-9 * - . _
    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")
}
