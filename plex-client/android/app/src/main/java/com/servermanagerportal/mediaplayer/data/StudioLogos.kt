package com.servermanagerportal.mediaplayer.data

import java.util.concurrent.ConcurrentHashMap

/**
 * Matching Plex's studio and network tags to the brand catalogue (Netflix, Disney, Sony ...), ported from
 * client/media-player/studioLogo.js (`normalizeCompanyName`, `coreCompanyName`, `compactCompanyName`, `aliasKey`,
 * `isStreamingBrandLabel`, `matchDiscoverCompanyByName`, `companyMatchScreen`). The tables are [StudioCatalog].
 */
object StudioLogos {
    private val suffixRe = Regex(
        "\\b(pictures|picture|entertainment|studios?|animation|films?|productions?|motion pictures|group|company|corp(?:oration)?|llc|ltd|inc|media|television|tv|originals?|releasing|distribution|international|home entertainment|filmverleih)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val punctuation = Regex("[.+_\\-–—]")
    private val spaces = Regex("\\s+")

    private fun memo(fn: (String) -> String): (String) -> String {
        val cache = ConcurrentHashMap<String, String>()
        return { value -> cache.getOrPut(value) { fn(value) } }
    }

    val normalize: (String) -> String = memo { v -> v.trim().lowercase().replace("&", " and ").replace(punctuation, " ").replace(spaces, " ").trim() }
    val core: (String) -> String = memo { v -> normalize(v).replace(suffixRe, " ").replace(spaces, " ").trim() }
    val compact: (String) -> String = memo { v -> normalize(v).replace(spaces, "") }

    private val streaming get() = StudioCatalog.STREAMING_ALIASES
    private val studio get() = StudioCatalog.STUDIO_ALIASES

    private val aliasKey: (String) -> String = memo { v ->
        val n = normalize(v); val c = compact(v); val k = core(v)
        streaming[n] ?: streaming[c] ?: streaming[k] ?: studio[n] ?: studio[c] ?: studio[k] ?: n
    }

    private val svod = setOf("netflix", "prime video", "disney", "apple tv", "hulu", "max", "peacock", "discovery", "paramount")

    /** `isStreamingBrandLabel`: an SVOD-only brand (Netflix, Prime Video, Disney+, discovery+ ...), not a broadcaster or a bare studio name. */
    fun isStreamingBrandLabel(name: String): Boolean {
        val n = normalize(name); val c = compact(name); val k = core(name)
        val plus = Regex("\\+|plus", RegexOption.IGNORE_CASE).containsMatchIn(name)
        val key = streaming[n] ?: streaming[c] ?: streaming[k] ?: ""
        if (key.isEmpty() || key !in svod) return k == "amazon" || k == "netflix" || k == "hulu" || k == "peacock"
        if (key == "paramount" && !plus) return false
        if (key == "disney" && !plus) return false
        if (key == "discovery" && !plus && n != "discovery") return n.contains("discovery plus") || c == "discoveryplus" || n == "discovery+"
        return true
    }

    private val catalogAliasKey: (String) -> String = memo { v ->
        val n = normalize(v); val c = compact(v); val k = core(v)
        streaming[n] ?: streaming[c] ?: streaming[n.replace(Regex(" plus$"), "")] ?: streaming[n.replace(Regex("\\+$"), "")]
            ?: studio[n] ?: studio[c] ?: studio[k] ?: n
    }

    /** `matchDiscoverCompanyByName`: the catalogue entry for a Plex tag, or null. */
    fun match(name: String, list: List<StudioCatalog.Company>): StudioCatalog.Company? {
        val want = normalize(name)
        if (want.isEmpty()) return null
        val wantAlias = aliasKey(name); val wantCompact = compact(name); val wantCore = core(name)
        list.firstOrNull { row ->
            val known = normalize(row.name); val knownCore = core(row.name)
            known == want || compact(row.name) == wantCompact || catalogAliasKey(row.name) == wantAlias ||
                (wantCore.isNotEmpty() && knownCore.isNotEmpty() && wantCore == knownCore && wantCore.length >= 3)
        }?.let { return it }
        val ranked = list.sortedByDescending { normalize(it.name).length }
        for (row in ranked) {
            val known = normalize(row.name); val knownCompact = compact(row.name); val knownCore = core(row.name)
            if (known.length < 2) continue
            if (want.startsWith("$known ") || known.startsWith("$want ")) return row
            if (wantCore.isNotEmpty() && knownCore.isNotEmpty() && wantCore.length >= 4 && knownCore.length >= 4) {
                if (wantCore == knownCore || wantCore.startsWith("$knownCore ") || knownCore.startsWith("$wantCore ")) return row
            }
            if (wantCompact.isNotEmpty() && knownCompact.isNotEmpty() && (
                    wantCompact == knownCompact ||
                        (knownCompact.length >= 5 && wantCompact.contains(knownCompact)) ||
                        (wantCompact.length >= 5 && knownCompact.contains(wantCompact)))) return row
            if (known.length >= 4 && (want.contains(known) || known.contains(want))) return row
        }
        return null
    }

    private val stopWords = setOf(
        "the", "and", "of", "a", "co", "pictures", "picture", "studio", "studios", "film", "films",
        "entertainment", "productions", "production", "media", "international", "company", "group",
        "inc", "ltd", "llc", "corp", "corporation", "distribution", "releasing", "presents", "original",
        "originals", "animation", "television", "tv", "plus", "network", "networks", "home", "motion", "channel",
    )
    private val nonWord = Regex("[^a-z0-9+]+")
    private fun screenTokens(v: String) = normalize(v).split(nonWord).filter { it.isNotEmpty() && it !in stopWords }

    /** `companyMatchScreen`: the cheap pre-check that a tag shares a meaningful word with the catalogue or a known alias. */
    fun matchScreen(list: List<StudioCatalog.Company>): (String) -> Boolean {
        val words = HashSet<String>()
        list.forEach { words.addAll(screenTokens(it.name)) }
        for (table in listOf(streaming, studio)) for ((k, v) in table) { words.addAll(screenTokens(k)); words.addAll(screenTokens(v)) }
        return { name -> screenTokens(name).any { it in words } }
    }
}
