package com.servermanagerportal.mediaplayer.data

import org.junit.Test

/** Replays real recordings of the JS client and requires the Kotlin client to return identical JSON. */
class PlexParityTest {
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
        check("hubsFrom differs from the JS client", Fixture.same(org.json.JSONArray(rows), f.expected))
    }

    private fun mapItemParity(name: String) {
        val f = ItemFixture(name)
        val actual = PlexItemMapper(f.server).mapItem(f.meta)
        check("$name mapItem differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun mapItemMovie() = mapItemParity("item_movie")
    @Test fun mapItemShow() = mapItemParity("item_show")
    @Test fun mapItemSeason() = mapItemParity("item_season")
    @Test fun mapItemEpisode() = mapItemParity("item_episode")

    private fun check(message: String, diff: String?) = org.junit.Assert.assertNull("$message: $diff", diff)
}
