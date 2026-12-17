package com.servermanagerportal.mediaplayer.data.iptv

/** One channel that shows a game, with a rough picture-quality score (higher is better) read from its name. */
data class SportsChannel(val streamId: Long, val name: String, val quality: Int)

/** A game (or event) found in the guide: when it is on and every channel of the playlist that carries it. */
data class SportsGame(val league: String, val title: String, val home: String, val away: String, val start: Long, val end: Long, val channels: List<SportsChannel>) {
    fun live(now: Long) = start <= now && end > now
}

data class SportsLeague(val name: String, val games: List<SportsGame>) { fun liveCount(now: Long) = games.count { it.live(now) } }

/**
 * Sports section (developer mode): finds games in the guide data the provider already supplies (nothing outside the playlist is asked), groups
 * them by league and, for each game, lists the playlist's channels showing it. A game is a programme titled "A v B" (also "vs" or "@"), or an
 * event of a known kind (Formula 1, UFC, golf and so on). Replays, highlights and studio shows are left out.
 */
object IptvSports {
    private val SPORT_CHANNEL = Regex("""(?i)\b(sports?|football|soccer|nba|nfl|nhl|mlb|ufc|mma|boxing|wwe|dazn|espn|eurosport|bein|sky sports?|bt sport|tnt sports?|premier|laliga|la liga|serie a|bundesliga|ligue 1|f1|formula|golf|tennis|rugby|cricket|motogp|nascar|racing|arena|supersport|viaplay|match ?tv|ppv)\b""")
    private val VERSUS = Regex("""\s(?:v|vs\.?|versus|@)\s""", RegexOption.IGNORE_CASE)
    private val NOT_LIVE = Regex("""(?i)\b(highlights?|replay|re-?air|classic|review|preview|round-?up|rewind|magazine|best of|goals|condensed|archive|recap|show|news|weekly|daily|extra|reaction|studio|analysis|build-?up|story of|documentary)\b""")
    private val TAGS = Regex("""\([^)]*\)|\[[^\]]*]""")

    /** Known leagues: first match on the title, the category or the channel decides. Events (no "A v B" needed) are the second list. */
    private val LEAGUES = listOf(
        "Champions League" to Regex("""(?i)champions league|\bucl\b"""), "Europa League" to Regex("""(?i)europa league|\buel\b"""),
        "Conference League" to Regex("""(?i)conference league"""), "FA Cup" to Regex("""(?i)\bfa cup\b"""), "EFL Cup" to Regex("""(?i)carabao|efl cup|league cup"""),
        "Scottish Premiership" to Regex("""(?i)scottish premiership|\bspfl\b"""), "Championship" to Regex("""(?i)\befl championship|sky bet championship|the championship\b"""),
        "Premier League" to Regex("""(?i)premier league|\bepl\b"""), "La Liga" to Regex("""(?i)la ?liga"""), "Serie A" to Regex("""(?i)serie a\b"""),
        "Bundesliga" to Regex("""(?i)bundesliga"""), "Ligue 1" to Regex("""(?i)ligue 1"""), "Eredivisie" to Regex("""(?i)eredivisie"""), "MLS" to Regex("""\bMLS\b"""),
        "NBA" to Regex("""(?i)\bnba\b"""), "NFL" to Regex("""(?i)\bnfl\b"""), "NHL" to Regex("""(?i)\bnhl\b"""), "MLB" to Regex("""(?i)\bmlb\b"""),
        "UFC" to Regex("""(?i)\bufc\b|\bmma\b"""), "Boxing" to Regex("""(?i)\bboxing\b"""), "WWE" to Regex("""(?i)\bwwe\b"""),
        "Formula 1" to Regex("""(?i)formula ?1|\bf1\b"""), "MotoGP" to Regex("""(?i)moto ?gp"""), "NASCAR" to Regex("""(?i)nascar"""),
        "Golf" to Regex("""(?i)\bgolf\b|\bpga\b"""), "Tennis" to Regex("""(?i)\btennis\b|\batp\b|\bwta\b|wimbledon"""),
        "Rugby" to Regex("""(?i)\brugby\b|six nations|\burc\b"""), "Cricket" to Regex("""(?i)\bcricket\b|\bipl\b|\bt20\b|test match"""),
    )
    private val EVENT_LEAGUES = setOf("Formula 1", "MotoGP", "NASCAR", "UFC", "Boxing", "WWE", "Golf", "Tennis", "Cricket")
    private const val OTHER = "Other sports"

    /** "Home v Away" taken out of a programme title, with whatever stood in front of it (often the league). Null when there is no such pair. */
    fun parseVersus(title: String): Triple<String, String, String>? {
        val t = title.replace(TAGS, " ").replace(Regex("""\s+"""), " ").trim()
        val m = VERSUS.find(t) ?: return null
        var left = t.substring(0, m.range.first).trim()
        var right = t.substring(m.range.last + 1).trim()
        var prefix = ""
        val cut = Regex("""\s[-–|]\s|:\s|\|""").findAll(left).lastOrNull()
        if (cut != null) { prefix = left.substring(0, cut.range.first).trim(); left = left.substring(cut.range.last + 1).trim() }
        val end = Regex("""\s[-–|]\s|:\s|\||,\s|\s(?:live|from|at|in)\b""", RegexOption.IGNORE_CASE).find(right)
        if (end != null) right = right.substring(0, end.range.first).trim()
        if (left.length !in 2..34 || right.length !in 2..34 || left.split(' ').size > 4 || right.split(' ').size > 4) return null
        return Triple(prefix, left, right)
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("""\b(fc|afc|cf|sc)\b"""), "").replace(Regex("""[^a-z0-9]"""), "")

    fun quality(name: String): Int {
        val n = name.uppercase()
        return when {
            Regex("""\b(4K|UHD|2160)""").containsMatchIn(n) -> 4
            Regex("""\b(FHD|1080)""").containsMatchIn(n) -> 3
            Regex("""\b(HD|720)""").containsMatchIn(n) -> 2
            Regex("""\b(SD|LQ|LOW)\b""").containsMatchIn(n) -> 0
            else -> 1
        }
    }

    private fun leagueOf(prefix: String, title: String, category: String, channel: String): String {
        for (text in listOf(prefix, title, category, channel)) for ((name, re) in LEAGUES) if (re.containsMatchIn(text)) return name
        val cat = category.replace(Regex("""^\s*(?:\|[A-Za-z]{2,3}\|\s*|\[[A-Za-z]{2,3}]\s*|[A-Za-z]{2,3}\s*[|:\-]\s*)"""), "").replace(Regex("""(?i)\b(4k|uhd|fhd|hd|sd)\b"""), "").trim()
        if (prefix.length in 3..28 && !SPORT_CHANNEL.matches(prefix.lowercase())) return prefix
        return if (cat.length in 3..28 && !Regex("""(?i)^(sports?|football|soccer|live|events?|ppv)$""").matches(cat)) cat.replaceFirstChar { it.uppercase() } else OTHER
    }

    private class Raw(val league: String, val title: String, val home: String, val away: String, val key: String, val start: Long, val end: Long)

    /**
     * Builds the league list. [guide] gives a channel's programmes; [rawName] the provider's own name of a channel (for the quality score, because the
     * sorter may have removed the HD tags from the shown name); [now] is in seconds. Games over, or more than [horizonSec] away, are dropped.
     */
    fun build(categories: List<LiveCategory>, channels: List<LiveChannel>, guide: (LiveChannel) -> List<EpgEntry>, now: Long, rawName: (LiveChannel) -> String = { it.name }, horizonSec: Long = 36 * 3600L): List<SportsLeague> {
        val catName = categories.associate { it.id to it.name }
        class Acc(val game: Raw, val chans: LinkedHashMap<Long, SportsChannel> = LinkedHashMap())
        val games = ArrayList<Acc>()
        val byKey = HashMap<String, MutableList<Acc>>()
        for (ch in channels) {
            val cat = catName[ch.categoryId].orEmpty()
            val sportsChannel = SPORT_CHANNEL.containsMatchIn(cat) || SPORT_CHANNEL.containsMatchIn(ch.name)
            for (e in guide(ch)) {
                if (e.end <= now || e.start > now + horizonSec) continue
                val len = e.end - e.start
                if (len < 45 * 60 || len > 12 * 3600 || NOT_LIVE.containsMatchIn(e.title.replace(TAGS, " "))) continue
                val v = parseVersus(e.title)
                val raw: Raw
                if (v != null) {
                    val league = leagueOf(v.first, e.title, cat, ch.name)
                    if (!sportsChannel && LEAGUES.none { it.first == league }) continue // "A v B" on a channel that is not sport and names no known league
                    val key = listOf(norm(v.second), norm(v.third)).sorted().joinToString("|")
                    raw = Raw(league, v.second + " v " + v.third, v.second, v.third, key, e.start, e.end)
                } else {
                    val league = LEAGUES.firstOrNull { it.second.containsMatchIn(e.title) }?.first ?: continue
                    if (league !in EVENT_LEAGUES) continue
                    raw = Raw(league, e.title.replace(TAGS, " ").replace(Regex("""\s+"""), " ").trim(), "", "", "e:" + norm(e.title), e.start, e.end)
                }
                val list = byKey.getOrPut(raw.key) { ArrayList() }
                val acc = list.firstOrNull { Math.abs(it.game.start - raw.start) <= 3 * 3600 } ?: Acc(raw).also { list.add(it); games.add(it) }
                acc.chans.putIfAbsent(ch.streamId, SportsChannel(ch.streamId, ch.name, quality(rawName(ch))))
            }
        }
        val byLeague = games.map { a -> SportsGame(a.game.league, a.game.title, a.game.home, a.game.away, a.game.start, a.game.end, a.chans.values.sortedWith(compareByDescending<SportsChannel> { it.quality }.thenBy { it.name.lowercase() })) }.groupBy { it.league }
        return byLeague.map { (name, list) -> SportsLeague(name, list.sortedWith(compareByDescending<SportsGame> { it.live(now) }.thenBy { it.start }.thenBy { it.title })) }
            .sortedWith(compareByDescending<SportsLeague> { it.liveCount(now) > 0 }.thenByDescending { it.games.size }.thenBy { it.name })
    }
}
