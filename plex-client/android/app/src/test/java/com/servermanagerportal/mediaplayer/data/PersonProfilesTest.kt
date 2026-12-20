package com.servermanagerportal.mediaplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The whole person page (library items plus the Discover / Wikipedia profile) replayed from recordings of the JS client. */
class PersonProfilesTest {
    private fun query(route: String) = route.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
        .associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }

    private fun page(name: String) {
        val f = Fixture(name)
        val profiles = PersonProfiles(f.transport, { "fixture" }, { "TOKEN" })
        val actual = LibraryPages(PlexClient(f.state, f.transport), f.state, profileFor = profiles::discoverPerson)
            .person(java.net.URLDecoder.decode(f.route.substringBefore('?').substringAfterLast('/'), "UTF-8"), query(f.route))
        // the signature picture is new in the native page: the recordings of the JS client do not have it
        actual.optJSONObject("profile")?.remove("signature")
        assertNull("$name differs from the JS client", Fixture.same(actual, f.expected))
    }

    @Test fun anActorWithAWikipediaPage() = page("person_known")
    @Test fun anActorFoundByName() = page("person_second")
    @Test fun someoneOnlyKnownByIdGetsTheirNameFromPlex() = page("person_noname")
    @Test fun anObscureNameGetsNoProfile() = page("person_obscure")
    @Test fun anUnknownPersonIsEmpty() = page("person_none")

    @Test fun signatureUrlPointsAtCommonsAndRefusesOddNames() {
        val p = PersonProfiles({ _, _, _ -> null }, { "c" }, { "" })
        assertEquals("https://commons.wikimedia.org/wiki/Special:FilePath/Tom%20Cruise%20signature.svg?width=700", p.signatureUrl("Tom_Cruise_signature.svg"))
        assertNull(p.signatureUrl(null))
        assertNull(p.signatureUrl("  "))
        assertNull(p.signatureUrl("a/b.png"))
        assertNull(p.signatureUrl("a?b.png"))
    }

    @Test fun wikiTextDropsMarkupAndDecodesEntities() {
        val p = PersonProfiles({ _, _, _ -> null }, { "c" }, { "" })
        assertEquals("A \"b\" & c's d", p.wikiText("<p>A &quot;b&quot; &amp; c&#39;s <script>x()</script>d</p>"))
    }

    @Test fun aLongBiographyIsCutAtASentence() {
        val p = PersonProfiles({ _, _, _ -> null }, { "c" }, { "" })
        val text = "Sentence number one is here. ".repeat(120)
        val cut = p.trimBiography(text)
        assertEquals(true, cut.length <= 2800 && cut.endsWith("."))
        assertEquals("short", p.trimBiography("  short "))
    }

    @Test fun noNetworkMeansNoProfile() {
        val p = PersonProfiles({ _, _, _ -> throw PlexHttpException(0, "down") }, { "c" }, { "T" })
        assertNull(p.discoverPerson("Someone Real"))
        assertNull(p.wikipediaPerson("1234"))
    }

    @Test fun aDiscoverMatchWinsAndWikipediaFillsTheGaps() {
        val discover = """{"MediaContainer":{"SearchResult":[{"Metadata":[{"title":"Jane Roe","summary":"Short bio.","originallyAvailableAt":"1980-02-03","Guid":[{"id":"tmdb://person/77"}]}]}]}}"""
        val wd = """{"search":[{"id":"Q5","label":"Jane Roe","description":"American actress"}]}"""
        val entity = """{"entities":{"Q5":{"labels":{"en":{"value":"Jane Roe"}},"claims":{"P569":[{"mainsnak":{"datavalue":{"value":{"time":"+1980-02-03T00:00:00Z"}}}}]}}}}"""
        val transport = PlexTransport { url, _, _ ->
            when {
                "discover.provider.plex.tv" in url -> discover
                "wbsearchentities" in url -> wd
                "props=claims" in url -> entity
                "props=sitelinks" in url -> """{"entities":{"Q5":{"sitelinks":{"enwiki":{"title":"Jane Roe"}}}}}"""
                "en.wikipedia.org" in url -> """{"query":{"pages":{"1":{"title":"Jane Roe","extract":"${"Jane Roe is an American actress known for many television roles. ".repeat(4)}","pageprops":{"wikibase_item":"Q5"}}}}}"""
                else -> throw PlexHttpException(404, "no")
            }
        }
        val r = PersonProfiles(transport, { "c" }, { "T" }).discoverPerson("Jane Roe")!!
        assertEquals("Jane Roe", r.getString("name"))
        org.junit.Assert.assertTrue(r.getString("biography").length > "Short bio.".length)
        assertEquals("1980-02-03", r.getString("birthday"))
        assertEquals("Acting", r.getString("knownForDepartment"))
        assertEquals(77, r.getInt("tmdbId"))
    }
}
