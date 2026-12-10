package com.servermanagerportal.mediaplayer.data

/**
 * The words the phone first-run setup, Watch Together lobby, Live TV and Downloads pages take, built from the native
 * string source instead of being sent by the web page (same keys and the same fixed English lines as the page builds them).
 */
object ScreenStrings {
    private fun m(s: Strings, key: String, vars: Map<String, Any?> = emptyMap()) = s.t("mediaPlayerPage.$key", vars)

    fun firstRun(s: Strings): Map<String, String> = mapOf(
        "eyebrow" to "Almost there", "headline1" to "Make Home", "headline2" to "yours.",
        "lede" to "Heart the libraries you want on Home. Empty a heart to keep that library\u2019s pinned rows out of sight.",
        "of" to "of", "onHome" to "on Home", "continue" to "Continue to Home", "heartAll" to "Heart all", "clearAll" to "Clear all",
        "note" to "You can change all of this later in Settings \u2192 Home.", "servers" to m(s, "plexServers"), "libraries" to m(s, "homeLibraries"),
        "empty" to m(s, "homeLibrariesEmpty"), "loading" to m(s, "loading"))

    fun watchTogether(s: Strings): Map<String, String> = mapOf(
        "watchTogether" to m(s, "watchTogether"), "inviteCode" to m(s, "watchTogetherInviteCode"), "copyCode" to m(s, "watchTogetherCopyCode"),
        "roster" to m(s, "watchTogetherRoster"), "host" to m(s, "watchTogetherHost"), "start" to m(s, "watchTogetherStart"), "join" to m(s, "watchTogetherJoin"),
        "codeHint" to "ABC123", "tryAgain" to m(s, "watchTogetherTryAgain"), "offerYes" to m(s, "watchTogetherOfferYes"), "offerNo" to m(s, "watchTogetherOfferNo"),
        "declined" to m(s, "watchTogetherOfferDeclined"))

    fun liveTv(s: Strings): Map<String, String> = mapOf(
        "liveTv" to m(s, "liveTv"), "guide" to m(s, "liveTvGuide"), "onNow" to m(s, "liveTvOnNow"), "onAir" to m(s, "liveTvOnAir"), "upNext" to m(s, "liveTvUpNext"),
        "empty" to m(s, "liveTvEmpty"), "onNowEmpty" to m(s, "liveTvOnNowEmpty"), "loading" to m(s, "loading"))

    val DOWNLOAD_KEYS = listOf("navDownloads", "downloadsHint", "downloadsEmpty", "downloadsEmptyHint", "downloadsUnavailable", "downloadProgress", "downloadError", "downloadRemove", "loading")
    fun downloads(s: Strings): Map<String, String> = DOWNLOAD_KEYS.associateWith { m(s, it, mapOf("percent" to "{percent}")) }
}
