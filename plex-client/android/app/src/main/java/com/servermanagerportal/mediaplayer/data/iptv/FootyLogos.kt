package com.servermanagerportal.mediaplayer.data.iptv

/**
 * Club and national-team crests from footylogos.com. The site's list of crest names (about 5,000) ships inside the app, so finding a crest
 * needs no request: the name from the guide is matched to a crest name here, and only the picture itself is loaded from the site's image server.
 * A name that fits more than one crest equally well gets none (the caller falls back to another source, then to initials).
 */
class FootyLogos(slugs: List<String>) {
    companion object {
        private val DROP = setOf("fc", "afc", "cf", "sc", "cd", "ac", "as", "fk", "sk", "club", "the", "de", "calcio", "sv", "ssc", "us", "ud", "rc", "og")
        /** Names the guide uses that are not in the crest name. */
        private val ALIAS = mapOf(
            "paris sg" to "paris-saint-germain-psg", "psg" to "paris-saint-germain-psg", "paris saint germain" to "paris-saint-germain-psg",
            "man utd" to "manchester-united", "man united" to "manchester-united", "man city" to "manchester-city", "spurs" to "tottenham-hotspur",
            "villa" to "aston-villa", "wolves" to "wolverhampton-wanderers", "inter" to "inter-milan", "internazionale" to "inter-milan",
            "rennes" to "stade-rennais", "lyon" to "olympique-lyonnais", "marseille" to "olympique-de-marseille-om", "betis" to "real-betis-balompie",
            "brighton" to "brighton-and-hove-albion", "newcastle" to "newcastle-united", "leeds" to "leeds-united", "west ham" to "west-ham-united",
            "forest" to "nottingham-forest", "nottm forest" to "nottingham-forest", "palace" to "crystal-palace", "atletico" to "atletico-madrid",
            "bayern" to "bayern-munich", "dortmund" to "borussia-dortmund", "gladbach" to "borussia-monchengladbach", "leverkusen" to "bayer-04-leverkusen",
            "dinamo zagreb" to "gnk-dinamo-zagreb", "sporting" to "sporting-cp", "sporting cp" to "sporting-cp", "besiktas" to "besiktas", "bologna" to "bologna",
        )
        fun tokens(s: String): List<String> = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace('&', ' ').split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        fun url(slug: String) = "https://assets.footylogos.com/previews/$slug/$slug-logo-footylogos-320.webp"
    }

    private val all = slugs.map { it.trim() }.filter { it.isNotEmpty() }
    private val set = all.toHashSet()
    private val tok = all.map { tokens(it) }

    /** The crest address for a team name, or null when no crest fits (or several fit equally). */
    fun find(name: String): String? {
        val key = tokens(name).joinToString(" ")
        if (key.isEmpty()) return null
        ALIAS[key]?.let { if (it in set) return url(it) }
        val want = tokens(name).filter { it !in DROP }
        if (want.isEmpty() || want.joinToString("").length < 3) return null
        val exact = all.indexOfFirst { it == want.joinToString("-") }
        if (exact >= 0) return url(all[exact])
        for (suffix in listOf("national-team")) { val s = want.joinToString("-") + "-" + suffix; if (s in set) return url(s) }
        // every word of the name is in the crest name; the one with the fewest other words wins, unless two tie
        var best = -1; var bestExtra = Int.MAX_VALUE; var tie = false
        for (i in all.indices) {
            val t = tok[i]
            if (!want.all { it in t }) continue
            val extra = t.count { it !in want && it !in DROP }
            if (extra < bestExtra) { best = i; bestExtra = extra; tie = false } else if (extra == bestExtra) tie = true
        }
        return if (best >= 0 && !tie && bestExtra <= 2) url(all[best]) else null
    }
}
