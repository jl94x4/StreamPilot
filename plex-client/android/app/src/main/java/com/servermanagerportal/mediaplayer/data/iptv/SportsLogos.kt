package com.servermanagerportal.mediaplayer.data.iptv

import com.servermanagerportal.mediaplayer.data.KeyValueStore
import com.servermanagerportal.mediaplayer.data.KeyValueWriter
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
class SportsLogos(private val store: KeyValueWriter, private val transport: PlexTransport, private val sleep: (Long) -> Unit = { Thread.sleep(it) }) {
    companion object {
        const val ON = "iptv.sportsLogos"
        private const val CACHE = "iptv.sportsLogos.cache"
        private const val BASE = "https://www.thesportsdb.com/api/v1/json/123/"
        const val GAP_MS = 2200L
        fun enabled(store: KeyValueStore) = store.get(ON) != "0"

        /** TheSportsDB ids of the leagues the Sports page knows by name. A badge is only used when the name the service gives back fits. */
        val LEAGUE_IDS = mapOf("Premier League" to 4328, "Championship" to 4329, "Scottish Premiership" to 4330, "Bundesliga" to 4331, "Serie A" to 4332,
            "Ligue 1" to 4334, "La Liga" to 4335, "Eredivisie" to 4337, "MLS" to 4346, "NHL" to 4380, "NBA" to 4387, "NFL" to 4391, "MLB" to 4424,
            "UFC" to 4443, "Formula 1" to 4370, "Champions League" to 4480, "Europa League" to 4481)

        private val mem = ConcurrentHashMap<String, String>()
        @Volatile private var loaded = false
        private fun norm(s: String) = s.lowercase().replace(Regex("""\b(fc|afc|cf|sc|the|ufc|uefa|english|spanish|italian|german|french|scottish|american)\b"""), "").replace(Regex("""[^a-z0-9]"""), "")
        fun forgetMemory() { mem.clear(); loaded = false }
    }

    // a club is looked up within its league: "Spurs" in the Premier League is not the NBA's Spurs
    private fun key(kind: String, name: String, league: String = "") = kind + ":" + name.lowercase().trim() + (if (kind == "team" && league.isNotEmpty()) "|" + league.lowercase() else "")

    private fun load() {
        if (loaded) return
        try { val j = JSONObject(store.get(CACHE).orEmpty().ifEmpty { "{}" }); for (k in j.keys()) mem[k] = j.optString(k) } catch (_: Exception) {}
        loaded = true
    }

    /** The badge address for a name: the address, "" when the service has none, null when it has not been asked yet. [kind] is "team" or "league". */
    fun peek(kind: String, name: String, league: String = ""): String? { load(); return mem[key(kind, name, league)] }

    private fun remember(k: String, v: String) {
        mem[k] = v
        try { val j = JSONObject(); for ((a, b) in mem) j.put(a, b); store.put(CACHE, j.toString()) } catch (_: Exception) {}
    }

    private fun json(url: String): JSONObject? = try { transport.get(url, mapOf("Accept" to "application/json"), 12_000)?.let { JSONObject(it) } } catch (_: Exception) { null }

    private fun small(url: String) = if (url.isEmpty()) "" else url.trimEnd('/') + "/small"

    private val SPORT_OF = mapOf("NBA" to "Basketball", "NFL" to "American Football", "NHL" to "Ice Hockey", "MLB" to "Baseball", "Rugby" to "Rugby", "Cricket" to "Cricket", "Tennis" to "Tennis")
    private val SOCCER = setOf("Premier League", "Championship", "Scottish Premiership", "Bundesliga", "Serie A", "Ligue 1", "La Liga", "Eredivisie", "MLS", "Champions League", "Europa League", "Conference League", "FA Cup", "EFL Cup")

    private fun teamBadge(name: String, league: String): String? {
        val j = json(BASE + "searchteams.php?t=" + URLEncoder.encode(name, "UTF-8")) ?: return null
        val arr = j.optJSONArray("teams") ?: return ""
        val want = norm(name)
        if (want.length < 3) return ""
        val teams = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        fun names(t: JSONObject) = listOf(t.optString("strTeam"), t.optString("strTeamShort")) + t.optString("strTeamAlternate").split(',')
        fun badge(t: JSONObject) = t.optString("strBadge").takeIf { it != "null" }.orEmpty()
        val sport = if (league in SOCCER) "Soccer" else SPORT_OF[league].orEmpty()
        val side = Regex("""(?i)\b(women|ladies|u\d\d|reserves|youth|academy|ii)\b""")
        val wantLeague = norm(league)
        fun inLeague(t: JSONObject) = wantLeague.isNotEmpty() && (listOf("strLeague") + (2..8).map { "strLeague$it" }).any { val n = norm(t.optString(it)); n.isNotEmpty() && (n.contains(wantLeague) || wantLeague.contains(n)) }
        // a name that fits (exactly, or one holds the other: Villa / Aston Villa), never a women's or youth side; the club in the game's league first, then the right sport
        val fits = teams.filter { t -> badge(t).isNotEmpty() && !side.containsMatchIn(t.optString("strTeam")) && names(t).any { val n = norm(it); n == want || (n.length >= 4 && want.length >= 4 && (n.contains(want) || want.contains(n))) } }
        fun exact(t: JSONObject) = names(t).any { norm(it) == want }
        fun leagueIs(t: JSONObject) = wantLeague.isNotEmpty() && (listOf("strLeague") + (2..8).map { "strLeague$it" }).any { norm(t.optString(it)) == wantLeague }
        val ranked = fits.sortedWith(compareByDescending<JSONObject> { leagueIs(it) }.thenByDescending { inLeague(it) }.thenByDescending { sport.isNotEmpty() && it.optString("strSport") == sport }.thenByDescending { exact(it) })
        val best = ranked.firstOrNull() ?: return ""
        // a known league needs a club that plays in it (there are many clubs called Villa or Wolves); otherwise the right sport at least; else no badge
        if (league in SOCCER && !inLeague(best)) return ""
        if (sport.isNotEmpty() && !inLeague(best) && best.optString("strSport") != sport) return ""
        return small(badge(best))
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
        var asked = false
        for ((kind, name, league) in items.distinct()) {
            if (stop()) return
            val k = key(kind, name, league)
            if (mem.containsKey(k)) continue
            if (asked) sleep(GAP_MS)
            if (stop()) return
            asked = true
            val badge = (if (kind == "league") leagueBadge(name) else teamBadge(name, league)) ?: return
            remember(k, badge); changed()
        }
    }
}
