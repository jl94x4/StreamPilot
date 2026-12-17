package com.servermanagerportal.mediaplayer.data.iptv

import java.util.zip.CRC32

/** A playlist file read into the same shapes the Xtream lists use, so the sorter and the guide treat both alike. */
class M3uPlaylist(val categories: List<LiveCategory>, val channels: List<LiveChannel>, val urls: Map<Long, String>, val epgUrl: String)

/** `#EXTM3U` / `#EXTINF` reader: tvg-id, tvg-logo, group-title and the name after the comma; any other line is ignored. */
object M3uParser {
    private val ATTR = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(text: String): M3uPlaylist {
        val cats = LinkedHashMap<String, LiveCategory>()
        val channels = ArrayList<LiveChannel>()
        val urls = HashMap<Long, String>()
        var epg = ""
        var attrs: Map<String, String>? = null; var name = ""; var group = ""; var extGroup = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXTM3U", true) -> { val m = attributes(line); epg = (m["url-tvg"] ?: m["x-tvg-url"] ?: "").split(',').firstOrNull().orEmpty().trim() }
                line.startsWith("#EXTINF", true) -> {
                    attrs = attributes(line)
                    name = line.substringAfterLast(',', "").trim().ifEmpty { attrs["tvg-name"].orEmpty() }
                    group = attrs["group-title"].orEmpty().trim().ifEmpty { extGroup }
                }
                line.startsWith("#EXTGRP:", true) -> extGroup = line.substringAfter(':').trim()
                line.startsWith("#") -> {}
                else -> if (attrs != null || name.isNotEmpty()) {
                    val a = attrs ?: emptyMap()
                    val catName = group.ifEmpty { "Other" }
                    val cat = cats.getOrPut(catName.lowercase()) { LiveCategory((cats.size + 1).toString(), catName) }
                    var id = idOf(line); while (urls.containsKey(id)) id++
                    urls[id] = line
                    channels.add(LiveChannel(id, channels.size + 1, name.ifEmpty { a["tvg-name"].orEmpty() }.ifEmpty { "Channel ${channels.size + 1}" }, a["tvg-logo"].orEmpty(), a["tvg-id"].orEmpty(), cat.id, false, 0))
                    attrs = null; name = ""; extGroup = ""
                }
            }
        }
        return M3uPlaylist(cats.values.toList(), channels, urls, epg)
    }

    private fun attributes(line: String): Map<String, String> = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    /** The same address always gets the same id, so favourites and lists survive a refresh. */
    private fun idOf(url: String): Long { val c = CRC32(); c.update(url.toByteArray()); return c.value + 1 }
}
