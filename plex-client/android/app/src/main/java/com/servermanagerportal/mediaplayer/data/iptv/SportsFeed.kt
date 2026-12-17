package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** A side in a fixture: its name, crest address and the names a guide might call it by (already lower-cased, words separated by one space). */
class FeedTeam(val name: String, val logo: String, val keys: List<String>, val short: List<String> = emptyList())

/** A real fixture from the sports feed: [home] and [away] are null for a Formula 1 session. Times are in seconds. */
class Fixture(val sport: String, val league: String, val leagueLogo: String, val title: String, val home: FeedTeam?, val away: FeedTeam?, val start: Long, val end: Long, val live: Boolean, val venue: String = "")

/**
 * The Sports page's list of real games: ESPN's public scoreboard pages (no key, not an official service) give every league's fixtures with
 * crests, so the page does not have to guess leagues and clubs from the guide's programme titles. Nothing about the user or the playlist is sent:
 * only a league and a month. Answers are kept in memory for 20 minutes. A league that does not answer is skipped; null means none answered.
 */
class SportsFeed(private val transport: PlexTransport, private val threads: Int = 5) {
    companion object {
        private const val BASE = "https://site.api.espn.com/apis/site/v2/sports/"
        private const val TTL = 20 * 60L
        private val SOCCER = listOf("eng.1", "eng.2", "eng.3", "eng.4", "eng.fa", "eng.league_cup", "sco.1", "esp.1", "esp.copa_del_rey", "ita.1", "ita.coppa_italia",
            "ger.1", "ger.dfb_pokal", "fra.1", "fra.coupe_de_france", "ned.1", "por.1", "tur.1", "bel.1", "gre.1", "uefa.champions", "uefa.europa", "uefa.europa.conf",
            "uefa.nations", "uefa.euro", "uefa.euroq", "fifa.world", "fifa.worldq.uefa", "fifa.friendly", "usa.1", "mex.1", "arg.1", "bra.1", "sau.1", "conmebol.libertadores", "conmebol.sudamericana", "concacaf.champions")
        // path, sport shown on the page, length of a game when the feed gives none
        private val OTHER = listOf(Triple("basketball/nba", "NBA", 150 * 60L), Triple("football/nfl", "NFL", 215 * 60L), Triple("hockey/nhl", "Hockey", 160 * 60L), Triple("racing/f1", "Formula 1", 0L))
        private val DROP = setOf("fc", "afc", "cf", "sc", "cd", "ac", "as", "fk", "sk", "club", "the")

        /** Lower-case words, accents gone, "&" as "and", "utd" as "united", club tags like FC dropped. */
        fun words(s: String): String = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace("&", " and ")
            .split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() && it !in DROP }.joinToString(" ") { if (it == "utd") "united" else it }

        @Volatile private var cache: Pair<Long, List<Fixture>>? = null
        fun forget() { cache = null }

        /** "Parken Stadium|Copenhagen": where the game is played, as the feed names it. */
        private fun venueOf(e: JSONObject): String {
            val v = e.optJSONArray("competitions")?.optJSONObject(0)?.optJSONObject("venue") ?: return ""
            val n = v.optString("fullName"); if (n.isEmpty()) return ""
            return n + "|" + v.optJSONObject("address")?.optString("city").orEmpty()
        }

        internal fun parse(json: JSONObject, sport: String, gameLen: Long): List<Fixture> {
            val league = json.optJSONArray("leagues")?.optJSONObject(0)
            val leagueName = league?.optString("abbreviation").orEmpty().ifEmpty { league?.optString("name").orEmpty() }
            val leagueLogo = league?.optJSONArray("logos")?.optJSONObject(0)?.optString("href").orEmpty()
            val out = ArrayList<Fixture>()
            val events = json.optJSONArray("events") ?: return out
            for (i in 0 until events.length()) {
                val e = events.optJSONObject(i) ?: continue
                if (e.optJSONObject("status")?.optJSONObject("type")?.optString("state") == "post") continue
                val comps = e.optJSONArray("competitions") ?: continue
                if (sport == "Formula 1") {
                    for (k in 0 until comps.length()) {
                        val c = comps.optJSONObject(k) ?: continue
                        val st = c.optJSONObject("status")?.optJSONObject("type")?.optString("state")
                        if (st == "post") continue
                        val start = time(c.optString("date")) ?: continue
                        val kind = c.optJSONObject("type")?.optString("abbreviation").orEmpty()
                        val label = when (kind) { "FP1" -> "Practice 1"; "FP2" -> "Practice 2"; "FP3" -> "Practice 3"; "Qual" -> "Qualifying"; "SQ" -> "Sprint Qualifying"; "Sprint" -> "Sprint"; "Race" -> "Race"; else -> kind }
                        out.add(Fixture(sport, "Formula 1", leagueLogo, e.optString("name") + if (label.isNotEmpty()) " · $label" else "", null, null, start, start + (if (kind == "Race") 2 * 3600L else 4500L), st == "in"))
                    }
                    continue
                }
                val c = comps.optJSONObject(0) ?: continue
                val start = time(c.optString("date").ifEmpty { e.optString("date") }) ?: continue
                val sides = c.optJSONArray("competitors") ?: continue
                var home: FeedTeam? = null; var away: FeedTeam? = null
                for (k in 0 until sides.length()) {
                    val s = sides.optJSONObject(k) ?: continue
                    val t = s.optJSONObject("team") ?: continue
                    val keys = listOf("displayName", "shortDisplayName", "name", "location").map { words(t.optString(it)) }.filter { it.length >= 4 }.distinct()
                    // short forms: the feed's own abbreviation (PSG, MUN) and the initials of a long name (Paris Saint-Germain gives psg)
                    val initials = words(t.optString("displayName")).split(' ').filter { it.isNotEmpty() }.let { w -> if (w.size >= 3) w.map { it[0] }.joinToString("") else "" }
                    val short = listOf(t.optString("abbreviation").lowercase(), initials).filter { it.length >= 3 }.distinct()
                    val team = FeedTeam(t.optString("shortDisplayName").ifEmpty { t.optString("displayName") }, t.optString("logo"), keys, short)
                    if (s.optString("homeAway") == "away") away = team else home = team
                }
                if (home == null || away == null) continue
                out.add(Fixture(sport, leagueName, leagueLogo, home.name + " v " + away.name, home, away, start, start + gameLen.let { if (it == 0L) 7200L else it }, e.optJSONObject("status")?.optJSONObject("type")?.optString("state") == "in", venueOf(e)))
            }
            return out
        }

        private fun time(s: String): Long? = try {
            // 2026-12-19T12:30Z
            val m = Regex("""(\d{4})-(\d\d)-(\d\d)T(\d\d):(\d\d)""").find(s)!!.groupValues.drop(1).map { it.toInt() }
            Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { clear(); set(m[0], m[1] - 1, m[2], m[3], m[4]) }.timeInMillis / 1000
        } catch (_: Exception) { null }

        private fun month(t: Long): String = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = t * 1000 }.let { String.format("%04d%02d", it.get(Calendar.YEAR), it.get(Calendar.MONTH) + 1) }
    }

    /** Fixtures from a day ago to two days ahead (the guide does not reach further). null when the feed could not be reached at all. */
    fun fixtures(now: Long): List<Fixture>? {
        cache?.let { if (now - it.first < TTL) return it.second }
        val months = listOf(now - 86400, now + 2 * 86400).map { month(it) }.distinct()
        val jobs = ArrayList<Callable<List<Fixture>?>>()
        for (m in months) {
            for (slug in SOCCER) jobs.add(Callable { get("soccer/$slug", m, "Football", 7200L) })
            for ((path, sport, len) in OTHER) jobs.add(Callable { get(path, m, sport, len) })
        }
        val pool = Executors.newFixedThreadPool(threads)
        val results = try { pool.invokeAll(jobs).map { try { it.get() } catch (_: Exception) { null } } } finally { pool.shutdown() }
        if (results.all { it == null }) return null
        val all = results.filterNotNull().flatten().filter { it.end > now - 3600 && it.start < now + 2 * 86400 + 6 * 3600 }
            .distinctBy { it.sport + "|" + it.title + "|" + it.start }
        cache = now to all
        return all
    }

    private fun get(path: String, month: String, sport: String, len: Long): List<Fixture>? = try {
        transport.get(BASE + path + "/scoreboard?dates=$month&limit=400", mapOf("Accept" to "application/json"), 15_000)?.let { parse(JSONObject(it), sport, len) } ?: emptyList()
    } catch (_: Exception) { null }
}
