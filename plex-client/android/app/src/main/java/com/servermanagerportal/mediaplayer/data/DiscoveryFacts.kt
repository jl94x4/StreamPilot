package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * `GET /api/discovery/fact` of plexDirect.ts (`loadDirectFacts`): the "Did you know?" trivia for a title, from
 * Wikipedia (the page's own sentences), Wikidata (filming places, source material, music, awards), TVmaze (shows) and
 * TMDB (through the Portal or the user's own key). Every source that fails is simply empty; the answer is cached by query.
 */
class DiscoveryFacts(
    private val transport: PlexTransport,
    private val portal: PortalClient,
    private val tmdbKey: () -> String,
    private val wikiText: (String) -> String,
    private val gapMs: Long = 250,
) {
    companion object {
        /** When the next Wikipedia request may leave, and pages' Wikidata ids: shared, as every lookup is one visitor to Wikipedia. */
        private val pace = longArrayOf(0L)
        private val ids = ConcurrentHashMap<String, String>()
        private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        private val cache = ConcurrentHashMap<String, Pair<List<String>, JSONObject>>()
        private const val TIMEOUT = 15000
        private val WIKI_UA = "SMP-Media-Player/1.0 (person-profile; +https://github.com)"
    }

    private fun enc(s: String) = AccountService.encodeComponent(s)
    private fun fold(s: String) = LibraryPages.foldLoose(s)
    private fun trim(s: String) = s.trim { it.isWhitespace() || it == '\uFEFF' }
    private val ws = Regex("[\\s\\u00a0\\ufeff\\u2028\\u2029\\u1680\\u2000-\\u200a\\u202f\\u205f\\u3000]+")

    /** One GET to Wikipedia or Wikidata, paced: they refuse a burst with 429, so requests keep a gap and wait out a refusal once. */
    private fun wikiGet(url: String, throttled: AtomicBoolean): String? {
        for (attempt in 0..1) {
            val wait = synchronized(pace) {
                val now = System.currentTimeMillis()
                val at = maxOf(now, pace[0])
                pace[0] = at + gapMs
                at - now
            }
            if (wait > 0) Thread.sleep(wait)
            try {
                return transport.get(url, mapOf("Accept" to "application/json", "User-Agent" to WIKI_UA), TIMEOUT)
            } catch (e: Exception) {
                val refused = (e as? PlexHttpException)?.status == 429
                if (refused) synchronized(pace) { pace[0] = maxOf(pace[0], System.currentTimeMillis() + gapMs * 20) }
                if (attempt == 1) { if (refused) throttled.set(true); return null }
                if (e is PlexHttpException && !refused) return null
            }
        }
        return null
    }

    private fun wikiFetchJson(url: String, throttled: AtomicBoolean): Any? {
        val text = wikiGet(url, throttled) ?: return null
        return try { JSONObject(text) } catch (_: Exception) { try { JSONArray(text) } catch (_: Exception) { null } }
    }

    private fun wikiApiJson(url: String, throttled: AtomicBoolean): JSONObject? = wikiFetchJson(url, throttled) as? JSONObject

    /** TVmaze: a plain GET, a miss on any failure. */
    private fun getJson(url: String): Any? = try {
        transport.get(url, mapOf("Accept" to "application/json"), TIMEOUT)?.let { text -> try { JSONObject(text) } catch (_: Exception) { JSONArray(text) } }
    } catch (_: Exception) { null }

    /** `Object.values(obj)` order: array-index keys ascending, then the rest as inserted. */
    private fun jsValues(o: JSONObject?): List<JSONObject> {
        if (o == null) return emptyList()
        val keys = o.keys().asSequence().toList()
        val index = keys.filter { it.length <= 10 && it.all(Char::isDigit) && (it == "0" || !it.startsWith("0")) && it.toLong() < 4294967295L }.sortedBy { it.toLong() }
        return (index + keys.filter { it !in index }).mapNotNull { o.optJSONObject(it) }
    }

    private fun str(v: Any?): String = if (v == null || v == JSONObject.NULL) "" else v.toString()
    private fun truthy(v: Any?): Boolean = Js.truthy(v)
    private fun num(v: Any?): Double = when (v) {
        is Number -> v.toDouble()
        is String -> if (v.isBlank()) 0.0 else v.trim().toDoubleOrNull() ?: Double.NaN
        null, JSONObject.NULL -> 0.0
        is Boolean -> if (v) 1.0 else 0.0
        else -> Double.NaN
    }
    private fun numText(v: Any?): String {
        if (v == null) return "undefined"
        if (v == JSONObject.NULL) return "null"
        val d = num(v)
        return if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()
    }
    private fun fixed(d: Double, digits: Int) = BigDecimal(d).setScale(digits, RoundingMode.HALF_UP).toPlainString()
    private fun arr(v: Any?): List<JSONObject> = (v as? JSONArray)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
    private fun joinNames(names: List<String>) =
        if (names.size <= 1) names.firstOrNull().orEmpty() else names.dropLast(1).joinToString(", ") + " and " + names.last()

    // ---- Wikipedia ----

    private class Wiki(val facts: List<String>, val pageTitle: String)

    private fun sentences(text: String): List<String> =
        text.split(Regex("(?<=[.!?])[\\s\\u00a0\\ufeff\\u2028\\u2029\\u1680\\u2000-\\u200a\\u202f\\u205f\\u3000]+")).map { trim(it) }.filter { it.length in 40..280 }

    private fun loadWikiFacts(q: Map<String, String>, throttled: AtomicBoolean): Wiki {
        val none = Wiki(emptyList(), "")
        val mediaType = if (q["mediaType"] == "tv") "tv" else "movie"
        val title = trim(q["title"].orEmpty())
        val year = trim(q["year"].orEmpty())
        if (title.isEmpty()) return none
        val suffix = if (mediaType == "tv") "television series" else "film"
        val attempts = listOf(listOf(title, year, suffix).filter { it.isNotEmpty() }.joinToString(" "), listOf(title, suffix).filter { it.isNotEmpty() }.joinToString(" "), title)
        var pageTitle = ""
        val coreOf = { v: String -> fold(v.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "")) }
        val wantedCore = coreOf(title)
        val typeHint = if (mediaType == "tv") Regex("tv|television|series|miniseries|sitcom|programme|game show|soap opera", RegexOption.IGNORE_CASE) else Regex("film|movie", RegexOption.IGNORE_CASE)
        // the opening lines of a page say what it is: a show's, not a same-named place or thing
        val saysSo = if (mediaType == "tv") Regex("\\b(television|series|miniseries|programme|sitcom|soap opera|(game|quiz|chat|talk|reality) show)\\b", RegexOption.IGNORE_CASE) else typeHint
        for (term in attempts) {
            val data = wikiFetchJson("https://en.wikipedia.org/w/api.php?action=query&list=search&srsearch=${enc(term)}&format=json&origin=*&srlimit=8", throttled) as? JSONObject
            val hits = data?.optJSONObject("query")?.optJSONArray("search")
            val titles = if (hits == null) emptyList() else (0 until hits.length()).map { trim(str(hits.optJSONObject(it)?.opt("title"))) }
            val matches = titles.filter { it.isNotEmpty() && !Regex("disambiguation|^list of", RegexOption.IGNORE_CASE).containsMatchIn(it) && coreOf(it) == wantedCore }
            if (matches.isEmpty()) continue
            val score = { t: String ->
                val paren = Regex("\\(([^)]*)\\)\\s*$").find(t)?.groupValues?.get(1).orEmpty()
                var v = 0
                // with no year to go by, the page that owns the plain name is the one people mean ("Match of the Day", not the American one)
                if (paren.isEmpty()) v += if (mediaType == "tv" && year.isEmpty()) 8 else 1
                if (paren.isNotEmpty() && typeHint.containsMatchIn(paren)) v += 4
                if (year.isNotEmpty() && paren.contains(year)) v += 3
                if (paren.isNotEmpty() && !typeHint.containsMatchIn(paren) && !Regex("\\d{4}").containsMatchIn(paren)) v -= 3
                v
            }
            val ranked = matches.distinct().sortedByDescending(score)
            pageTitle = if (ranked.size == 1) ranked[0] else {
                val intros = wikiFetchJson("https://en.wikipedia.org/w/api.php?action=query&prop=extracts&exintro=1&explaintext=1&exlimit=20&titles=${enc(ranked.joinToString("|"))}&format=json&origin=*", throttled) as? JSONObject
                val opening = jsValues(intros?.optJSONObject("query")?.optJSONObject("pages")).associate { str(it.opt("title")) to str(it.opt("extract")).take(300) }
                ranked.firstOrNull { saysSo.containsMatchIn(opening[it].orEmpty()) && !opening[it].orEmpty().contains("may refer to") } ?: ""
            }
            if (pageTitle.isNotEmpty()) break
        }
        if (pageTitle.isEmpty()) {
            val base = trim(title.replace(Regex("\\s*\\(\\d{4}\\)\\s*$"), ""))
            val guesses = if (mediaType == "tv")
                listOf("$base (TV series)", "$base (American TV series)", "$base (British TV series)", if (year.isNotEmpty()) "$base ($year TV series)" else "", "$base (miniseries)", "$base (Canadian TV series)", "$base (Australian TV series)", base)
            else listOf("$base (film)", if (year.isNotEmpty()) "$base ($year film)" else "", "$base (American film)", "$base (British film)", base)
            val wanted = guesses.filter { it.isNotEmpty() }
            val probe = wikiFetchJson("https://en.wikipedia.org/w/api.php?action=query&redirects=1&prop=extracts&exintro=1&explaintext=1&exlimit=20&titles=${enc(wanted.joinToString("|"))}&format=json&origin=*", throttled) as? JSONObject
            val probed = jsValues(probe?.optJSONObject("query")?.optJSONObject("pages"))
            val good = probed.filter { row ->
                val extract = str(row.opt("extract"))
                !row.has("missing") && truthy(row.opt("title")) && typeHint.containsMatchIn(extract.take(500)) && !Regex("disambiguation", RegexOption.IGNORE_CASE).containsMatchIn(extract.take(200))
            }
            val best = good.firstOrNull { year.isNotEmpty() && str(it.opt("extract")).contains(year) } ?: good.firstOrNull()
            pageTitle = trim(str(best?.opt("title")))
        }
        if (pageTitle.isEmpty()) return none
        val pageKey = enc(pageTitle.replace(' ', '_'))
        val textData = wikiFetchJson("https://en.wikipedia.org/w/api.php?action=query&prop=extracts&explaintext=1&exlimit=1&redirects=1&titles=$pageKey&format=json&origin=*", throttled) as? JSONObject
        val page = jsValues(textData?.optJSONObject("query")?.optJSONObject("pages")).firstOrNull()
        if (page == null || page.has("missing")) return none
        val extractAll = str(page.opt("extract"))
        val lead = extractAll.take(500)
        if (Regex("^\\d{4}$").matches(year)) {
            val wantYear = year.toInt()
            val nameYear = Regex("\\((\\d{4})\\b").find(pageTitle)?.groupValues?.get(1)
            if (nameYear != null && Math.abs(nameYear.toInt() - wantYear) > 1) return none
            val years = Regex("\\b(19|20)\\d{2}\\b").findAll(lead).map { it.value.toInt() }.toList()
            if (years.isNotEmpty() && years.none { Math.abs(it - wantYear) <= 1 }) return none
        }
        if (!typeHint.containsMatchIn(lead)) return none
        if (Regex("^(list of|lists of)\\b", RegexOption.IGNORE_CASE).containsMatchIn(pageTitle)) return none
        val skipSection = Regex("^(plot|synopsis|premise|episodes?|cast|cast and characters|characters|reception|critical reception|references|external links|see also|notes|further reading|sources|bibliography|accolades|soundtrack|home media|upcoming|undated films|feature films|documentaries|filmography|awards and nominations)$", RegexOption.IGNORE_CASE)
        var skipping = false
        val paragraphs = ArrayList<String>()
        for (raw in extractAll.split(Regex("\\r?\\n"))) {
            val line = trim(raw)
            if (line.isEmpty()) continue
            val heading = Regex("^=+\\s*(.+?)\\s*=+$").find(line)
            if (heading != null) { skipping = skipSection.matches(trim(heading.groupValues[1])); continue }
            if (skipping) continue
            if (line.length < 60 || !Regex("[.!?][\"')\\]]?$").containsMatchIn(line)) continue
            paragraphs.add(wikiText(line).replace(Regex("\\[\\d+\\]"), "").replace(Regex("\\s*\\(\\s*\\)"), ""))
        }
        val sents = sentences(paragraphs.joinToString(" "))
            .filter { !Regex("={2,}").containsMatchIn(it) && !Regex("^\\s*(see|main article)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        val interesting = sents.filter { Regex("budget|gross|award|oscar|nominat|direct|star|film|series|season|episode|based on|box office|premier|release|lawsuit|sue|acme|comedy|live-action|animation|inspired|shot|filmed|written|produc", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        return Wiki((if (interesting.size >= 2) interesting else sents).take(40), pageTitle)
    }

    // ---- TMDB ----

    /** `tmdbCall`: the Portal pass-through first, then the user's own TMDB key. */
    private fun tmdbCall(path: String, params: Map<String, String>): JSONObject? {
        portal.proxy(path, params)?.let { return it }
        val key = tmdbKey()
        if (key.isBlank()) return null
        val qs = params.entries.joinToString("&") { "${enc(it.key)}=${enc(it.value)}" }
        return try { transport.get("https://api.themoviedb.org/3/$path?api_key=${enc(key)}" + if (qs.isEmpty()) "" else "&$qs", emptyMap(), TIMEOUT)?.let { JSONObject(it) } } catch (_: Exception) { null }
    }

    private fun money(n: Double) = if (n >= 1e9) "$" + fixed(n / 1e9, 2) + " billion" else "$" + Math.floor(n / 1e6 + 0.5).toLong() + " million"
    private fun list(rows: Any?, n: Int = 3) = arr(rows).map { trim(str(it.opt("name"))) }.filter { it.isNotEmpty() }.take(n)

    private fun loadTmdbFacts(q: Map<String, String>): List<String> {
        val mediaType = if (q["mediaType"] == "tv") "tv" else "movie"
        val title = trim(q["title"].orEmpty())
        val year = trim(q["year"].orEmpty())
        if (title.isEmpty()) return emptyList()
        val f = { v: String -> fold(v.replace(Regex("\\s*\\(\\d{4}\\)\\s*$"), "")) }
        val search = tmdbCall("search/$mediaType", mapOf("query" to title))
        val results = arr(search?.opt("results"))
        val pick = results.filter { row ->
            val name = f(str(row.opt("title").takeIf { truthy(it) } ?: row.opt("name")))
            val original = f(str(row.opt("original_title").takeIf { truthy(it) } ?: row.opt("original_name")))
            if (name != f(title) && original != f(title)) return@filter false
            if (Regex("^\\d{4}$").matches(year)) {
                val date = str(row.opt("release_date").takeIf { truthy(it) } ?: row.opt("first_air_date"))
                val rowYear = num(date.take(4))
                if (rowYear != 0.0 && !rowYear.isNaN() && Math.abs(rowYear - year.toDouble()) > 1) return@filter false
            }
            true
        }.sortedByDescending { num(it.opt("vote_count")) }.firstOrNull()
        if (pick == null || !truthy(pick.opt("id"))) return emptyList()
        val d = tmdbCall("$mediaType/${numText(pick.opt("id"))}", mapOf("append_to_response" to "credits")) ?: return emptyList()
        val name = str(d.opt("title").takeIf { truthy(it) } ?: d.opt("name").takeIf { truthy(it) } ?: title)
        val out = ArrayList<String>()
        val credits = d.optJSONObject("credits")
        if (truthy(d.opt("tagline"))) out.add("The tagline for $name was \"${trim(str(d.opt("tagline")))}\".")
        if (mediaType == "movie") {
            if (num(d.opt("budget")) >= 1e6) out.add("$name had a budget of about ${money(num(d.opt("budget")))}.")
            val bud = num(d.opt("budget")); val rev = num(d.opt("revenue"))
            if (bud >= 1e6 && rev >= 1e6) {
                if (rev / bud >= 4) out.add("$name made back about ${Math.round(rev / bud)} times its budget.")
                else if (rev < bud * 0.6) out.add("$name lost money: about ${money(rev)} at the box office against a ${money(bud)} budget.")
            }
            if (num(d.opt("revenue")) >= 1e6) out.add("$name earned about ${money(num(d.opt("revenue")))} at the box office.")
            val rt = num(d.opt("runtime"))
            if (rt > 0) out.add("$name runs ${Math.floor(rt / 60).toLong()}h ${(rt % 60).toLong()}m.")
            val director = arr(credits?.opt("crew")).firstOrNull { str(it.opt("job")) == "Director" }
            if (director != null && truthy(director.opt("name"))) out.add("$name was directed by ${str(director.opt("name"))}.")
        } else {
            val creators = list(d.opt("created_by"), 2)
            if (creators.isNotEmpty()) out.add("$name was created by ${creators.joinToString(" and ")}.")
            if (num(d.opt("number_of_seasons")) > 0) out.add("$name ran for ${numText(d.opt("number_of_seasons"))} season${if (num(d.opt("number_of_seasons")) == 1.0 && d.opt("number_of_seasons") is Number) "" else "s"} and ${numText(d.opt("number_of_episodes"))} episodes.")
            val networks = list(d.opt("networks"), 2)
            if (networks.isNotEmpty()) out.add("$name aired on ${networks.joinToString(" and ")}.")
            if (str(d.opt("status")) == "Ended" && truthy(d.opt("last_air_date"))) out.add("$name ended in ${str(d.opt("last_air_date")).take(4)}.")
        }
        // how old the leads were: a teenager carrying a film, or a veteran well into their seventies, is worth a line
        run {
            val made = num(str(d.opt("release_date").takeIf { truthy(it) } ?: d.opt("first_air_date")).take(4))
            var ageLines = 0
            if (made > 1900) for (c in arr(credits?.opt("cast")).take(4)) {
                if (ageLines >= 2) break
                val id = numText(c.opt("id")); val who = str(c.opt("name"))
                if (id == "undefined" || who.isEmpty()) continue
                val born = str(tmdbCall("person/$id", emptyMap())?.opt("birthday")).take(4)
                val age = made - num(born)
                if (born.length != 4 || age.isNaN()) continue
                if (age in 10.0..19.0) { out.add("$who was only ${age.toLong()} when $name came out."); ageLines++ }
                else if (age >= 70 && age < 100) { out.add("$who was ${age.toLong()} years old when $name came out."); ageLines++ }
            }
        }
        val cast = list(credits?.opt("cast"), 4)
        if (cast.size >= 2) out.add("$name stars ${cast.dropLast(1).joinToString(", ")} and ${cast.last()}.")
        val companies = list(d.opt("production_companies"), 2)
        if (companies.isNotEmpty()) out.add("$name was produced by ${companies.joinToString(" and ")}.")
        val lang = str(d.opt("original_language"))
        if (lang.isNotEmpty() && lang != "en") {
            val langName = try { Locale(lang).getDisplayLanguage(Locale.ENGLISH) } catch (_: Exception) { "" }
            if (langName.isNotEmpty()) out.add("$name was originally made in $langName.")
        }
        if (num(d.opt("vote_average")) > 0 && num(d.opt("vote_count")) >= 200) {
            out.add("$name has a ${fixed(num(d.opt("vote_average")), 1)} out of 10 rating from ${NumberFormat.getIntegerInstance(Locale("en", "GB")).format(num(d.opt("vote_count")).toLong())} votes on TMDB.")
        }
        return out.filter { it.length >= 20 }
    }

    // ---- TVmaze ----

    private fun factDate(iso: String): String = try {
        LocalDate.parse(iso.take(10)).format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH))
    } catch (_: Exception) { "" }

    private fun loadTvmazeFacts(q: Map<String, String>): List<String> {
        if (q["mediaType"] != "tv") return emptyList()
        val title = trim(q["title"].orEmpty())
        val year = num(q["year"].orEmpty())
        val season = num(q["season"].orEmpty())
        val episodeNo = num(q["episode"].orEmpty())
        if (title.isEmpty()) return emptyList()
        val core = { v: String -> fold(v.replace(Regex("\\s*\\([^)]*\\)\\s*$"), "")) }
        val show = getJson("https://api.tvmaze.com/singlesearch/shows?q=${enc(title.replace(Regex("\\s*\\([^)]*\\)\\s*$"), ""))}") as? JSONObject ?: return emptyList()
        if (!truthy(show.opt("id")) || core(str(show.opt("name"))) != core(title)) return emptyList()
        val premiered = num(str(show.opt("premiered")).take(4))
        if (year != 0.0 && !year.isNaN() && premiered != 0.0 && !premiered.isNaN() && Math.abs(premiered - year) > 1) return emptyList()
        val name = str(show.opt("name").takeIf { truthy(it) } ?: title)
        val id = numText(show.opt("id"))
        val wantEpisode = season > 0 && episodeNo > 0
        val jobs = listOf(
            Callable { getJson("https://api.tvmaze.com/shows/$id/cast") },
            Callable { getJson("https://api.tvmaze.com/shows/$id/akas") },
            Callable { if (wantEpisode) getJson("https://api.tvmaze.com/shows/$id/episodebynumber?season=${season.toLong()}&number=${episodeNo.toLong()}") else null },
        ).map { pool.submit(it) }
        val cast = jobs[0].get(); val akas = jobs[1].get(); val episode = jobs[2].get() as? JSONObject
        val out = ArrayList<String>()
        val where = trim(str(show.optJSONObject("network")?.opt("name").takeIf { truthy(it) } ?: show.optJSONObject("webChannel")?.opt("name")))
        val start = factDate(str(show.opt("premiered")))
        if (start.isNotEmpty()) out.add("$name first aired${if (where.isNotEmpty()) " on $where" else ""} on $start.")
        if (str(show.opt("status")) == "Ended" && truthy(show.opt("ended"))) out.add("$name finished airing on ${factDate(str(show.opt("ended")))}.")
        if (str(show.opt("status")) == "Running") out.add("$name is still in production.")
        val runtime = num(show.opt("averageRuntime").takeIf { truthy(it) } ?: show.opt("runtime"))
        if (runtime > 0) out.add("An episode of $name usually runs about ${numText(runtime)} minutes.")
        val genres = show.optJSONArray("genres")
        if (genres != null && genres.length() >= 2) out.add("$name is filed under ${joinNames((0 until minOf(3, genres.length())).map { str(genres.opt(it)) })}.")
        val rating = num(show.optJSONObject("rating")?.opt("average"))
        if (rating > 0) out.add("$name has a ${fixed(rating, 1)} out of 10 rating on TVmaze.")
        arr(akas).filter { truthy(it.opt("name")) && truthy(it.optJSONObject("country")?.opt("name")) }.take(3)
            .forEach { out.add("In ${str(it.optJSONObject("country")?.opt("name"))}, $name is known as \"${str(it.opt("name"))}\".") }
        arr(cast).take(8).forEach { row ->
            val actor = trim(str(row.optJSONObject("person")?.opt("name"))); val role = trim(str(row.optJSONObject("character")?.opt("name")))
            if (actor.isNotEmpty() && role.isNotEmpty()) out.add("$actor plays $role in $name.")
        }
        if (episode != null && truthy(episode.opt("id"))) {
            val epName = trim(str(episode.opt("name")))
            val label = if (epName.isNotEmpty()) "\"$epName\"" else "Season ${season.toLong()} episode ${episodeNo.toLong()}"
            val er = num(episode.optJSONObject("rating")?.opt("average"))
            if (er > 0) out.add("$label is rated ${fixed(er, 1)} out of 10 on TVmaze.")
            arr(getJson("https://api.tvmaze.com/episodes/${numText(episode.opt("id"))}/guestcast")).take(5).forEach { row ->
                val actor = trim(str(row.optJSONObject("person")?.opt("name"))); val role = trim(str(row.optJSONObject("character")?.opt("name")))
                if (actor.isNotEmpty() && role.isNotEmpty()) out.add("$actor guest stars as $role in $label.")
            }
        }
        return out.filter { it.length >= 20 }
    }

    // ---- Wikidata ----

    private fun loadWikidataWorkFacts(pageTitle: String, name: String, throttled: AtomicBoolean): List<String> {
        if (pageTitle.isEmpty()) return emptyList()
        val qid = wikidataId(pageTitle, throttled)
        if (!Regex("^Q\\d+$").matches(qid)) return emptyList()
        val data = wikiApiJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$qid&props=claims&format=json&origin=*", throttled)
        val claims = data?.optJSONObject("entities")?.optJSONObject(qid)?.optJSONObject("claims")
        fun idsOf(prop: String): List<String> = arr(claims?.opt(prop)).map { str(it.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value")?.opt("id")) }.filter { Regex("^Q\\d+$").matches(it) }
        val filmed = idsOf("P915").take(3); val basedOn = idsOf("P144").take(2); val composer = idsOf("P86").take(2); val awards = idsOf("P166")
        val country = idsOf("P495").take(2); val broadcaster = idsOf("P449").take(2); val distributor = idsOf("P750").take(2); val inspired = idsOf("P941").take(2)
        val all = (filmed + basedOn + composer + awards + country + broadcaster + distributor + inspired).distinct().take(50)
        if (all.isEmpty()) return emptyList()
        val labels = wikiApiJson("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=${all.joinToString("|")}&props=labels&languages=en&format=json&origin=*", throttled)
        val names = { ids: List<String> -> ids.map { trim(str(labels?.optJSONObject("entities")?.optJSONObject(it)?.optJSONObject("labels")?.optJSONObject("en")?.opt("value"))) }.filter { it.isNotEmpty() } }
        val out = ArrayList<String>()
        names(filmed).takeIf { it.isNotEmpty() }?.let { out.add("$name was filmed in ${joinNames(it)}.") }
        names(basedOn).takeIf { it.isNotEmpty() }?.let { out.add("$name is based on ${joinNames(it)}.") }
        names(inspired).takeIf { it.isNotEmpty() }?.let { out.add("$name was inspired by ${joinNames(it)}.") }
        names(composer).takeIf { it.isNotEmpty() }?.let { out.add("The music for $name was composed by ${joinNames(it)}.") }
        names(awards).takeIf { it.isNotEmpty() }?.let { out.add("$name has received ${if (it.size == 1) "an award" else "${it.size} awards"}, including ${joinNames(it.take(2))}.") }
        names(country).takeIf { it.isNotEmpty() }?.let { out.add("$name comes from ${joinNames(it)}.") }
        names(broadcaster).takeIf { it.isNotEmpty() }?.let { out.add("$name was originally broadcast on ${joinNames(it)}.") }
        names(distributor).takeIf { it.isNotEmpty() }?.let { out.add("$name was distributed by ${joinNames(it)}.") }
        return out
    }

    /** The page's Wikidata id (asked once: both the Wikidata facts and the fan wiki need it). */
    private fun wikidataId(pageTitle: String, throttled: AtomicBoolean): String =
        ids[pageTitle] ?: run {
            val props = wikiApiJson("https://en.wikipedia.org/w/api.php?action=query&prop=pageprops&ppprop=wikibase_item&redirects=1&titles=${enc(pageTitle.replace(' ', '_'))}&format=json&origin=*", throttled)
            str(jsValues(props?.optJSONObject("query")?.optJSONObject("pages")).firstOrNull()?.optJSONObject("pageprops")?.opt("wikibase_item"))
                .also { if (it.isNotEmpty()) ids[pageTitle] = it }
        }

    // ---- Fandom ----

    /**
     * The fan wiki's own Trivia / Behind the scenes / Goofs / Easter eggs bullets for the show or film. Wikidata knows which fan wiki and
     * page belong to a title (property P6262); a title without one is tried on a wiki named like it (betterthecallsaul.fandom.com style).
     * Fandom serves the same free MediaWiki API as Wikipedia, per wiki. Anything that does not read as a whole sentence is dropped.
     */
    private fun loadFandomFacts(pageTitle: String, title: String, throttled: AtomicBoolean): List<String> {
        val candidates = ArrayList<Pair<String, String>>()
        if (pageTitle.isNotEmpty()) {
            val qid = wikidataId(pageTitle, throttled)
            if (Regex("^Q\\d+$").matches(qid)) {
                val claims = wikiApiJson("https://www.wikidata.org/w/api.php?action=wbgetclaims&entity=$qid&property=P6262&format=json&origin=*", throttled)
                val id = str(arr(claims?.optJSONObject("claims")?.opt("P6262")).firstOrNull()?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.opt("value"))
                val at = id.indexOf(':')
                if (at > 0 && Regex("^[a-z0-9-]+$").matches(id.substring(0, at))) candidates.add(id.substring(0, at) to id.substring(at + 1))
            }
        }
        val slug = title.lowercase().replace(Regex("[^a-z0-9]"), "")
        if (candidates.isEmpty() && slug.length >= 4) {
            candidates.add(slug to title)
            if (slug.startsWith("the") && slug.length > 7) candidates.add(slug.removePrefix("the") to title)
        }
        val want = Regex("^(trivia|production notes?|behind the scenes|goofs?|errors?|continuity errors?|easter eggs?|cultural references?)$", RegexOption.IGNORE_CASE)
        for ((wiki, page) in candidates) {
            val d = (getJson("https://$wiki.fandom.com/api.php?action=parse&prop=wikitext&redirects=1&page=${enc(page)}&format=json") as? JSONObject)?.optJSONObject("parse") ?: continue
            if (candidates.size > 1 || pageTitle.isEmpty()) {
                // a guessed wiki: the page must be this title
                val got = fold(str(d.opt("title")).replace(Regex("\\s*\\([^)]*\\)\\s*$"), ""))
                if (got != fold(title.replace(Regex("\\s*\\([^)]*\\)\\s*$"), ""))) continue
            }
            val wt = d.optJSONObject("wikitext")?.optString("*").orEmpty()
            val out = ArrayList<String>()
            var on = false
            for (raw in wt.split('\n')) {
                val h = Regex("^==+\\s*(.+?)\\s*==+\\s*$").find(raw)
                if (h != null) { on = want.matches(h.groupValues[1].replace("'", "").trim()); continue }
                if (!on || !Regex("^\\*[^*]").containsMatchIn(raw)) continue
                var l = raw.replace(Regex("^\\*+"), "")
                l = l.replace(Regex("<ref[^>]*/>"), "").replace(Regex("(?s)<ref[^>]*>.*?</ref>"), "")
                repeat(3) { l = l.replace(Regex("\\{\\{[^{}]*\\}\\}"), "") }
                l = l.replace(Regex("(?i)\\[\\[(?:File|Image|Category):[^\\]]*\\]\\]"), "").replace(Regex("\\[\\[(?:[^\\]|]*\\|)?([^\\]]*)\\]\\]"), "$1")
                    .replace(Regex("'{2,}"), "").replace(Regex("<[^>]+>"), "").replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()
                // a template that carried a name leaves a gap behind (", ," / "is the only episode"): such a line is dropped, not shown broken
                if (l.length in 40..240 && Regex("[.!?\"”]$").containsMatchIn(l) && Regex("^[A-Z\"“]").containsMatchIn(l) &&
                    !Regex("\\s[,.;:]|,\\s*,|\\(\\s*\\)|\\bhttps?:|\\[|\\]|\\|").containsMatchIn(l)) out.add(l)
            }
            if (out.isNotEmpty()) return out.take(30)
        }
        return emptyList()
    }

    // ---- MovieMistakes and OhMyFacts ----

    private val SITE_UA = "Mozilla/5.0 (compatible; MediaPlayerFacts/1.0)"
    private val maxLine = 210
    private val abbreviation = Regex("\\b(Mr|Mrs|Ms|Dr|St|Jr|Sr|vs|No|Mt|Col|Gen|Lt|Capt|Prof|U\\.S|a\\.m|p\\.m|e\\.g|i\\.e|etc|Inc|Co|Ltd|Ill)\\.$")
    private val lineNeedsContext = Regex("^((he|she|it|they|his|her|its|their|this|these|those|however|also|additionally|then|later|subsequently|meanwhile|in addition|according|but|and|so|thus)\\b|in \\d{4},)", RegexOption.IGNORE_CASE)
    private val lineBad = Regex("spoiler|\\bsee also\\b|https?:|\\[|\\]|\\(\\s*\\)|\\s[,.;:]|\\*|\\b(this|the) (episode|scene)\\b|\\bI\\b|\\?$", RegexOption.IGNORE_CASE)
    private val crude = Regex("\\b(shit|fuck\\w*|bitch\\w*|dick|sex\\w*|nigg\\w*|playing with yourself|bastard|piss\\w*)\\b", RegexOption.IGNORE_CASE)
    private val speakerTag = Regex("(^|[.!?\"”] )[A-Z][\\w.'-]*( [A-Za-z][\\w.'-]*){0,3}: ")

    private fun htmlText(h: String): String {
        var t = h.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), " ").replace(Regex("<[^>]+>"), "")
        t = Regex("&#(\\d+);").replace(t) { it.groupValues[1].toInt().toChar().toString() }
        t = Regex("&#x([0-9a-fA-F]+);").replace(t) { it.groupValues[1].toInt(16).toChar().toString() }
        t = t.replace("&quot;", "\"").replace("&apos;", "'").replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun splitSentences(t: String): List<String> {
        val out = ArrayList<String>(); var cur = ""
        for (w in t.split(" ")) {
            cur += (if (cur.isEmpty()) "" else " ") + w
            if (Regex("[.!?][\"”')\\]]?$").containsMatchIn(w) && !abbreviation.containsMatchIn(w) && !Regex("(^|\\s)[A-Z]\\.$").containsMatchIn(cur.takeLast(3))) { out.add(cur); cur = "" }
        }
        if (cur.isNotEmpty()) out.add(cur)
        return out
    }

    /** Whole sentences up to [maxLine] characters, never cut mid-thought; null when even the first sentence is too long. */
    private fun shorten(t: String): String? {
        if (t.length <= maxLine) return t
        var r = ""
        for (s in splitSentences(t)) { val n = if (r.isEmpty()) s else "$r $s"; if (n.length > maxLine) break; r = n }
        return r.takeIf { it.length >= 40 }
    }

    private class Site(val trivia: List<String>, val quotes: List<String>)

    private fun siteGet(url: String): String? = try { transport.get(url, mapOf("User-Agent" to SITE_UA, "Accept" to "text/html"), TIMEOUT) } catch (_: Exception) { null }

    /**
     * moviemistakes.com (robots allow generic clients): the title's search page names its film/tv id; the trivia and quotes pages list entries
     * with their votes. Trivia is kept as whole sentences (shortened to ~210 characters), dialogue / questions / lines that need context are dropped,
     * quotes are single-speaker lines shown as “line” — Speaker, Title. A title without a page is simply empty.
     */
    private fun loadMovieMistakes(q: Map<String, String>): Site {
        val none = Site(emptyList(), emptyList())
        val tv = q["mediaType"] == "tv"
        val title = trim(q["title"].orEmpty()).replace(Regex("\\s*\\([^)]*\\)\\s*$"), "")
        val year = trim(q["year"].orEmpty())
        if (title.isEmpty()) return none
        val search = siteGet("https://www.moviemistakes.com/search.php?text=${enc(title)}") ?: return none
        val want = fold(title)
        var id: String? = null
        for (m in Regex("<h2><a href='/(film|tv)(\\d+)'>([^<]*)</a>").findAll(search)) {
            if ((m.groupValues[1] == "tv") != tv) continue
            val mm = Regex("^(.*?)\\s*\\((\\d{4})(?:\\s+TV show)?\\)$").find(htmlText(m.groupValues[3])) ?: continue
            if (fold(mm.groupValues[1]) != want) continue
            if (Regex("^\\d{4}$").matches(year) && Math.abs(mm.groupValues[2].toInt() - year.toInt()) > 1) continue
            id = m.groupValues[1] + m.groupValues[2]; break
        }
        if (id == null) return none
        val jobs = listOf("trivia", "quotes").map { p -> pool.submit(Callable { siteGet("https://www.moviemistakes.com/$id/$p") }) }
        class Entry(val text: String, val votes: Int)
        fun entries(h: String?): List<Entry> = if (h == null) emptyList() else h.split("class='entryboxwrapper'").drop(1).mapNotNull { x ->
            val t = Regex("<span id='innerentrytext\\d+'>(.*?)</span></p>", RegexOption.DOT_MATCHES_ALL).find(x) ?: return@mapNotNull null
            Entry(htmlText(t.groupValues[1]), Regex("netvotesentry\\d+'>(-?\\d+)<").find(x)?.groupValues?.get(1)?.toIntOrNull() ?: 0)
        }.sortedByDescending { it.votes }
        val trivia = ArrayList<String>(); val quotes = ArrayList<String>()
        for (e in entries(jobs[0].get())) {
            val tx = e.text.replace(Regex("\\s*DVDs? can be longer[^.]*\\.", RegexOption.IGNORE_CASE), "")
            if (lineBad.containsMatchIn(tx) || lineNeedsContext.containsMatchIn(tx) || speakerTag.containsMatchIn(tx) || crude.containsMatchIn(tx)) continue
            val t = shorten(tx) ?: continue
            if (t.length >= 40 && Regex("^[A-Z\"“]").containsMatchIn(t) && Regex("[.!?\"”]$").containsMatchIn(t)) trivia.add(t)
            if (trivia.size >= 12) break
        }
        for (e in entries(jobs[1].get())) {
            val m = Regex("^([^:]{2,30}):\\s*(.+)$").find(e.text) ?: continue
            if (speakerTag.containsMatchIn(m.groupValues[2]) || Regex("[*\\[\"]|\\(.*\\)").containsMatchIn(m.groupValues[2].trim('"', '“', '”')) || crude.containsMatchIn(m.groupValues[2])) continue
            val line = m.groupValues[2].trim('"', '“', '”', ' ')
            if (line.length < 18 || line.length > 150) continue
            quotes.add("“$line” — ${m.groupValues[1].trim()}, $title")
            if (quotes.size >= 5) break
        }
        return Site(trivia, quotes)
    }

    private var generalMovies: List<String>? = null
    private var generalShows: List<String>? = null

    /** The OhMyFacts movie / TV pages: general film facts (each heading is followed by its paragraph), not tied to any one title. Kept for the session. */
    private fun loadGeneralFacts(tv: Boolean): List<String> {
        (if (tv) generalShows else generalMovies)?.let { return it }
        val h = siteGet(if (tv) "https://ohmyfacts.com/culture-art/25-facts-about-tv-shows/" else "https://ohmyfacts.com/culture-art/24-facts-about-movies/") ?: return emptyList()
        val out = Regex("<p><strong>(.*?)</strong>\\s*<br\\s*/?>(.*?)</p>", RegexOption.DOT_MATCHES_ALL).findAll(h).mapNotNull { m ->
            shorten(htmlText(m.groupValues[2]))?.takeIf { it.length >= 50 && !crude.containsMatchIn(it) && !lineNeedsContext.containsMatchIn(it) }
        }.toList()
        if (out.isNotEmpty()) { if (tv) generalShows = out else generalMovies = out }
        return out
    }

    // ---- the route ----

    private fun key(s: String) = s.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()

    fun load(q: Map<String, String>): JSONObject {
        val cacheKey = q.entries.joinToString("&") { "${it.key}=${it.value}" }
        cache[cacheKey]?.let { (facts, sources) -> return result(facts, sources) }
        val throttled = AtomicBoolean(false)
        val wiki = try { loadWikiFacts(q, throttled) } catch (_: Exception) { Wiki(emptyList(), "") }
        val wikiName = trim(q["title"].orEmpty().replace(Regex("\\s*\\(\\d{4}\\)\\s*$"), ""))
        val safe = { f: () -> List<String> -> pool.submit(Callable { try { f() } catch (_: Exception) { emptyList<String>() } }) }
        val tmdbF = safe { loadTmdbFacts(q) }; val tvF = safe { loadTvmazeFacts(q) }; val wdF = safe { loadWikidataWorkFacts(wiki.pageTitle, wikiName, throttled) }; val fanF = safe { loadFandomFacts(wiki.pageTitle, wikiName, throttled) }
        val siteF = pool.submit(Callable { try { loadMovieMistakes(q) } catch (_: Exception) { Site(emptyList(), emptyList()) } })
        val generalF = safe { loadGeneralFacts(q["mediaType"] == "tv") }
        val tmdb = tmdbF.get(); val tvmaze = tvF.get(); val wikidata = wdF.get(); val fandom = fanF.get()
        val site = siteF.get(); val general = generalF.get()
        // general film facts that name this very title count as its own; the rest ride at the end, for a title with nothing better
        val titleKey = key(wikiName)
        val named = if (titleKey.length >= 4) general.filter { key(it).contains(titleKey) } else emptyList()
        val loose = general - named.toSet()
        val seen = HashSet<String>()
        val fresh = { rows: List<String> -> rows.filter { val k = key(it); k.isNotEmpty() && seen.add(k) } }
        // the order matters: the screensaver reads the first fandom + mistakes + quotes rows as hand-written trivia
        val fandomRows = fresh(fandom); val mistakeRows = fresh(site.trivia + named); val quoteRows = fresh(site.quotes)
        val facts = fandomRows + mistakeRows + quoteRows + fresh(wiki.facts + wikidata + tvmaze + tmdb) + fresh(loose)
        val generalCount = facts.count { it in loose }
        val sources = JSONObject().put("wikipedia", wiki.facts.size).put("wikidata", wikidata.size).put("tvmaze", tvmaze.size).put("tmdb", tmdb.size).put("fandom", fandomRows.size).put("mistakes", mistakeRows.size).put("quotes", quoteRows.size).put("general", generalCount)
        // Wikipedia turned a request away: what came back is thin, so it is not kept and the title is asked about again later
        if (throttled.get()) return result(facts, sources).put("partial", true)
        if (facts.isNotEmpty()) cache[cacheKey] = facts to sources
        return result(facts, sources)
    }

    private fun result(facts: List<String>, sources: JSONObject) =
        JSONObject().put("facts", JSONArray(facts)).put("fact", facts.firstOrNull() ?: JSONObject.NULL).put("sources", sources)
}
