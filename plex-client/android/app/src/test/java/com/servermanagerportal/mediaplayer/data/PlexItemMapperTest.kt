package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexItemMapperTest {
    private val server = PlexServer("s1", "Home", "http://10.0.0.2:32400", "tok")
    private val mapper = PlexItemMapper(server)
    private fun j(s: String) = JSONObject(s)

    private val movie = j(
        """{"ratingKey":"845720","type":"movie","title":"Ali G Indahouse","year":2002,"summary":"Sum",
        "thumb":"/library/metadata/845720/thumb/1","art":"/library/metadata/845720/art/2","duration":5280000,
        "contentRating":"15","viewCount":2,"addedAt":1700000000,"guid":"plex://movie/abc","studio":"UIP",
        "Genre":[{"tag":"Comedy"},{"tag":""}],"Director":[{"id":9,"tag":"Mark Mylod","thumb":"/library/metadata/9/thumb/1"}],
        "Role":[{"id":1,"tag":"Sacha","role":"Ali","thumb":"https://images.plex.tv/a.jpg?X-Plex-Token=x"}],
        "Guid":[{"id":"imdb://tt0284837"},{"id":"tmdb://5"}],
        "Media":[{"id":11,"videoResolution":"1080","height":1080,"bitrate":9000,"container":"mkv","videoCodec":"h264",
          "Part":[{"id":21,"file":"/m/Ali G.mkv","size":123,"Stream":[
            {"streamType":1,"codec":"h264","width":1920,"height":1080,"frameRate":23.976},
            {"streamType":2,"id":31,"codec":"eac3","channels":6,"language":"English","selected":1},
            {"streamType":3,"id":41,"codec":"srt","language":"English","forced":1}]}]}],
        "Marker":[{"type":"credits","startTimeOffset":5000000,"endTimeOffset":5280000}],
        "Chapter":[{"tag":"","startTimeOffset":0,"endTimeOffset":1000,"index":1}]}""",
    )

    @Test fun movieCoreFields() {
        val o = mapper.mapItem(movie)
        assertEquals("845720", o.getString("ratingKey"))
        assertEquals("movie", o.getString("type"))
        assertEquals(2002L, o.getLong("year"))
        assertEquals(
            "http://10.0.0.2:32400/photo/:/transcode?width=300&height=450&minSize=1&upscale=0&quality=90" +
                "&url=%2Flibrary%2Fmetadata%2F845720%2Fthumb%2F1&X-Plex-Token=tok",
            o.getString("thumb"),
        )
        assertEquals("/library/metadata/845720/thumb/1", o.getString("thumbPath"))
        assertTrue(o.isNull("parentThumbPath"))
        assertEquals(1700000000000L, o.getLong("addedAt"))
        assertTrue(o.getBoolean("watched"))
        assertTrue(o.getBoolean("canPlay"))
        assertEquals("UIP", o.getString("studio"))
        assertEquals("s1", o.getString("serverId"))
        assertEquals(1, o.getJSONArray("genres").length())
        assertEquals(5L, o.getLong("tmdbId"))
        assertEquals(5L, o.getLong("showTmdbId"))
        assertEquals("plex://movie/abc", o.getString("plexGuid"))
        assertTrue(o.isNull("showPlexGuid"))
    }

    @Test fun peopleAndThumbRules() {
        val o = mapper.mapItem(movie)
        val cast = o.getJSONArray("cast").getJSONObject(0)
        assertEquals("Sacha", cast.getString("name"))
        assertEquals("Ali", cast.getString("role"))
        assertEquals("https://images.plex.tv/a.jpg", cast.getString("thumb"))
        val dir = o.getJSONArray("directorPeople").getJSONObject(0)
        assertEquals("9", dir.getString("id"))
        assertEquals("", dir.getString("role"))
        assertEquals("/library/metadata/9/thumb/1", dir.getString("thumb"))
        assertTrue(mapper.personThumb("https://evil.example.com/a.jpg") == JSONObject.NULL)
        assertTrue(mapper.personThumb("http://127.0.0.1:32400/x.jpg") == JSONObject.NULL)
    }

    @Test fun mediaInfoVersionsMarkersChapters() {
        val o = mapper.mapItem(movie)
        val v = o.getJSONArray("versions").getJSONObject(0)
        assertEquals("1080p", v.getString("label"))
        assertEquals("11", v.getString("id"))
        val info = o.getJSONArray("mediaInfo").getJSONObject(0)
        val part = info.getJSONArray("parts").getJSONObject(0)
        assertEquals("Ali G.mkv", part.getString("fileName"))
        assertEquals("English (SRT)", "English (SRT)".takeIf { part.getJSONArray("subtitles").getJSONObject(0).getString("displayTitle") == "English Forced (SRT)" })
        assertTrue(part.getJSONArray("audio").getJSONObject(0).getBoolean("selected"))
        assertTrue(part.getJSONArray("subtitles").getJSONObject(0).getBoolean("forced"))
        assertEquals(23.976, o.getDouble("frameRate"), 0.0)
        assertTrue(o.getJSONObject("markers").isNull("intro"))
        assertEquals(5000000L, o.getJSONObject("markers").getJSONObject("credits").getLong("startMs"))
        val ch = o.getJSONArray("chapters").getJSONObject(0)
        assertEquals("Chapter 1", ch.getString("title"))
        assertEquals(1000L, ch.getLong("endMs"))
    }

    @Test fun resolutionLabels() {
        fun label(media: String) = mapper.mapItem(j("""{"type":"movie","ratingKey":"1","Media":[$media]}""")).getJSONArray("versions").getJSONObject(0).getString("label")
        assertEquals("4K", label("""{"videoResolution":"4k"}"""))
        assertEquals("720p", label("""{"videoResolution":"720"}"""))
        assertEquals("480i", label("""{"videoResolution":"480i"}"""))
        assertEquals("1080p", label("""{"height":1088}"""))
        assertEquals("Version 1", label("""{}"""))
    }

    @Test fun showWatchedFromLeafCounts() {
        val done = mapper.mapItem(j("""{"type":"show","ratingKey":"2","leafCount":10,"viewedLeafCount":10}"""))
        assertTrue(done.getBoolean("watched"))
        val partial = mapper.mapItem(j("""{"type":"show","ratingKey":"2","leafCount":10,"unviewedLeafCount":3}"""))
        assertFalse(partial.getBoolean("watched"))
        assertEquals(7L, partial.getLong("viewedLeafCount"))
    }

    @Test fun resumeHidesWatchedAndMusicHasNoState() {
        val resume = mapper.mapItem(j("""{"type":"movie","ratingKey":"3","viewCount":1,"viewOffset":5000}"""))
        assertFalse(resume.getBoolean("watched"))
        assertEquals(5000L, resume.getLong("viewOffsetMs"))
        val track = mapper.mapItem(j("""{"type":"track","ratingKey":"4","viewCount":3,"viewOffset":99}"""))
        assertFalse(track.getBoolean("watched"))
        assertEquals(0L, track.getLong("viewOffsetMs"))
        assertEquals("square", track.getString("cardAspect"))
    }

    @Test fun typeNormalisationAndExtras() {
        assertEquals("episode", mapper.normalizeItemType(j("""{"type":"4"}""")))
        assertEquals("clip", mapper.normalizeItemType(j("""{"type":"trailer"}""")))
        assertEquals("clip", mapper.normalizeItemType(j("""{"type":"movie","extraType":1}""")))
        assertEquals("movie", mapper.normalizeItemType(j("""{}""")))
        assertEquals("77", mapper.extraRatingKey(j("""{"key":"/library/metadata/77?x=1"}""")))
    }

    @Test fun themeUrlCarriesToken() {
        val t = mapper.mapTheme(j("""{"theme":"/library/metadata/5/theme/9"}"""))
        assertEquals("5", t.getString("themeKey"))
        assertEquals("http://10.0.0.2:32400/library/metadata/5/theme/9?X-Plex-Token=tok", t.getString("themeUrl"))
        assertTrue(PlexItemMapper(null).mapTheme(j("""{"theme":"/library/metadata/5/theme/9"}""")).isNull("themeUrl"))
    }

    @Test fun listDeduplicatesAndSkipsEmptyKeys() {
        val data = j("""{"MediaContainer":{"Metadata":[{"ratingKey":"1","type":"movie"},{"ratingKey":"1","type":"movie"},{"type":"movie"}],"Directory":[{"ratingKey":"2","type":"show"}]}}""")
        assertEquals(2, mapper.mapList(data).length())
    }

    @Test fun subtitleLabels() {
        fun label(s: String) = SubtitleLabel.trackLabel(j(s))
        assertEquals("English (PGS)", label("""{"displayTitle":"English (PGS)","codec":"hdmv_pgs_subtitle"}"""))
        assertEquals("French Forced (SRT)", label("""{"language":"French","codec":"srt","forced":true}"""))
        assertEquals("Subtitle", label("""{}"""))
        assertTrue(SubtitleLabel.isSubtitleStreamRow(j("""{"codecID":"S_HDMV/PGS"}""")))
        assertFalse(SubtitleLabel.isSubtitleStreamRow(j("""{"streamType":2,"codec":"srt"}""")))
    }
}
