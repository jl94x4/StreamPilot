package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.text.Collator
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * `GET /libraries/{key}/filters` and `GET /libraries/{key}/collections` of plexDirect.ts: the option lists behind the
 * Library's Sort / Filters sheet (one Plex facet request each, run together, a failed one reads as an empty list) and the
 * Collections tab's list. Only the movie / show / artist libraries pin a type, as in the JS.
 */
class LibraryFacets(private val client: PlexClient, private val state: PlexState, private val sub: ItemSubRoutes) {
    companion object {
        const val FILTER_FACET_CAP = 250
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }

        /** `localeCompare(b, undefined, { numeric: true })`: digit runs compare as numbers, the rest by the collator. */
        fun numericCompare(a: String, b: String, collator: Collator = Collator.getInstance(Locale.ROOT)): Int {
            val runs = Regex("(\\d+)|(\\D+)")
            val x = runs.findAll(a).map { it.value }.toList()
            val y = runs.findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(x.size, y.size)) {
                val p = x[i]; val q = y[i]
                val digits = p[0].isDigit() && q[0].isDigit()
                val c = if (digits) p.trimStart('0').let { l -> q.trimStart('0').let { r -> if (l.length != r.length) l.length.compareTo(r.length) else l.compareTo(r) } }
                else collator.compare(p, q)
                if (c != 0) return c
            }
            return x.size.compareTo(y.size)
        }

        /** `mapFirstCharacters`: the A-Z bar's `{key, title}` rows from Plex's firstCharacter directories. */
        fun mapFirstCharacters(data: JSONObject?): List<Pair<String, String>> {
            val rows = PlexClient.asList(PlexClient.containerOf(data).opt("Directory")).map { row ->
                val title = Js.str(row.opt("title")).trim()
                val key = Js.str(row.opt("key")).trim()
                val fast = Js.str(row.opt("fastKey"))
                val fromFast = Regex("[?&]firstCharacter=([^&]+)", RegexOption.IGNORE_CASE).find(fast)
                val value = if (fromFast != null) decode(fromFast.groupValues[1]) else if (key.isNotEmpty() && !key.startsWith("/")) key else title
                val fromCode = if (Regex("^\\d+$").matches(value) && value.toDouble() >= 32 && value.toDouble() < 127) value.toInt().toChar().toString() else ""
                val label = if (title.isNotEmpty() && title.length <= 3) title else fromCode.ifEmpty { value.take(2) }
                val jump = if (label.length == 1) label.uppercase() else if (label == "#") "#" else fromCode.ifEmpty { value }
                jump to (if (label.length == 1) label.uppercase() else label.ifEmpty { jump })
            }.filter { it.first.isNotEmpty() && it.second.isNotEmpty() && it.first.length <= 8 && !Regex("[&=\\s]").containsMatchIn(it.first) }
            val seen = HashSet<String>()
            val collator = Collator.getInstance(Locale.ROOT)
            return rows.filter { seen.add(it.first) }.sortedWith { a, b -> numericCompare(a.second, b.second, collator) }
        }

        private fun decode(s: String) = try { URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") } catch (_: Exception) { s }
    }

    private val browse = LibraryBrowse(client, state)

    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    private fun pms(server: PlexServer, path: String, timeoutMs: Int = 8000): JSONObject? = try { client.pms(path, server, timeoutMs) } catch (_: Exception) { null }

    private fun rows(list: List<Pair<String, String>>) = JSONArray(list.map { JSONObject().put("key", it.first).put("title", it.second) })

    fun filters(libraryKey: String): JSONObject {
        val (server, section) = browse.splitKey(libraryKey)
        server ?: throw PlexHttpException(0, "No Plex server")
        val sectionRow = client.mapSections(pms(server, "/library/sections")).firstOrNull { it.key == section }
        val pinned = LibraryBrowse.sectionAllType(sectionRow?.type ?: "")
        val typeQs = if (pinned.isNotEmpty()) "type=${enc(pinned)}&" else ""
        fun facet(name: String): List<Pair<String, String>> =
            try { sub.mapFilterFacet(client.pms("/library/sections/${enc(section)}/$name?${typeQs}X-Plex-Container-Size=$FILTER_FACET_CAP", server, 8000), name) } catch (_: Exception) { emptyList() }
        val video = pinned == "1" || pinned == "2"
        val movie = pinned == "1"
        val wanted = listOf(
            "genre" to true, "decade" to true, "year" to true, "contentRating" to true, "resolution" to true, "studio" to true,
            "network" to (pinned == "2"), "country" to true, "collection" to true, "audioLanguage" to true, "subtitleLanguage" to true,
            "actor" to video, "director" to video, "writer" to video, "producer" to video, "label" to video,
            "videoCodec" to movie, "audioCodec" to movie, "audioLayout" to movie,
        )
        val jobs = wanted.map { (name, on) -> pool.submit(Callable { if (on) facet(name) else emptyList() }) }
        val letters = pool.submit(Callable {
            try { mapFirstCharacters(client.pms("/library/sections/${enc(section)}/firstCharacter?${typeQs}X-Plex-Container-Size=50", server, 8000)) } catch (_: Exception) { emptyList() }
        })
        val by = wanted.indices.associate { wanted[it].first to jobs[it].get() }
        val out = JSONObject()
        for ((name, key) in listOf(
            "videoCodec" to "videoCodecs", "audioCodec" to "audioCodecs", "audioLayout" to "audioLayouts", "genre" to "genres", "decade" to "decades",
            "year" to "years", "contentRating" to "contentRatings", "resolution" to "resolutions", "studio" to "studios", "network" to "networks",
            "country" to "countries", "collection" to "collections", "audioLanguage" to "audioLanguages", "subtitleLanguage" to "subtitleLanguages",
            "actor" to "actors", "director" to "directors", "writer" to "writers", "producer" to "producers", "label" to "labels",
        )) out.put(key, rows(by[name] ?: emptyList()))
        out.put("letters", rows(letters.get()))
        return out
    }

    private fun collectionRatingKey(meta: JSONObject): String {
        val direct = Js.str(meta.opt("ratingKey")).replace(Regex("\\D"), "")
        if (direct.isNotEmpty()) return direct
        val key = Js.str(meta.opt("key"))
        Regex("/collections/(\\d+)", RegexOption.IGNORE_CASE).find(key)?.let { return it.groupValues[1] }
        if (Regex("^\\d+$").matches(key)) return key
        return Js.str(meta.opt("id")).replace(Regex("\\D"), "")
    }

    /** `mapCollections`: collection rows as items, de-duplicated, in Plex's sort title order. */
    fun mapCollections(server: PlexServer, data: JSONObject?): List<JSONObject> {
        val c = PlexClient.containerOf(data)
        val rows = Js.list(c.opt("Metadata")) + Js.list(c.opt("Directory"))
        val mapper = PlexItemMapper(server)
        val seen = HashSet<String>()
        val sortTitles = HashMap<String, String>()
        val items = ArrayList<JSONObject>()
        for (meta in rows) {
            val ratingKey = collectionRatingKey(meta)
            val kind = Js.str(meta.opt("type")).ifEmpty { "collection" }
            if (ratingKey.isEmpty() || !seen.add(ratingKey) || (kind != "collection" && kind != "mixed")) continue
            val item = mapper.mapItem(JSONObject(meta.toString()).put("ratingKey", ratingKey).put("type", "collection"))
            item.put("type", "collection"); item.put("canPlay", false)
            if (!Js.truthy(item.opt("thumb"))) {
                item.put("thumb", PlexImages.imageUrl(server, Js.str(Js.first(meta.opt("composite"), "/library/collections/$ratingKey/thumb")), 300, 450) ?: JSONObject.NULL)
            }
            sortTitles[ratingKey] = Js.str(Js.first(meta.opt("titleSort"), meta.opt("title"), item.opt("title")))
            items.add(item)
        }
        val collator = Collator.getInstance(Locale.ROOT).apply { strength = Collator.PRIMARY }
        fun sortKey(i: JSONObject) = sortTitles[i.optString("ratingKey")] ?: i.optString("title")
        return items.sortedWith { a, b -> numericCompare(sortKey(a), sortKey(b), collator) }
    }

    fun collections(libraryKey: String): JSONObject {
        val (server, section) = browse.splitKey(libraryKey)
        server ?: throw PlexHttpException(0, "No Plex server")
        var rows = mapCollections(server, pms(server, "/library/sections/${enc(section)}/collections?X-Plex-Container-Size=200", 15000))
        if (rows.isEmpty()) rows = mapCollections(server, pms(server, "/library/sections/${enc(section)}/all?type=18&sort=titleSort&X-Plex-Container-Size=200", 15000))
        return JSONObject().put("title", "Collections").put("items", JSONArray(rows))
    }
}
