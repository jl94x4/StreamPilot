package com.servermanagerportal.mediaplayer.sptv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SptvEditorTest {
    private fun show(k: String, t: String = "Show $k") = SourceRef(SourceKind.SHOW, "s1", k, t)
    private fun draft(vararg shows: SourceRef, order: Order = Order.SEQ_RANDOM_START) = Draft("", 3, shows.toList(), order)

    @Test fun libraryListKeepsOnlyShowAndFilmLibraries() {
        val j = JSONObject("""{"MediaContainer":{"Directory":[{"key":"1","type":"movie","title":"Films"},{"key":"2","type":"show","title":"TV"},{"key":"3","type":"artist","title":"Music"},{"key":"","type":"show","title":"x"}]}}""")
        val libs = SptvBrowse.libraries(j, "s1", "Home")
        assertEquals(listOf("Films", "TV"), libs.map { it.title }); assertEquals("Home", libs[0].serverName)
    }

    @Test fun genresAndCollectionsAreRead() {
        assertEquals(listOf(Choice("12", "Comedy")), SptvBrowse.genres(JSONObject("""{"MediaContainer":{"Directory":[{"key":"12","title":"Comedy"},{"key":"","title":"bad"}]}}""")))
        assertEquals(listOf(Choice("99", "Marvel")), SptvBrowse.collections(JSONObject("""{"MediaContainer":{"Metadata":[{"ratingKey":"99","title":"Marvel"},{"title":"no key"}]}}""")))
    }

    @Test fun searchKeepsShowsOnlyAndNoRepeats() {
        val j = JSONObject("""{"MediaContainer":{"Hub":[{"Metadata":[{"type":"show","ratingKey":"5","title":"Stag"},{"type":"movie","ratingKey":"6","title":"Film"}]},{"Metadata":[{"type":"show","ratingKey":"5","title":"Stag"},{"type":"episode","ratingKey":"7","title":"Ep"}]}]}}""")
        assertEquals(listOf("Stag"), SptvBrowse.hubShows(j, "s1").map { it.title })
    }

    @Test fun filtersJoinWithAmpersands() {
        assertEquals("", SptvEditor.filterQuery(null, false, null))
        assertEquals("genre=12&unwatched=1", SptvEditor.filterQuery("12", true, null))
        assertEquals("addedAt%3E%3E=-30d", SptvEditor.filterQuery(null, false, 30))
    }

    @Test fun newChannelGetsTheNextNumberAndAName() {
        val c = SptvEditor.channel(Draft("", SptvEditor.nextNumber(emptyList()), listOf(show("1", "Stag"), show("2", "Them")), Order.SEQ_FROM_START), "c1", 7L)
        assertEquals(1, c.number); assertEquals("Stag & Them", c.name); assertEquals(2, c.tracks.size)
        assertEquals(2, SptvEditor.nextNumber(listOf(c)))
        assertEquals("Stag & 2 more", SptvEditor.defaultName(listOf(show("1", "Stag"), show("2"), show("3"))))
    }

    @Test fun sameShowTwiceIsOneTrack() {
        assertEquals(1, SptvEditor.channel(draft(show("1"), show("1")), "c", 1L).tracks.size)
    }

    @Test fun editKeepsTheTracksThatStayAndAddsNew() {
        val c = SptvEditor.channel(draft(show("1"), show("2")), "c", 1L)
        val e = SptvEditor.apply(c, SptvEditor.draft(c).copy(name = "Mine", sources = listOf(show("2"), show("3"))))
        assertEquals("Mine", e.name); assertEquals(2, e.tracks.size)
        assertEquals(c.tracks[1].id, e.tracks[0].id); assertEquals(1L, e.seed); assertEquals("c", e.id)
    }

    @Test fun takingAShowOutOrChangingTheOrderRebuildsButAddingDoesNot() {
        val c = SptvEditor.channel(draft(show("1"), show("2")), "c", 1L)
        val added = SptvEditor.apply(c, SptvEditor.draft(c).copy(sources = listOf(show("1"), show("2"), show("3"))))
        val removed = SptvEditor.apply(c, SptvEditor.draft(c).copy(sources = listOf(show("1"))))
        val reorder = SptvEditor.apply(c, SptvEditor.draft(c).copy(order = Order.SHUFFLE_BAG))
        val renamed = SptvEditor.apply(c, SptvEditor.draft(c).copy(name = "x", number = 9))
        assertFalse(SptvEditor.needsRebuild(c, added)); assertFalse(SptvEditor.needsRebuild(c, renamed))
        assertTrue(SptvEditor.needsRebuild(c, removed)); assertTrue(SptvEditor.needsRebuild(c, reorder))
    }

    @Test fun aPoolOfFilmsOffersFilmOrders() {
        val pool = listOf(SourceRef(SourceKind.MOVIE_FILTER, "s1", "1", "Movie night"))
        assertTrue(SptvEditor.isFilms(pool)); assertFalse(SptvEditor.isFilms(listOf(show("1"))))
        assertEquals(Order.SHUFFLE_BAG, SptvEditor.defaultOrder(true)); assertTrue(SptvEditor.orderChoices(true).none { it.first == Order.SEQ_FROM_START })
        assertEquals("Newest added first", SptvEditor.orderLabel(Order.NEWEST_FIRST, true))
    }

    @Test fun channelsPlayBackToBackWithNoTrailersOrSlots() {
        val c = SptvEditor.channel(draft(show("1")).copy(slots = true, fillers = true), "c", 1L)
        assertFalse(c.fillers)
        assertFalse(c.slots)
        val old = c.copy(fillers = true, slots = true)
        assertFalse(SptvEditor.apply(old, SptvEditor.draft(old)).fillers)
    }

    @Test fun filmPresetsUsePlexFiltersAndTheYear() {
        val p = SptvEditor.filmPresets(2026)
        assertEquals("year%3E%3E=2024", p.first { it.title == "Recent releases" }.query)
        assertEquals("duration%3C%3C=5400000", p.first { it.title == "Short films" }.query)
        assertEquals("", p.first().query)
        assertTrue(p.map { it.name }.toSet().size == p.size) // every preset names its channel differently
    }

    @Test fun showPresetsAndDecades() {
        assertTrue(SptvEditor.showPresets().any { it.query == "sort=addedAt%3Adesc" })
        assertEquals(listOf(2020, 2010, 2000), SptvEditor.decades(2026).take(3))
        assertEquals(1950, SptvEditor.decades(2026).last())
        assertEquals("decade=1990", SptvEditor.decadeQuery(1990))
        assertEquals("1990s", SptvEditor.decadeLabel(1990))
    }

    @Test fun weightsPickAndSkipWatchedReachTheChannel() {
        val a = show("1"); val b = show("2")
        val d = draft(a, b).copy(pick = PickMode.RANDOM, hideWatched = true, weights = mapOf(SptvEditor.trackId(b) to 4))
        val c = SptvEditor.channel(d, "c", 1L)
        assertEquals(PickMode.RANDOM, c.pick)
        assertTrue(c.hideWatched)
        assertEquals(listOf(1, 4), c.tracks.map { it.weight })
        val back = SptvEditor.draft(c)
        assertEquals(4, back.weights[SptvEditor.trackId(b)])
        assertTrue(SptvEditor.needsRebuild(c, SptvEditor.apply(c, back.copy(weights = mapOf(SptvEditor.trackId(b) to 2)))))
        assertTrue(SptvEditor.needsRebuild(c, SptvEditor.apply(c, back.copy(hideWatched = false))))
    }

    @Test fun studioQueryAndPlaylistPicker() {
        assertEquals("studio=Warner%20Bros.".replace("%20", "+"), SptvEditor.studioQuery("Warner Bros."))
        val data = JSONObject("""{"MediaContainer":{"Metadata":[{"ratingKey":"7","title":"Mine","playlistType":"video"},{"ratingKey":"8","title":"Songs","playlistType":"audio"}]}}""")
        assertEquals(listOf("Mine"), SptvBrowse.playlists(data).map { it.title })
        assertTrue(SptvEditor.orderChoices(true, true).first().first == Order.SEQ_FROM_START)
    }

    @Test fun filmsMixedIntoAShowChannelShuffleAndBlockSizeIsKept() {
        val film = SourceRef(SourceKind.MOVIE_FILTER, "s1", "1", "Action films", "genre=1")
        val list = SourceRef(SourceKind.PLAYLIST, "s1", "9", "Mine")
        val d = draft(show("1"), film, list).copy(blockEpisodes = 2)
        val c = SptvEditor.channel(d, "c", 1L)
        assertEquals(listOf(Order.SEQ_RANDOM_START, Order.SHUFFLE_BAG, Order.SEQ_FROM_START), c.tracks.map { it.order })
        assertEquals(2, c.blockEpisodes)
        assertEquals(2, SptvEditor.draft(c).blockEpisodes)
        assertTrue(SptvEditor.needsRebuild(c, SptvEditor.apply(c, SptvEditor.draft(c).copy(blockEpisodes = 0, blockMinutes = 60))))
    }

    @Test fun moreFilmFiltersAndAgeRatings() {
        val names = SptvEditor.filmPresets(2026).map { it.title }
        assertTrue("Long films" in names && "Classics" in names && "1080p films" in names)
        assertEquals("contentRating=TV-MA", SptvEditor.certificateQuery("TV-MA"))
        assertEquals("contentRating=PG-13", SptvEditor.certificateQuery("PG-13"))
    }

    @Test fun autoGenresDropNearDuplicatesAndKeepTheFamiliarOnes() {
        val all = listOf("Action", "Action & Adventure", "Action/Adventure", "Adventure", "Anime", "Comedy", "Crime", "Drama", "Zombies").mapIndexed { i, t -> Choice("$i", t) }
        val got = SptvEditor.autoGenres(all).map { it.title }
        assertEquals(listOf("Comedy", "Drama", "Crime", "Action", "Adventure", "Anime", "Zombies"), got)
        assertEquals(3, SptvEditor.autoGenres(all, 3).size)
    }

    @Test fun movingAndCopyingChannels() {
        fun ch(id: String, n: Int) = SptvEditor.channel(draft(show(id)).copy(number = n), id, 1L)
        val all = listOf(ch("a", 1), ch("b", 2), ch("c", 3))
        assertEquals(listOf("b" to 1, "a" to 2, "c" to 3), SptvEditor.moved(all, "b", -1).sortedBy { it.number }.map { it.id to it.number })
        assertEquals(listOf("a" to 1, "b" to 2, "c" to 3), SptvEditor.moved(all, "a", -1).sortedBy { it.number }.map { it.id to it.number })
        val copy = SptvEditor.duplicate(all[0].copy(favorite = true, hidden = true), "z", 4, 9L)
        assertEquals("Show a copy", copy.name.replace("a copy", "a copy"))
        assertEquals(4, copy.number); assertFalse(copy.favorite); assertFalse(copy.hidden)
    }

    @Test fun schedulingSettingsRoundTripAndDropRemovedShows() {
        val a = show("1"); val b = show("2")
        val ida = SptvEditor.trackId(a); val idb = SptvEditor.trackId(b)
        val d = draft(a, b).copy(dayparts = listOf(Daypart(Days.WEEKDAYS, 360, 720, listOf(ida)), Daypart(Days.bit(4), 0, 1440, listOf(idb))), pins = listOf(Pin(idb, Days.ALL, 1080)), repeatDay = true)
        val c = SptvEditor.channel(d, "c", 1L)
        assertEquals(d.dayparts, c.dayparts); assertEquals(d.pins, c.pins); assertTrue(c.repeatDay)
        val json = SptvJson.channel(c)
        assertEquals(c.dayparts, SptvJson.channel(json).dayparts)
        assertEquals(c.pins, SptvJson.channel(json).pins)
        val without = SptvEditor.apply(c, SptvEditor.draft(c).copy(sources = listOf(a)))
        assertEquals(1, without.dayparts.size); assertTrue(without.pins.isEmpty())
        assertTrue(SptvEditor.needsRebuild(c, without))
        assertEquals("Mon to Fri", SptvEditor.daysLabel(Days.WEEKDAYS)); assertEquals("Fri", SptvEditor.daysLabel(Days.bit(4))); assertEquals("18:30", SptvEditor.minuteLabel(1110))
    }
}
