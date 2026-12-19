package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueStore
import com.servermanagerportal.mediaplayer.data.KeyValueWriter
import com.servermanagerportal.mediaplayer.data.PlexHttpException
import com.servermanagerportal.mediaplayer.data.PlexTransport
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Club and league badges for the Sports page, from TheSportsDB (a free public sports database). Only a team or league name is sent, never
 * the account, the channel list or anything about the user. Answers (including "no badge") are kept on the device, so each name is asked once;
 * the free service allows about 30 requests a minute, so lookups are spaced out and the page fills in as they arrive. Turned off with
 * Settings > IPTV > Sports logos.
 */
class SportsLogos(private val store: KeyValueWriter, private val transport: PlexTransport, private val sleep: (Long) -> Unit = { Thread.sleep(it) }, private val footy: FootyLogos? = null) {
    companion object {
        const val ON = "iptv.sportsLogos"
        private const val CACHE = "iptv.sportsLogos.cache3"
        private const val BASE = "https://www.thesportsdb.com/api/v1/json/123/"
        const val GAP_MS = 2200L
        fun enabled(store: KeyValueStore) = store.get(ON) != "0"

        /** TheSportsDB ids of the leagues the Sports page knows by name. A badge is only used when the name the service gives back fits. */
        val LEAGUE_IDS = mapOf("Premier League" to 4328, "Championship" to 4329, "Scottish Premiership" to 4330, "Bundesliga" to 4331, "Serie A" to 4332,
            "Ligue 1" to 4334, "La Liga" to 4335, "Eredivisie" to 4337, "MLS" to 4346, "NHL" to 4380, "NBA" to 4387, "NFL" to 4391, "MLB" to 4424,
            "UFC" to 4443, "Formula 1" to 4370, "Champions League" to 4480, "Europa League" to 4481)

        private val mem = ConcurrentHashMap<String, String>()
        private val lock = Any()
        @Volatile private var running = false
        @Volatile private var limited = false // the last request was refused as "too many requests"
        @Volatile private var loaded = false
        private fun norm(s: String) = s.lowercase().replace(Regex("""\b(fc|afc|cf|sc|the|ufc|uefa|english|spanish|italian|german|french|scottish|american)\b"""), "").replace(Regex("""[^a-z0-9]"""), "")
        fun forgetMemory() { mem.clear(); loaded = false }
    }

    // a club is looked up within its league: "Spurs" in the Premier League is not the NBA's Spurs
    private fun key(kind: String, name: String, league: String = "") = kind + ":" + name.lowercase().trim() + (if ((kind == "team" || kind == "stadium") && league.isNotEmpty()) "|" + league.lowercase() else "")

    private fun load() {
        if (loaded) return
        try { val j = JSONObject(store.get(CACHE).orEmpty().ifEmpty { "{}" }); for (k in j.keys()) mem[k] = j.optString(k) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
        loaded = true
    }

    /** The badge address for a name: the address, "" when the service has none, null when it has not been asked yet. [kind] is "team" or "league". */
    fun peek(kind: String, name: String, league: String = ""): String? { load(); return mem[key(kind, name, league)] }

    private fun remember(k: String, v: String) {
        mem[k] = v
        try { val j = JSONObject(); for ((a, b) in mem) j.put(a, b); store.put(CACHE, j.toString()) } catch (ex: Exception) { com.servermanagerportal.mediaplayer.SpLog.swallowed(ex) }
    }

    private fun json(url: String): JSONObject? = try { transport.get(url, mapOf("Accept" to "application/json"), 12_000)?.let { JSONObject(it) } } catch (e: Exception) { if (e is PlexHttpException && e.status == 429) limited = true; try { android.util.Log.w("SportsLogos", "request failed: " + e.toString().take(120)) } catch (_: Throwable) {}; null }

    private fun small(url: String) = if (url.isEmpty()) "" else url.trimEnd('/') + "/small"

    private val SPORT_OF = mapOf("Football" to "Soccer", "NBA" to "Basketball", "NFL" to "American Football", "Hockey" to "Ice Hockey")
    private val BIG = Regex("""(?i)premier league|la liga|primera|serie a|bundesliga|ligue 1|champions|europa|eredivisie|primeira|championship|scottish|super lig|mls|saudi|liga mx|world cup|nations""")

    /** One search for [query]; the club whose name fits [name] best (the game's sport; never a women's or youth side). null = the service did not answer. */
    private fun search(query: String, name: String, sport: String): Triple<String?, String, Boolean>? {
        val j = json(BASE + "searchteams.php?t=" + URLEncoder.encode(query, "UTF-8")) ?: return null
        val arr = j.optJSONArray("teams") ?: return Triple(null, "", true)
        val want = norm(name)
        val teams = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        fun names(t: JSONObject) = listOf(t.optString("strTeam"), t.optString("strTeamShort")) + t.optString("strTeamAlternate").split(',')
        fun badge(t: JSONObject) = t.optString("strBadge").takeIf { it != "null" }.orEmpty()
        val side = Regex("""(?i)\b(women|ladies|u\d\d|reserves|youth|academy|ii)\b""")
        fun exact(t: JSONObject) = names(t).any { norm(it) == want }
        fun leagues(t: JSONObject) = (listOf("strLeague") + (2..8).map { "strLeague$it" }).map { t.optString(it) }
        fun big(t: JSONObject) = leagues(t).any { it in setOf("NBA", "NFL", "NHL") || BIG.containsMatchIn(it) }
        val fits = teams.filter { t -> (badge(t).isNotEmpty() || t.optString("strStadium").isNotEmpty()) && !side.containsMatchIn(t.optString("strTeam")) && (sport.isEmpty() || t.optString("strSport") == sport) &&
            names(t).any { val n = norm(it); n == want || (n.length >= 4 && want.length >= 4 && (n.contains(want) || want.contains(n))) } }
        val best = fits.sortedWith(compareByDescending<JSONObject> { exact(it) }.thenByDescending { big(it) }).firstOrNull()
        return Triple(best?.let { b -> badge(b).let { if (it.isEmpty()) null else small(it) } }, best?.optString("strStadium")?.takeIf { it != "null" }.orEmpty(), true)
    }

    /** [sport] is the Sports page section (Football, NBA, NFL, Hockey). Tries the name as given, then without FC/Club/CD style words, then the main word. */
    private fun teamBadge(name: String, sportName: String): String? {
        if (norm(name).length < 3) return ""
        if (sportName == "Football") footy?.find(name)?.let { return it } // footylogos.com first (matched offline), TheSportsDB for what it lacks
        val sport = SPORT_OF[sportName].orEmpty()
        val trimmed = name.replace(Regex("""(?i)\b(fc|afc|cf|sc|cd|ac|as|fk|sk|bk|if|club|de|calcio|the)\b"""), " ").replace(Regex("""\s+"""), " ").trim()
        val tries = listOf(name, trimmed, trimmed.split(' ').filter { it.length >= 4 }.maxByOrNull { it.length }.orEmpty()).filter { it.length >= 3 }.distinct()
        for ((i, q) in tries.withIndex()) {
            if (i > 0) sleep(GAP_MS)
            val (badge, _, ok) = search(q, name, sport) ?: return null
            if (ok && badge != null) return badge
        }
        return ""
    }

    /** The ground's photo from Wikipedia (free, public) for a venue the feed named ("Name|City"). "" when there is none, null when the service did not answer. */
    private fun venuePhoto(venue: String): String? {
        val name = venue.substringBefore('|').trim(); val city = venue.substringAfter('|', "").trim()
        if (name.length < 3) return ""
        val direct = wikiPhoto(name) ?: return null
        if (direct.isNotEmpty()) return direct
        val found = try { transport.get("https://en.wikipedia.org/w/api.php?action=opensearch&limit=1&format=json&search=" + URLEncoder.encode("$name $city".trim(), "UTF-8"), mapOf("User-Agent" to "StreamPilot/1.0 (Android TV media player)"), 12_000)?.let { org.json.JSONArray(it).optJSONArray(1)?.optString(0) } } catch (_: PlexHttpException) { "" } catch (_: Exception) { return null }
        return if (found.isNullOrEmpty() || found.equals(name, true)) "" else wikiPhoto(found)
    }

    /** Old route (a club's ground from TheSportsDB); no longer used. */
    private fun stadiumPhoto(name: String, sportName: String): String? {
        if (norm(name).length < 3) return ""
        val sport = SPORT_OF[sportName].orEmpty()
        val trimmed = name.replace(Regex("""(?i)\b(fc|afc|cf|sc|cd|ac|as|fk|sk|bk|if|club|de|calcio|the)\b"""), " ").replace(Regex("""\s+"""), " ").trim()
        val tries = listOf(name, trimmed).filter { it.length >= 3 }.distinct()
        for ((i, q) in tries.withIndex()) {
            if (i > 0) sleep(GAP_MS)
            val (_, stadium, ok) = search(q, name, sport) ?: return null
            if (ok && stadium.isNotEmpty()) return wikiPhoto(stadium)
        }
        return ""
    }

    private fun wikiPhoto(stadium: String): String? {
        val url = "https://en.wikipedia.org/api/rest_v1/page/summary/" + URLEncoder.encode(stadium.trim().replace(' ', '_'), "UTF-8").replace("+", "%20")
        val j = try { transport.get(url, mapOf("Accept" to "application/json", "User-Agent" to "StreamPilot/1.0 (Android TV media player)"), 12_000)?.let { JSONObject(it) } }
            catch (e: PlexHttpException) { return "" } catch (_: Exception) { return null }
        if (j == null || j.optString("type") == "disambiguation") return ""
        // only a page about a ground: its description or first lines say so
        if (!Regex("""(?i)stadium|ground|arena|park|field|garden|dome|centre|center|bowl|coliseum|speedway|pavilion|oval""").containsMatchIn(j.optString("description") + " " + j.optString("extract").take(160))) return ""
        val thumb = j.optJSONObject("thumbnail")?.optString("source").orEmpty()
        val wide = (j.optJSONObject("originalimage")?.optInt("width") ?: 0) >= 800
        return if (wide) thumb.replace("/330px-", "/640px-") else thumb
    }

    /** A stadium photo already known, picked by [seed] (so a card without its own ground still gets a faded stadium, the same one each time). */
    fun randomStadium(seed: String): String {
        load()
        val pool = mem.entries.filter { it.key.startsWith("venue:") && it.value.isNotEmpty() }.map { it.value }.distinct().sorted()
        // with only a few grounds known, every card would show the same one: plain until there are enough
        return if (pool.size < 8) "" else pool[(seed.hashCode() and 0x7fffffff) % pool.size]
    }

    private fun leagueBadge(name: String): String? {
        val id = LEAGUE_IDS[name] ?: return ""
        val j = json(BASE + "lookupleague.php?id=$id") ?: return null
        val l = j.optJSONArray("leagues")?.optJSONObject(0) ?: return ""
        val n = norm(l.optString("strLeague")); val want = norm(name)
        if (n.isEmpty() || !(n.contains(want) || want.contains(n))) return ""
        return small(l.optString("strBadge").takeIf { it != "null" }.orEmpty())
    }

    /**
     * Looks up every (kind, name) not asked before, one at a time with a pause between requests. [stop] ends it early (the page was left);
     * [changed] is called after each new answer. A failed request is not remembered, so the next visit tries again; it also ends the run.
     */
    fun resolve(items: List<Triple<String, String, String>>, stop: () -> Boolean, changed: () -> Unit) {
        load()
        synchronized(lock) { if (running) return; running = true } // one run at a time: several at once got the service to refuse us
        try { run(items, stop, changed) } finally { running = false }
    }

    private fun run(items: List<Triple<String, String, String>>, stop: () -> Boolean, changed: () -> Unit) {
        var asked = false; var failures = 0
        for ((kind, name, league) in items.distinct()) {
            if (stop()) return
            val k = key(kind, name, league)
            if (mem.containsKey(k)) continue
            if (asked) sleep(if (kind == "venue") 300 else GAP_MS)
            if (stop()) return
            asked = true
            fun ask(): String? = when (kind) { "league" -> leagueBadge(name); "venue" -> venuePhoto(name); "stadium" -> stadiumPhoto(name, league); else -> teamBadge(name, league) }
            limited = false
            var badge = ask()
            if (badge == null && limited) { sleep(32_000); if (stop()) return; limited = false; badge = ask() } // "wait 30 seconds", then the same name again
            if (badge == null) { if (++failures >= 6) return; continue } // one failed request is skipped (asked again next visit); six in a row end the run
            failures = 0
            remember(k, badge); changed()
        }
    }
}
