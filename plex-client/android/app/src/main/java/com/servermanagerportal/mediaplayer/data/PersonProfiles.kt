package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * The person profile of plexDirect.ts (`loadDiscoverPerson` and `loadWikipediaPerson`): Plex Discover first when signed
 * in, then Wikidata / Wikipedia for birthday, place of birth and biography. Only a page about someone who works on
 * screen or in audio is used, and only a name that matches exactly. Every request that fails is a miss, never an error.
 */
class PersonProfiles(
    private val transport: PlexTransport,
    private val clientId: () -> String,
    private val accountToken: () -> String,
) {
    private val nullValue = JSONObject.NULL

    // ---- text helpers (JS string behaviour) ----

    /** JS `trim()`: also drops no-break space, BOM and the other Unicode spaces. */
    private fun jsTrim(s: String): String = s.trim { it.isWhitespace() || it == ' ' || it == '\uFEFF' || it == ' ' || it == ' ' || it.code in 0x2000..0x200a || it == ' ' || it == ' ' || it == '　' || it == ' ' }

    private val space = Regex("[\\s\\u00a0\\ufeff\\u2028\\u2029\\u1680\\u2000-\\u200a\\u202f\\u205f\\u3000]+")

    /** `wikiText`: strip tags and scripts, decode the few entities, squeeze spaces. */
    fun wikiText(html: String): String {
        var text = html
        val opts = setOf(RegexOption.IGNORE_CASE)
        val script = Regex("<script\\b[^>]*>[\\s\\S]*?</script\\b[^>]*>", opts)
        val style = Regex("<style\\b[^>]*>[\\s\\S]*?</style\\b[^>]*>", opts)
        val tag = Regex("</?[a-zA-Z][^>]*>")
        for (i in 0 until 5) {
            val next = text.replace(script, " ").replace(style, " ").replace(tag, " ")
            if (next == text) break
            text = next
        }
        return jsTrim(text.replace(Regex("[<>]"), " ").replace("&quot;", "\"").replace(Regex("&#0?39;"), "'").replace("&nbsp;", " ")
            .replace("&lt;", " ").replace("&gt;", " ").replace("&amp;", "&").replace(space, " "))
    }

    /** `trimBiography`: at most 2800 characters, cut at a sentence end when one falls after 600. */
    fun trimBiography(text: String): String {
        val clean = jsTrim(text)
        if (clean.length <= 2800) return clean
        val cut = clean.substring(0, 2800)
        val end = maxOf(cut.lastIndexOf(". "), cut.lastIndexOf("! "), cut.lastIndexOf("? "))
        return jsTrim(if (end > 600) cut.substring(0, end + 1) else cut)
    }

    private fun enc(s: String) = AccountService.encodeComponent(s)
    private fun fold(s: String) = LibraryPages.foldLoose(s)

    private fun wikiApiJson(url: String): JSONObject? = try {
        transport.get(url, mapOf("Accept" to "application/json", "User-Agent" to "SMP-Media-Player/1.0 (person-profile; +https://github.com)"), 15000)?.let { JSONObject(it) }
    } catch (_: Exception) { null }

    private fun obj(v: Any?): JSONObject? = v as? JSONObject
    private fun at(o: JSONObject?, vararg path: String): Any? {
        var cur: Any? = o
        for (p in path) cur = (cur as? JSONObject)?.opt(p) ?: return null
        return cur
    }

    private fun wikidataTime(entity: JSONObject?, prop: String): String? {
        val time = (at(entity, "claims", prop) as? JSONArray)?.opt(0)?.let { at(it as? JSONObject, "mainsnak", "datavalue", "value", "time") }
        val m = Regex("\\+(\\d{4})-(\\d{2})-(\\d{2})").find(Js.str(time)) ?: return null
        return "${m.groupValues[1]}-${m.groupValues[2]}-${m.groupValues[3]}"
    }

    private fun wikidataPlaceIds(entity: JSONObject?, prop: String): List<String> {
        val claims = at(entity, "claims", prop) as? JSONArray ?: return emptyList()
        return (0 until claims.length()).map { Js.str(at(claims.optJSONObject(it), "mainsnak", "datavalue", "value", "id")).trim() }.filter { Regex("^Q\\d+$").matches(it) }
    }

    /** The picture of their signature on Wikimedia Commons (Wikidata P109), at a size that suits the page; null when there is none. */
    fun signatureUrl(fileName: String?): String? {
        val name = (fileName ?: "").trim().replace('_', ' ')
        if (name.isEmpty() || name.length > 200 || name.contains('/') || name.contains('?') || name.contains('#')) return null
        return "https://commons.wikimedia.org/wiki/Special:FilePath/${enc(name)}?width=700"
    }

    private fun wikidataFile(entity: JSONObject?, prop: String): String? {
        val claims = at(entity, "claims", prop) as? JSONArray ?: return null
        for (i in 0 until claims.length()) {
            val v = at(claims.optJSONObject(i), "mainsnak", "datavalue", "value")
            if (v is String && v.isNotBlank()) return v
        }
        return null
    }

    private class EntityFacts(val label: String?, val birthday: String?, val deathday: String?, val placeOfBirth: String?, val placeOfDeath: String?, val signature: String?)

    private fun entityFacts(qid: String): EntityFacts? {
        if (!Regex("^Q\\d+$").matches(qid)) return null
        val data = wikiApiJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${enc(qid)}&props=claims|labels&languages=en&format=json&origin=*")
        val entity = obj(at(data, "entities", qid)) ?: return null
        val birthIds = wikidataPlaceIds(entity, "P19")
        val deathIds = wikidataPlaceIds(entity, "P20")
        val placeIds = (birthIds + deathIds).distinct().take(8)
        var born: String? = null
        var died: String? = null
        if (placeIds.isNotEmpty()) {
            val labels = wikiApiJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${placeIds.joinToString("|") { enc(it) }}&props=labels&languages=en&format=json&origin=*")
            fun labelOf(id: String): String? = jsTrim(Js.str(at(labels, "entities", id, "labels", "en", "value"))).ifEmpty { null }
            born = birthIds.map { labelOf(it) }.firstOrNull { it != null }
            died = deathIds.map { labelOf(it) }.firstOrNull { it != null }
        }
        val label = jsTrim(Js.str(at(entity, "labels", "en", "value"))).ifEmpty { null }
        return EntityFacts(label, wikidataTime(entity, "P569"), wikidataTime(entity, "P570"), born, died, signatureUrl(wikidataFile(entity, "P109")))
    }

    private class PageFacts(val name: String, val biography: String?, val birthday: String?, val deathday: String?, val placeOfBirth: String?, val placeOfDeath: String?, val dept: String?, val signature: String? = null)

    private fun pageFacts(wikiTitle: String): PageFacts? {
        val titleKey = enc(wikiTitle.replace(" ", "_"))
        if (titleKey.isEmpty()) return null
        val data = wikiApiJson("https://en.wikipedia.org/w/api.php?action=query&prop=pageprops|extracts&ppprop=wikibase_item&explaintext=1&exsectionformat=plain&redirects=1&titles=$titleKey&format=json&origin=*")
        val pages = obj(at(data, "query", "pages")) ?: JSONObject()
        val first = pages.keys().asSequence().firstOrNull()?.let { pages.opt(it) }
        val page = first as? JSONObject ?: return null
        if (page.has("missing") && !page.isNull("missing")) return null
        val extract = trimBiography(wikiText(Js.str(page.opt("extract"))))
        val qid = jsTrim(Js.str(at(page, "pageprops", "wikibase_item")))
        val entity = if (qid.isNotEmpty()) entityFacts(qid) else null
        if (extract.length < 80 && entity?.birthday == null) return null
        val head = extract.take(360)
        val dept = if (Regex("actor|actress|filmmaker|director|producer", RegexOption.IGNORE_CASE).containsMatchIn(head))
            (if (Regex("director|filmmaker|producer", RegexOption.IGNORE_CASE).containsMatchIn(extract.take(220))) "Directing" else "Acting") else null
        return PageFacts(Js.str(Js.first(page.opt("title"), wikiTitle)).replace("_", " "), if (extract.length >= 80) extract else null,
            entity?.birthday, entity?.deathday, entity?.placeOfBirth, entity?.placeOfDeath, dept, entity?.signature)
    }

    private fun occupationScore(text: String): Int {
        val desc = text.lowercase()
        var value = 0
        if (Regex("actor|actress").containsMatchIn(desc)) value += 6
        if (Regex("filmmaker|director|screenwriter|producer|cinematographer|television|film").containsMatchIn(desc)) value += 3
        if (Regex("basketball|footballer|politician|boxer|wrestler|athlete").containsMatchIn(desc) && !Regex("actor|actress|film|television").containsMatchIn(desc)) value -= 8
        return value
    }

    private fun isScreenPerson(text: String) = Regex(
        "actor|actress|voice|narrator|filmmaker|director|screenwriter|producer|presenter|broadcaster|comedian|television|film|host|singer|musician|stunt|cinematograph|reporter|journalist|chef|personality|wrestler|model|entertainer",
        RegexOption.IGNORE_CASE).containsMatchIn(text)

    private fun profile(name: String, biography: String?, birthday: String?, deathday: String?, placeOfBirth: String?, placeOfDeath: String?, dept: String?, tmdbId: Any? = nullValue, signature: String? = null) =
        JSONObject().put("name", name).put("tmdbId", tmdbId ?: nullValue).put("biography", biography ?: nullValue).put("birthday", birthday ?: nullValue)
            .put("deathday", deathday ?: nullValue).put("placeOfBirth", placeOfBirth ?: nullValue).put("placeOfDeath", placeOfDeath ?: nullValue)
            .put("knownForDepartment", dept ?: nullValue).put("profilePath", nullValue).put("signature", signature ?: nullValue)

    /** `loadWikipediaPerson`: Wikidata for the facts, Wikipedia for the biography. */
    fun wikipediaPerson(name: String): JSONObject? {
        val queryName = jsTrim(name)
        if (queryName.length < 2 || Regex("^\\d+$").matches(queryName)) return null
        val want = fold(queryName)
        val search = wikiApiJson("https://www.wikidata.org/w/api.php?action=wbsearchentities&search=${enc(queryName)}&language=en&uselang=en&type=item&limit=8&format=json&origin=*")
        val hits = (search?.optJSONArray("search")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList())
            .filter { Regex("^Q\\d+$").matches(jsTrim(Js.str(it.opt("id")))) && fold(jsTrim(Js.str(it.opt("label")))) == want }
            .sortedByDescending { occupationScore(Js.str(it.opt("description"))) }
        for (hit in hits) {
            val qid = jsTrim(Js.str(hit.opt("id")))
            val label = jsTrim(Js.str(hit.opt("label")))
            val desc = Js.str(hit.opt("description")).lowercase()
            if (!isScreenPerson(desc)) continue
            val entity = entityFacts(qid)
            if (entity?.birthday == null && entity?.placeOfBirth == null) continue
            val sitelinks = wikiApiJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${enc(qid)}&props=sitelinks&sitefilter=enwiki&format=json&origin=*")
            val wikiTitle = jsTrim(Js.str(Js.first(at(sitelinks, "entities", qid, "sitelinks", "enwiki", "title"), label, queryName)))
            val facts = if (wikiTitle.isNotEmpty()) pageFacts(wikiTitle) else null
            val dept = facts?.dept ?: if (Regex("director|filmmaker").containsMatchIn(desc)) "Directing" else if (Regex("actor|actress").containsMatchIn(desc)) "Acting" else null
            return profile(label.ifEmpty { queryName }, facts?.biography, entity!!.birthday ?: facts?.birthday, entity.deathday ?: facts?.deathday,
                entity.placeOfBirth ?: facts?.placeOfBirth, entity.placeOfDeath ?: facts?.placeOfDeath, dept, signature = entity.signature ?: facts?.signature)
        }
        val searchData = wikiApiJson("https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=${enc(queryName)}&format=json&origin=*&srlimit=8")
        val rows = searchData?.optJSONObject("query")?.optJSONArray("search")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
        class Row(val title: String, val snippet: String)
        val ranked = rows.map { Row(jsTrim(Js.str(it.opt("title"))), Js.str(it.opt("snippet")).replace(Regex("<[^>]+>"), " ").lowercase()) }
            .filter { it.title.isNotEmpty() && !Regex("disambiguation", RegexOption.IGNORE_CASE).containsMatchIn(it.title) && fold(it.title.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "")) == want }
            .sortedByDescending { occupationScore(it.snippet) + if (fold(it.title) == want) 8 else 0 }
        for (row in ranked.take(4)) {
            val facts = pageFacts(row.title) ?: continue
            if (!isScreenPerson("${row.snippet} ${(facts.biography ?: "").take(360)}")) continue
            if (facts.biography != null || facts.birthday != null || facts.placeOfBirth != null) {
                return profile(queryName, facts.biography, facts.birthday, facts.deathday, facts.placeOfBirth, facts.placeOfDeath, facts.dept, signature = facts.signature)
            }
        }
        return null
    }

    private fun plexJson(url: String, token: String): JSONObject? = try {
        transport.get(ItemService.withPlexQuery(url, token, clientId()), PlexHeaders.build(clientId(), token), 15000)?.let { JSONObject(it) }
    } catch (_: Exception) { null }

    /** `loadDiscoverPerson`: Plex Discover's people search (signed in), else Wikipedia. */
    fun discoverPerson(name: String): JSONObject? {
        val token = accountToken()
        val queryName = jsTrim(name)
        if (queryName.isEmpty()) return null
        if (token.isEmpty()) return wikipediaPerson(queryName)
        val data = plexJson("https://discover.provider.plex.tv/library/search?query=${enc(queryName)}&limit=8&searchTypes=people&includeMetadata=1&X-Plex-Token=${enc(token)}", token)
        val container = PlexClient.containerOf(data)
        val metas = Js.list(container.opt("SearchResult")).flatMap { Js.list(it.opt("Metadata")) } + Js.list(container.opt("Metadata"))
        val want = fold(queryName)
        val match = metas.firstOrNull { fold(Js.str(Js.first(it.opt("title"), it.opt("tag")) ?: "")) == want } ?: return wikipediaPerson(queryName)
        var biography = jsTrim(Js.str(Js.first(match.opt("summary"), match.opt("biography")) ?: ""))
        val detailKey = jsTrim(Js.str(match.opt("key")))
        if (biography.isEmpty() && detailKey.isNotEmpty()) {
            val detailUrl = if (detailKey.startsWith("http")) detailKey else "https://discover.provider.plex.tv${if (detailKey.startsWith("/")) detailKey else "/$detailKey"}"
            val detail = plexJson("$detailUrl${if (detailUrl.contains('?')) "&" else "?"}X-Plex-Token=${enc(token)}", token)
            val dc = PlexClient.containerOf(detail)
            val meta = Js.list(dc.opt("Metadata")).firstOrNull() ?: dc
            biography = jsTrim(Js.str(Js.first(meta.opt("summary"), meta.opt("biography")) ?: ""))
        }
        if (biography.isEmpty()) return wikipediaPerson(queryName)
        val wiki = wikipediaPerson(queryName)
        val same = wiki != null && fold(Js.str(wiki.opt("name"))) == want
        fun fromWiki(key: String): String? = if (same) Js.str(wiki!!.opt(key)).ifEmpty { null } else null
        val wikiBio = fromWiki("biography")
        return JSONObject()
            .put("name", Js.str(Js.first(match.opt("title"), match.opt("tag"), queryName)))
            .put("biography", if (wikiBio != null && wikiBio.length > biography.length) wikiBio else biography)
            .put("birthday", Js.first(match.opt("originallyAvailableAt"), fromWiki("birthday")) ?: nullValue)
            .put("deathday", fromWiki("deathday") ?: nullValue)
            .put("knownForDepartment", fromWiki("knownForDepartment") ?: nullValue)
            .put("placeOfBirth", Js.first(match.opt("placeOfBirth"), fromWiki("placeOfBirth")) ?: nullValue)
            .put("placeOfDeath", fromWiki("placeOfDeath") ?: nullValue)
            .put("profilePath", nullValue)
            .put("signature", fromWiki("signature") ?: nullValue)
            .put("tmdbId", LibraryPages.pickPersonTmdbId(match) ?: nullValue)
    }
}
