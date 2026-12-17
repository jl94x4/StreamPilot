package com.servermanagerportal.mediaplayer.data.iptv

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the user follows on the Sports page: leagues (the page's own sections, such as "Premier League" or "NBA") and teams. A game is a
 * favourite when its section is a favourite league or one of its two sides is a favourite team. Kept on the device only.
 */
class SportsFavs(val leagues: Set<String> = emptySet(), val teams: Set<String> = emptySet()) {
    val isEmpty get() = leagues.isEmpty() && teams.isEmpty()

    fun matches(g: SportsGame) = sectionOf(g) in leagues || (g.home.isNotEmpty() && key(g.home) in teams) || (g.away.isNotEmpty() && key(g.away) in teams)

    fun isTeam(name: String) = key(name) in teams
    fun toggleLeague(name: String) = SportsFavs(if (name in leagues) leagues - name else leagues + name, teams)
    fun toggleTeam(name: String) = key(name).let { k -> SportsFavs(leagues, if (k in teams) teams - k else teams + k) }

    fun toJson(): String = JSONObject().put("leagues", JSONArray(leagues.toList())).put("teams", JSONArray(teams.toList())).toString()

    companion object {
        private fun key(name: String) = name.lowercase().trim()
        /** The page section a game sits in: the league for football, the sport for the rest. */
        fun sectionOf(g: SportsGame) = if (g.sport == "Football") g.league else g.sport
        fun parse(json: String?): SportsFavs = try {
            val j = JSONObject(json.orEmpty())
            fun set(k: String) = j.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }.toSet() } ?: emptySet()
            SportsFavs(set("leagues"), set("teams"))
        } catch (_: Exception) { SportsFavs() }
    }
}
