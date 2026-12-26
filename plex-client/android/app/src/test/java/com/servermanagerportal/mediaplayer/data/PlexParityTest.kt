package com.servermanagerportal.mediaplayer.data

import org.junit.Test

/** Replays real recordings of the JS client and requires the Kotlin client to return identical JSON. */
class PlexParityTest {
    /** A Continue Watching poster now takes the stamped path Plex sent (the recorded JS client used the bare one, which the server answers from an old copy after a poster change). */
    private val POSTER = setOf("thumb", "thumbUpdatedAt")

    @Test fun libraries() {
        val f = Fixture("libraries")
        val actual = PlexClient(f.state, f.transport).libraries()
        check("libraries differ from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun servers() {
        val f = Fixture("servers")
        check("servers differ from the JS client", Fixture.same(PlexClient(f.state, f.transport).servers(), f.expected))
    }

    @Test fun serversStatus() {
        val f = Fixture("servers_status")
        check("servers/status differ from the JS client", Fixture.same(PlexClient(f.state, f.transport).serversStatus(), f.expected))
    }

    @Test fun hubsFromPromoted() {
        val f = HubsFixture("hubs_promoted")
        val rows = HomeHubBuilder(f.server, f.many, f.seasonPoster) { it }.hubsFrom(f.data)
        check("hubsFrom differs from the JS client", Fixture.same(org.json.JSONArray(rows), f.expected, skip = POSTER))
    }

    @Test fun pinnedHubsFillEmptyShells() {
        val f = FillFixture("fill_pinned")
        val rows = f.filler.pinnedHubs(f.input)
        check("pinnedHubs differs from the JS client", Fixture.same(org.json.JSONArray(rows), f.expected))
        check("Kotlin skipped requests the JS made", f.unasked().takeIf { it.isNotEmpty() }?.joinToString())
    }

    @Test fun recentFallbackHubs() {
        val f = FillFixture("fill_fallback")
        val rows = f.filler.loadRecentFallbackHubs(f.input)
        check("loadRecentFallbackHubs differs from the JS client", Fixture.same(org.json.JSONArray(rows), f.expected))
        check("Kotlin skipped requests the JS made", f.unasked().takeIf { it.isNotEmpty() }?.joinToString())
    }

    @Test fun continueWatching() {
        val f = FillFixture("cont")
        val expected = f.result!!
        val items = f.continueWatching.plexContinueWatchingItems(f.input)
        check("plexContinueWatchingItems differs from the JS client", Fixture.same(org.json.JSONArray(items), expected.getJSONArray("items"), skip = POSTER))
        val refreshed = f.continueWatching.refreshContinueEpisodeThumbs(items)
        check("refreshContinueEpisodeThumbs differs from the JS client", Fixture.same(org.json.JSONArray(refreshed), expected.getJSONArray("refreshed"), skip = POSTER))
        check("Kotlin skipped requests the JS made", f.unasked().takeIf { it.isNotEmpty() }?.joinToString())
    }

    @Test fun homeFastPass() {
        HomeLoader.clearCaches()
        ContinueWatching.clearCaches()
        val f = FillFixture("home")
        val expected = f.result!!
        val loader = HomeLoader(f.client, f.server, f.many, HomeSettings(continueWatchingSeasonPoster = f.seasonPoster), now = { f.at }, shuffler = { it })
        val actual = loader.load(full = false)
        check("loadServerHome hubs differ from the JS client", Fixture.same(org.json.JSONArray(actual.hubs), expected.getJSONArray("hubs"), skip = POSTER))
        check("loadServerHome onDeck differs from the JS client", Fixture.same(org.json.JSONArray(actual.onDeck), expected.getJSONArray("onDeck"), skip = POSTER))
        check("loadServerHome sections differ from the JS client", Fixture.same(org.json.JSONArray(actual.sections), expected.getJSONArray("sections")))
        org.junit.Assert.assertEquals(expected.getBoolean("partial"), actual.partial)
        check("Kotlin skipped requests the JS made", f.unasked().takeIf { it.isNotEmpty() }?.joinToString())
    }

    private fun libraryParity(name: String) {
        LibraryBrowse.clearCaches()
        val f = Fixture(name)
        val path = f.route.substringBefore('?')
        val query = f.route.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
        val actual = LibraryBrowse(PlexClient(f.state, f.transport), f.state).browse(path.substringAfter("/libraries/"), query)
        check("$name differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun libraryPage() = libraryParity("libpage")
    @Test fun libraryLetterJump() = libraryParity("libletter")

    private fun itemRouteParity(name: String) {
        ItemService.clearCaches()
        val f = Fixture(name)
        val key = f.route.substringBefore('?').substringAfterLast('/')
        val serverId = f.route.substringAfter("server=", "").substringBefore('&')
        val service = ItemService(PlexClient(f.state, f.transport), f.state, f.transport, { listOf("TOKEN") }, accountToken = { "TOKEN" })
        val actual = service.item(key, serverId)
        check("$name /item differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun itemRouteMovie() = itemRouteParity("itm_movie")
    @Test fun itemRouteShow() = itemRouteParity("itm_show")
    @Test fun itemRouteSeason() = itemRouteParity("itm_season")
    @Test fun itemRouteEpisode() = itemRouteParity("itm_episode")

    @Test fun searchAcrossServers() {
        val f = Fixture("srch")
        val q = java.net.URLDecoder.decode(f.route.substringAfter("q=").substringBefore('&'), "UTF-8")
        val actual = SearchService(PlexClient(f.state, f.transport), f.state).search(q)
        check("/search differs from the JS client", Fixture.same(actual, f.expected))
    }

    private fun routeQuery(route: String) = route.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }
    private fun routeKey(route: String) = java.net.URLDecoder.decode(route.substringBefore('?').substringAfterLast('/'), "UTF-8")

    @Test fun studioPage() {
        val f = Fixture("pg_studio")
        val actual = LibraryPages(PlexClient(f.state, f.transport), f.state).studio(routeKey(f.route), routeQuery(f.route))
        check("/studio differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun collectionPage() {
        val f = Fixture("pg_coll")
        val actual = LibraryPages(PlexClient(f.state, f.transport), f.state, shuffler = { it }).collection(routeKey(f.route), routeQuery(f.route))
        check("/collection differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun personPage() {
        val f = Fixture("pg_person")
        // The biography comes from Plex Discover / Wikipedia, not Plex library data: hand the recorded profile in.
        val profile = f.expected.optJSONObject("profile")
        val actual = LibraryPages(PlexClient(f.state, f.transport), f.state, profileFor = { profile?.let { org.json.JSONObject(it.toString()) } })
            .person(routeKey(f.route), routeQuery(f.route))
        check("/person differs from the JS client", Fixture.same(actual, f.expected))
    }

    private fun activity(f: Fixture) = ActivityPages(PlexClient(f.state, f.transport), f.state, f.transport, accountToken = { "TOKEN" })

    @Test fun watchHistory() {
        val f = Fixture("act_hist")
        check("/history differs from the JS client", Fixture.same(activity(f).history(), f.expected))
    }

    @Test fun insightsQuick() {
        val f = Fixture("act_ins")
        check("/insights differs from the JS client", Fixture.same(activity(f).insights(quick = true), f.expected))
    }

    @Test fun watchlist() {
        ActivityPages.clearCaches()
        val f = Fixture("act_wl")
        check("/watchlist differs from the JS client", Fixture.same(activity(f).watchlist(), f.expected))
    }

    @Test fun liveTvSources() {
        LiveTvService.clearCaches()
        val f = Fixture("ltv_src")
        check("/livetv/sources differs from the JS client", Fixture.same(LiveTvService(PlexClient(f.state, f.transport), f.state).sources(), f.expected))
    }

    private fun subRoutes(f: Fixture, shuffler: (List<org.json.JSONObject>) -> List<org.json.JSONObject> = { it }): ItemSubRoutes {
        ItemService.clearCaches()
        val items = ItemService(PlexClient(f.state, f.transport), f.state, f.transport, { listOf("TOKEN") }, accountToken = { "TOKEN" })
        return ItemSubRoutes(PlexClient(f.state, f.transport), f.state, items, shuffler)
    }
    private fun subKey(f: Fixture) = routeKey(f.route.substringBefore('?').substringBeforeLast('/'))
    private fun subServer(f: Fixture) = routeQuery(f.route)["server"]

    private fun subParity(name: String, run: (ItemSubRoutes, String, String?) -> org.json.JSONObject) {
        val f = Fixture(name)
        check("$name differs from the JS client", Fixture.same(run(subRoutes(f), subKey(f), subServer(f)), f.expected))
    }

    @Test fun moreMovie() = subParity("sub_more_movie") { r, k, s -> r.more(k, s) }
    @Test fun moreShow() = subParity("sub_more_show") { r, k, s -> r.more(k, s) }
    @Test fun castRoute() = subParity("sub_cast_movie") { r, k, s -> r.cast(k, s) }
    @Test fun voiceActivityRoute() = subParity("sub_voice_movie") { r, k, s -> r.voiceActivity(k, s) }
    @Test fun subtitleSearchRoute() = subParity("sub_subs_movie") { r, k, s -> r.subtitleSearch(k, s, "en") }
    @Test fun popularTracksRoute() = subParity("sub_pop_artist") { r, k, s -> r.popularTracks(k, s) }

    /** Radio shuffles (Math.random in the JS), so the head track and the set of tracks must agree, not the order. */
    @Test fun radioRoute() {
        val f = Fixture("sub_radio_artist")
        val actual = subRoutes(f).radio(subKey(f), subServer(f)).getJSONArray("items")
        val want = f.expected.let { (it as org.json.JSONObject).getJSONArray("items") }
        // The same song twice keeps whichever copy the shuffle put first, so compare songs, not copies.
        fun songs(a: org.json.JSONArray) = (0 until a.length()).map { a.getJSONObject(it) }
            .map { "${it.optString("showTitle").lowercase()}|${it.getString("title").lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()}" }
        org.junit.Assert.assertEquals(want.getJSONObject(0).getString("ratingKey"), actual.getJSONObject(0).getString("ratingKey"))
        org.junit.Assert.assertEquals(songs(want).sorted(), songs(actual).sorted())
    }

    @Test fun playlistList() {
        val f = Fixture("pl_list")
        check("/playlists differs from the JS client", Fixture.same(Playlists(PlexClient(f.state, f.transport), f.state).list(), f.expected))
    }

    @Test fun playlistItems() {
        val f = Fixture("pl_items")
        val key = java.net.URLDecoder.decode(f.route.substringAfterLast('/'), "UTF-8")
        check("/playlists/{key} differs from the JS client", Fixture.same(Playlists(PlexClient(f.state, f.transport), f.state).playlist(key), f.expected))
    }

    @Test fun liveTvGuide() {
        LiveTvService.clearCaches()
        val f = Fixture("ltv_guide")
        val actual = LiveTvService(PlexClient(f.state, f.transport), f.state, now = { f.at }).guide(routeQuery(f.route))
        check("/livetv/guide differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun liveTvOnNow() {
        LiveTvService.clearCaches()
        val f = Fixture("ltv_onnow")
        val actual = LiveTvService(PlexClient(f.state, f.transport), f.state, now = { f.at }).onNow(routeQuery(f.route))
        check("/livetv/onnow differs from the JS client", Fixture.same(actual, f.expected))
    }

    private fun mapItemParity(name: String) {
        val f = ItemFixture(name)
        val actual = PlexItemMapper(f.server).mapItem(f.meta)
        // native only: every stretch of credits, for films with picture between them
        actual.optJSONObject("markers")?.remove("creditsList")
        check("$name mapItem differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun mapItemMovie() = mapItemParity("item_movie")
    @Test fun mapItemShow() = mapItemParity("item_show")
    @Test fun mapItemSeason() = mapItemParity("item_season")
    @Test fun mapItemEpisode() = mapItemParity("item_episode")

    private fun check(message: String, diff: String?) = org.junit.Assert.assertNull("$message: $diff", diff)
}
