package com.servermanagerportal.mediaplayer.data

/**
 * Which WebView `localStorage` keys the player uses and what happens to each when the WebView goes (Phase 0.4,
 * see native-everything-plan.md). The exporter in the last WebView release and the native importer both read this.
 */
object UserDataManifest {
    /** Already mirrored to Capacitor Preferences (`authPersistence.ts`): native reads them in place, no migration. */
    val AUTH = listOf(
        "plexClient.sessionToken", "plexClient.portalBaseUrl", "plexClient.wtRelayUrl", "plexClient.authMode",
        "plexClient.plexServer", "plexClient.plexServers", "plexClient.plexClientId", "plexClient.plexOwnerToken",
        "plexClient.plexHomeUserId", "plexClient.plexHomeAutoSignIn",
    )

    /** User choices and memory. Losing these is a visible regression, so they are exported and imported. */
    val MIGRATE = listOf(
        "portal-media-player-settings",
        "plexClient.directSettings",
        "portal-media-player-finished",
        "portal-media-player-av-choices",
        "portal-media-player-library-prefs-v1",
        "portal-media-player-last-library-path",
        "portal-media-player-recent-searches-v1",
        "portal-media-player-long-press-hint-v1",
        "portal-media-player-apk-whats-new-v1",
        "portal-media-player-search-opened-v1",
        "plexClient.firstRunSetup",
        "plexClient.homeHeroConfig",
        "discoverUiLocale",
        "portal-last-seen-version",
        // Volume, mute and speed of the in-page player: a user choice (small), so it is carried over.
        "portal-media-player-local-playback",
        // The person's own TMDB key (optional metadata source): found by scanning the code for storage keys on 3 Dec.
        "plexClient.tmdbApiKey",
        // The poster size slider (TV / tablet, and the phone's own): found by the 4 Dec re-scan of every storage key.
        "discoveryGridSize.v2",
        "discoveryGridSize.phone.v3",
    )

    /** Keys still to classify before the exporter ships: none (all five were checked on 3 Dec, see [DROP]). */
    val REVIEW = emptyList<String>()

    /** Rebuilt from Plex on demand: dropped. */
    val DROP = listOf(
        "portal-media-player-home-cache-v10",
        "portal-media-player-hero-cache-v5",
        "portal-media-player-libraries-cache",
        "portal-media-player-media-index-v1",
        "smp-hero-cover-art-v3",
        "smp-hero-grids",
        "smp-hero-row-labels-v1",
        "smp-collection-labels-v1",
        "smp-collection-sections-v1",
        "smp-perf-diagnostics",
        "portal-media-player-home-scroll",
        "portal-media-player-library-scroll",
        "portal-media-player-tv-focus-v1",
        "portal-media-player-focus-search",
        "portal-media-player-search-query",
        "portal-media-player-nav-expanded",
        "portal-media-player-mini-width",
        // Checked 3 Dec: saved copy of library home rows (a cache, expires in 3 days); library browse state is written to
        // sessionStorage (gone on close); the screensaver place is a 24 h weather lookup cache; the now-playing companion
        // switch is a Portal home-screen setting (per-subject keys), not player data.
        "portal-media-player-library-home-v1",
        "portal-media-player-library-state-v2",
        "smp-ss-place-v1",
        "portal.home.nowPlayingCompanion.v1",
        // The Portal dashboard's now-playing companion panel (`NowPlayingCompanionPanel`, only reached from `screens.tsx`,
        // not from the player app): its local watchlist is not player data. Re-check if that panel is ever shown in the app.
        "portal.companion.watchlist.v1",
        // Found by the 3 Dec scan: measured logo insets (rebuilt), the in-app log buffer, the 30 min weather cache.
        "smp-logo-insets-v1",
        "smp-app-logs-v1",
        "smp-ss-weather-v1",
        // 4 Dec re-scan: white-logo cache (key prefix `smp-white-logo:v2:` + id, rebuilt from the logo) and the dev switches
        // (`smpNative*`, off by default, a developer choice that the native-only build has no use for).
        "smp-white-logo:v2:",
        "smpNativeScreens", "smpNativeFlow", "smpNativeData", "smpNativeProfile", "smpNativeRoutes", "smpNativeHomeShadow", "smpNativeHomeSource",
    )

    /** Preference file the exporter writes into, next to the auth mirror, so native reads it with [CapacitorPrefs]. */
    const val EXPORT_PREFIX = "smp.export.v1."
    const val EXPORT_DONE_KEY = "smp.export.v1.done"

    fun exportKey(key: String) = EXPORT_PREFIX + key

    fun classify(key: String): String = when (key) {
        in AUTH -> "auth"
        in MIGRATE -> "migrate"
        in REVIEW -> "review"
        in DROP -> "drop"
        else -> "unknown"
    }
}
