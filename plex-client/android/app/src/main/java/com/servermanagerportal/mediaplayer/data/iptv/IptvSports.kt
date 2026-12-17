package com.servermanagerportal.mediaplayer.data.iptv

/** One channel that shows a game, with a rough picture-quality score (higher is better) read from its name. */
data class SportsChannel(val streamId: Long, val name: String, val quality: Int)

/** A game (or race) found in the guide: its sport, league, when it is on and every channel of the playlist that carries it. */
data class SportsGame(val sport: String, val league: String, val title: String, val home: String, val away: String, val start: Long, val end: Long, val channels: List<SportsChannel>, val homeLogo: String = "", val awayLogo: String = "", val leagueLogo: String = "", val unconfirmed: List<SportsChannel> = emptyList(), val venue: String = "", val ukChannels: List<String> = emptyList(), val fixture: Fixture? = null) {
    fun live(now: Long) = start <= now && end > now
}

/** One section of the Sports page (a sport): Football, Formula 1, NBA, NFL or Hockey. */
data class SportsLeague(val name: String, val games: List<SportsGame>) { fun liveCount(now: Long) = games.count { it.live(now) } }

/**
 * Sports section (developer mode): finds games in the guide data the provider already supplies (nothing outside the playlist is asked) and
 * groups them into five sports only: Football (every league), Formula 1, NBA, NFL and Hockey (NHL). For each game it lists the playlist's
 * channels showing it. A game is a programme titled "A v B" (also "vs" or "@"); Formula 1 sessions need no teams. Replays, highlights and
 * studio shows are left out, and so is every other sport.
 */
object IptvSports {
    val SPORTS = listOf("Football", "Formula 1", "NBA", "NFL", "Hockey")
    private val SPORT_CHANNEL = Regex("""(?i)\b(sports?|football|soccer|futbol|calcio|nba|nfl|nhl|dazn|espn|eurosport|bein|sky sports?|bt sport|tnt sports?|premier|laliga|la liga|serie a|bundesliga|ligue 1|f1|formula|supersport|viaplay|match ?tv|ppv|arena|cl|uefa)\b""")
    private val VERSUS = Regex("""\s(?:v|vs\.?|versus|@)\s""", RegexOption.IGNORE_CASE)
    private val NOT_LIVE = Regex("""(?i)\b(highlights?|replay|re-?air|classic|review|preview|round-?up|rewind|magazine|best of|goals|condensed|archive|recap|show|news|weekly|daily|extra|reaction|studio|analysis|build-?up|story of|documentary)\b""")
    private val OTHER_SPORT = Regex("""(?i)\b(rugby|cricket|tennis|golf|boxing|ufc|mma|wwe|baseball|mlb|darts|snooker|netball|volleyball|handball|motogp|nascar|athletics|cycling|swimming|euroleague|wnba|ncaa|college|nrl|afl|lacrosse|futsal|beach soccer|esports?|wimbledon|atp|wta|roland garros|us open|australian open|grand slam|ryder cup|olympics?)\b""")
    private val SKY_SIMULCAST = Regex("""sky sports (football|main event|premier league)""")
    private val SKY_OTHER = Regex("""cricket|golf|f1|formula|racing|news|darts|tennis|box office""")
    private val TNT_ULTIMATE = Regex("""ultimate""")
    private val FOUR_K = Regex("""(?i)\b(4k|uhd)\b""")
    private val TAGS = Regex("""\([^)]*\)|\[[^\]]*]""")

    /** Known leagues: the first one named in the title, the category or the channel decides (the sport follows from the league). */
    private val LEAGUES = listOf(
        "Champions League" to Regex("""(?i)champions league|\bucl\b"""), "Europa League" to Regex("""(?i)europa league|\buel\b"""),
        "Conference League" to Regex("""(?i)conference league"""), "FA Cup" to Regex("""(?i)\bfa cup\b"""), "EFL Cup" to Regex("""(?i)carabao|efl cup|league cup"""),
        "Scottish Premiership" to Regex("""(?i)scottish premiership|\bspfl\b"""), "Championship" to Regex("""(?i)\befl championship|sky bet championship|the championship\b"""),
        "League One" to Regex("""(?i)\bleague one\b"""), "League Two" to Regex("""(?i)\bleague two\b"""),
        "Premier League" to Regex("""(?i)premier league|\bepl\b"""), "La Liga" to Regex("""(?i)la ?liga"""), "Serie A" to Regex("""(?i)serie a\b"""),
        "Bundesliga" to Regex("""(?i)bundesliga"""), "Ligue 1" to Regex("""(?i)ligue 1"""), "Eredivisie" to Regex("""(?i)eredivisie"""),
        "Primeira Liga" to Regex("""(?i)primeira liga|liga portugal"""), "Super Lig" to Regex("""(?i)super lig"""), "Saudi Pro League" to Regex("""(?i)saudi pro league|roshn"""),
        "MLS" to Regex("""\bMLS\b"""), "Liga MX" to Regex("""(?i)liga mx"""), "Copa Libertadores" to Regex("""(?i)libertadores"""),
        "World Cup" to Regex("""(?i)world cup"""), "Euros" to Regex("""(?i)\beuros?\b|european championship"""), "Nations League" to Regex("""(?i)nations league"""),
        "Women's Super League" to Regex("""(?i)women'?s super league|\bwsl\b"""),
        "NBA" to Regex("""(?i)\bnba\b"""), "NFL" to Regex("""(?i)\bnfl\b"""), "NHL" to Regex("""(?i)\bnhl\b|ice hockey"""),
        "Formula 1" to Regex("""(?i)formula ?1|\bf1\b"""),
    )
    private val SPORT_OF = mapOf("NBA" to "NBA", "NFL" to "NFL", "NHL" to "Hockey", "Formula 1" to "Formula 1")
    private val FOOTBALL_WORD = Regex("""(?i)\b(football|soccer|futbol|fussball|calcio|futebol)\b""")
    private const val UNKNOWN = "Football"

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

    private fun leagueNamed(vararg texts: String): String? { for (t in texts) for ((name, re) in LEAGUES) if (re.containsMatchIn(t)) return name; return null }

    private class Raw(val sport: String, val league: String, val title: String, val home: String, val away: String, val key: String, val start: Long, val end: Long)

    /**
     * Builds the sections. [guide] gives a channel's programmes; [rawName] the provider's own name of a channel (for the quality score, because the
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
                val plain = e.title.replace(TAGS, " ")
                if (len < 45 * 60 || len > 12 * 3600 || NOT_LIVE.containsMatchIn(plain) || OTHER_SPORT.containsMatchIn(plain)) continue
                val v = parseVersus(e.title)
                val raw: Raw
                if (v != null) {
                    val named = leagueNamed(v.first, e.title, cat, ch.name)
                    val sport: String; val league: String
                    if (named != null) { sport = SPORT_OF[named] ?: "Football"; league = named }
                    else {
                        // no league named: on a sport channel a plain "A v B" is football, unless the channel or category says another sport
                        if (!sportsChannel || OTHER_SPORT.containsMatchIn(cat) || OTHER_SPORT.containsMatchIn(ch.name)) continue
                        sport = "Football"
                        league = if (v.first.length in 3..28 && !SPORT_CHANNEL.containsMatchIn(v.first)) v.first else UNKNOWN
                    }
                    if (sport == "Formula 1") continue
                    val key = listOf(norm(v.second), norm(v.third)).sorted().joinToString("|")
                    raw = Raw(sport, league, v.second + " v " + v.third, v.second, v.third, key, e.start, e.end)
                } else {
                    if (LEAGUES.firstOrNull { it.second.containsMatchIn(plain) }?.first != "Formula 1") continue // only Formula 1 has sessions without two sides
                    raw = Raw("Formula 1", "Formula 1", plain.replace(Regex("""\s+"""), " ").trim(), "", "", "e:" + norm(plain), e.start, e.end)
                }
                val list = byKey.getOrPut(raw.key) { ArrayList() }
                val acc = list.firstOrNull { Math.abs(it.game.start - raw.start) <= 3 * 3600 } ?: Acc(raw).also { list.add(it); games.add(it) }
                acc.chans.putIfAbsent(ch.streamId, SportsChannel(ch.streamId, ch.name, quality(rawName(ch))))
            }
        }
        // one section per football league (games with no league named go in "Football"), and one each for Formula 1, NBA, NFL and Hockey
        return sections(games.map { a -> SportsGame(a.game.sport, a.game.league, a.game.title, a.game.home, a.game.away, a.game.start, a.game.end, a.chans.values.sortedWith(compareByDescending<SportsChannel> { it.quality }.thenBy { it.name.lowercase() })) }, now)
    }

    private fun sections(all: List<SportsGame>, now: Long): List<SportsLeague> {
        val sections = all.groupBy { if (it.sport == "Football") it.league else it.sport }.map { (name, list) -> SportsLeague(name, list.sortedWith(compareByDescending<SportsGame> { it.live(now) }.thenBy { it.start }.thenBy { it.title })) }
        return sections.sortedWith(compareBy<SportsLeague> { SPORTS.indexOf(if (it.games[0].sport == "Football") "Football" else it.name) }.thenByDescending { it.liveCount(now) > 0 }.thenByDescending { it.games.size }.thenBy { it.name })
    }

    /**
     * Matches the feed's real fixtures to the playlist: a fixture is on a channel when one of the channel's programmes starts around the
     * kick-off and its title names both sides (Formula 1: names the race and says Formula 1 or Grand Prix). Only fixtures with at least one
     * channel are listed, so a game the playlist does not carry never shows. The page is then built from real leagues, clubs and crests.
     */
    fun matchFeed(fixtures: List<Fixture>, channels: List<LiveChannel>, guide: (LiveChannel) -> List<EpgEntry>, now: Long, categories: List<LiveCategory> = emptyList(), listings: List<UkListing> = emptyList(), keepAll: Boolean = false, rawName: (LiveChannel) -> String = { it.name }): List<SportsLeague> {
        val catName = categories.associate { it.id to it.name }
        val sorted = fixtures.sortedBy { it.start }
        val found = LinkedHashMap<Fixture, LinkedHashMap<Long, SportsChannel>>()
        val starts = LongArray(sorted.size) { sorted[it].start }
        val noGuide = ArrayList<SportsChannel>() // sports channels the guide says nothing about (such as the UK Sky Sports channels of some providers): offered as "more channels", not as confirmed
        for (ch in channels) {
            val entries = guide(ch)
            if (entries.isEmpty() && (SPORT_CHANNEL.containsMatchIn(catName[ch.categoryId].orEmpty()) || SPORT_CHANNEL.containsMatchIn(ch.name)) && noGuide.size < 400) noGuide.add(SportsChannel(ch.streamId, ch.name, quality(rawName(ch))))
            for (e in entries) {
                if (e.end <= now || e.start > now + 3 * 86400) continue
                val len = e.end - e.start
                if (len < 40 * 60 || len > 12 * 3600 || e.title.length > 160) continue
                var lo = java.util.Arrays.binarySearch(starts, e.start - 5400)
                if (lo < 0) lo = -lo - 1
                var padded: String? = null
                var sides: Pair<String, String>? = null; var sidesDone = false
                var i = lo
                while (i < sorted.size && sorted[i].start <= e.end - 1200) {
                    val f = sorted[i]; i++
                    if (padded == null) padded = " " + SportsFeed.words(e.title.replace(TAGS, " ")) + " "
                    if (!sidesDone) { sides = sidesOf(e.title); sidesDone = true }
                    if (!hit(f, padded, sides)) continue
                    found.getOrPut(f) { LinkedHashMap() }.putIfAbsent(ch.streamId, SportsChannel(ch.streamId, ch.name, quality(rawName(ch))))
                }
            }
        }
        // UK listings (which channel shows which game): a listing names the game and a channel; the playlist channels called that are added as confirmed
        if (listings.isNotEmpty()) {
            val byKey = channels.groupBy { UkListings.channelKey(it.name) }
            val sky4k = channels.filter { UkListings.channelKey(it.name).startsWith("sky sports") && FOUR_K.containsMatchIn(rawName(it) + " " + it.name) && !SKY_OTHER.containsMatchIn(UkListings.channelKey(it.name)) }
            // a TNT Sports game is also on TNT Ultimate and the TNT Sports 4K channels
            val tnt4k = channels.filter { val k = UkListings.channelKey(it.name); k.startsWith("tnt ") && (TNT_ULTIMATE.containsMatchIn(k) || FOUR_K.containsMatchIn(rawName(it) + " " + it.name)) }
            for (l in listings) {
                val key = UkListings.channelKey(l.channel)
                // a Sky Sports Football / Main Event / Premier League game is also on the 4K Sky Sports channels (Sky Sports 1 4K, 2 4K, Main Event 4K...), which the listings never name
                val chs = (byKey[key].orEmpty() + (if (SKY_SIMULCAST.matches(key)) sky4k else if (key.startsWith("tnt ")) tnt4k else emptyList())).distinctBy { it.streamId }.ifEmpty { continue }
                val padded = " " + SportsFeed.words((l.title + " " + l.sub).replace(TAGS, " ")) + " "
                val sides = sidesOf(if (l.sub.isNotEmpty()) l.sub else l.title) ?: sidesOf(l.title)
                var i = java.util.Arrays.binarySearch(starts, l.start - 1800).let { if (it < 0) -it - 1 else it }
                while (i < sorted.size && sorted[i].start <= l.start + 7200) {
                    val f = sorted[i]; i++
                    if (!hit(f, padded, sides)) continue
                    val m = found.getOrPut(f) { LinkedHashMap() }
                    for (c in chs) m.putIfAbsent(c.streamId, SportsChannel(c.streamId, c.name, quality(rawName(c))))
                }
            }
        }
        val extra = noGuide.sortedWith(compareByDescending<SportsChannel> { it.quality }.thenBy { it.name.lowercase() }).take(120)
        val rows: List<Pair<Fixture, Map<Long, SportsChannel>>> = if (keepAll) sorted.map { it to (found[it] ?: emptyMap()) } else found.map { it.key to it.value }
        return sections(rows.map { (f, chans) ->
            SportsGame(f.sport, f.league, f.title, f.home?.name.orEmpty(), f.away?.name.orEmpty(), f.start, f.end, chans.values.sortedWith(compareByDescending<SportsChannel> { it.quality }.thenBy { it.name.lowercase() }),
                f.home?.logo.orEmpty(), f.away?.logo.orEmpty(), f.leagueLogo, extra, f.venue, emptyList(), f)
        }, now)
    }

    /**
     * The tracker view: every real fixture of the next few days (live ones included), whether or not the playlist carries it, each with the UK
     * channel names the listings give. Nothing is read from the guide, so this is quick; the channels of one game are found when it is opened.
     */
    fun fromFixtures(fixtures: List<Fixture>, listings: List<UkListing>, now: Long): List<SportsLeague> {
        val sorted = fixtures.filter { it.end > now && it.start <= now + 3 * 86400 }.sortedBy { it.start }
        val starts = LongArray(sorted.size) { sorted[it].start }
        val uk = HashMap<Fixture, LinkedHashSet<String>>()
        for (l in listings) {
            val padded = " " + SportsFeed.words((l.title + " " + l.sub).replace(TAGS, " ")) + " "
            val sides = sidesOf(if (l.sub.isNotEmpty()) l.sub else l.title) ?: sidesOf(l.title)
            var i = java.util.Arrays.binarySearch(starts, l.start - 1800).let { if (it < 0) -it - 1 else it }
            while (i < sorted.size && sorted[i].start <= l.start + 7200) { val f = sorted[i]; i++; if (hit(f, padded, sides)) uk.getOrPut(f) { LinkedHashSet() }.add(l.channel) }
        }
        return sections(sorted.map { f ->
            SportsGame(f.sport, f.league, f.title, f.home?.name.orEmpty(), f.away?.name.orEmpty(), f.start, f.end, emptyList(), f.home?.logo.orEmpty(), f.away?.logo.orEmpty(), f.leagueLogo, emptyList(), f.venue, uk[f]?.toList().orEmpty(), f)
        }, now)
    }

    private val F1_SKIP = setOf("grand", "prix", "formula", "airways", "gran", "premio", "etihad", "qatar", "aramco", "heineken", "pirelli", "crypto", "com", "of", "the", "and", "de", "des", "stati", "uniti", "united", "states")

    private val SPLIT = Regex("""\s+(?:v|vs\.?|versus|@|x|-|\u2013|\u2014)\s+""", RegexOption.IGNORE_CASE)

    /** The two sides of a programme title ("League: A v B (Live)" gives A and B), or null when it does not have two. */
    internal fun sidesOf(title: String): Pair<String, String>? {
        val t = title.replace(TAGS, " ").let { if (it.contains(':') && SPLIT.containsMatchIn(it.substringAfter(':'))) it.substringAfter(':') else it }
        val parts = t.split(SPLIT).map { it.trim() }.filter { it.isNotEmpty() }
        return if (parts.size >= 2 && parts[0].length <= 40 && parts[1].length <= 40) Pair(parts[0], parts[1]) else null
    }

    private fun lev(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) { val cur = IntArray(b.length + 1); cur[0] = i; for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1); prev = cur }
        return prev[b.length]
    }

    private fun subsequence(small: String, big: String): Boolean { var k = 0; for (c in big) if (k < small.length && small[k] == c) k++; return k == small.length }

    /** How well a side of a title ("Man Utd", "Sund'land", "Paris SG") names a team, 0 to 1: shared words (prefixes count), likeness of the letters, short forms. */
    internal fun sideScore(side: String, team: FeedTeam): Double {
        val seg = SportsFeed.words(side); if (seg.isEmpty()) return 0.0
        val segC = seg.replace(" ", ""); val sw = seg.split(' ')
        var best = 0.0
        if (segC.length >= 3 && segC in team.short) best = 0.95
        for (key in team.keys) {
            val keyC = key.replace(" ", ""); val kw = key.split(' ')
            if (seg == key) return 1.0
            if (segC[0] != keyC[0]) continue
            fun same(x: String, y: String) = x == y || (x.length >= 3 && y.startsWith(x)) || (y.length >= 3 && x.startsWith(y)) || (x.length >= 5 && y.length >= 5 && 1.0 - lev(x, y).toDouble() / maxOf(x.length, y.length) >= 0.8)
            val tokens = minOf(sw.count { a -> kw.any { same(a, it) } }.toDouble() / sw.size, kw.count { b -> sw.any { same(it, b) } }.toDouble() / kw.size)
            val chars = 1.0 - lev(segC, keyC).toDouble() / maxOf(segC.length, keyC.length)
            val sub = if (segC.length >= 5 && keyC.length > segC.length && keyC.startsWith(segC.take(3)) && subsequence(segC, keyC)) 0.8 else 0.0
            best = maxOf(best, tokens, chars, sub)
        }
        return best
    }

    private fun hit(f: Fixture, padded: String, sides: Pair<String, String>?): Boolean {
        val h = f.home; val a = f.away
        if (h == null || a == null) { // a Formula 1 session
            if (!(padded.contains(" formula ") || padded.contains(" f1 ") || padded.contains(" grand prix ") || padded.contains(" gp "))) return false
            val place = SportsFeed.words(f.title.substringBefore(" \u00B7 ")).split(' ').filter { it.length >= 4 && it !in F1_SKIP }
            return place.isNotEmpty() && place.any { padded.contains(" $it ") }
        }
        if (h.keys.any { padded.contains(" $it ") } && a.keys.any { padded.contains(" $it ") }) return true
        if (sides == null) return false
        // the names differ (PSG, Man Utd, Sund'land): each side must be close enough to one team (70-80 % alike), either way round
        val s1 = sideScore(sides.first, h) to sideScore(sides.second, a); val s2 = sideScore(sides.first, a) to sideScore(sides.second, h)
        return (s1.first >= 0.75 && s1.second >= 0.75) || (s2.first >= 0.75 && s2.second >= 0.75)
    }
}
