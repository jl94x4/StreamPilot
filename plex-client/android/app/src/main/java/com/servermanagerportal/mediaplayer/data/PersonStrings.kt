package com.servermanagerportal.mediaplayer.data

/**
 * The words the Person page takes (`person.*` keys, "Show less", the empty-page line), built from the native string
 * source instead of being sent by the web page. Same keys and the same placeholders left as `{count}` style text for
 * [PersonScreen] to fill, as `MediaPlayerPerson.tsx` builds them.
 */
object PersonStrings {
    val KEYS = listOf("more", "showLess", "noBiography", "fullFilmography", "filmographyCount", "knownForOnServer", "careerLabel", "careerSpan", "careerYears",
        "busiestDecade", "decadeLabel", "creditsLabel", "creditsSplit", "nextBirthday", "inDays", "today", "yearsOld", "bornLabel", "diedLabel", "aged",
        "birthplaceLabel", "deathplaceLabel", "movieType", "showType", "onServerBadge", "living", "deceased", "signature")

    private val HOLD = mapOf("count" to "{count}", "from" to "{from}", "to" to "{to}", "decade" to "{decade}", "movies" to "{movies}", "shows" to "{shows}", "name" to "{name}")

    fun forPage(strings: Strings, name: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (k in KEYS) map[k] = strings.t("person.$k", HOLD)
        map["showLess"] = strings.t("common.showLess")
        map["emptyPerson"] = strings.t("mediaPlayerPage.emptyPerson", mapOf("name" to name))
        return map
    }
}
