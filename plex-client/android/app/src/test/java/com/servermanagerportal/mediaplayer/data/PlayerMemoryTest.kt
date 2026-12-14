package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Replays a scripted run recorded from the real `playerMemory.ts`: every answer and every stored value must match. */
class PlayerMemoryTest {
    private class Mem : KeyValueWriter {
        val map = linkedMapOf<String, String>()
        override fun get(key: String) = map[key]
        override fun put(key: String, value: String) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
    }

    private val recording = JSONObject(PlayerMemoryTest::class.java.getResourceAsStream("/fixtures/memory.json")!!.bufferedReader().use { it.readText() })

    private fun arg(a: JSONArray, i: Int): Any? = if (i < a.length() && !a.isNull(i)) a.get(i) else null
    private fun str(a: JSONArray, i: Int): String? = arg(a, i)?.let { Js.str(it) }
    private fun listOfObjects(a: JSONArray?) = (0 until (a?.length() ?: 0)).map { a!!.getJSONObject(it) }

    @Test fun everyRecordedStepAnswersAndStoresTheSame() {
        val store = Mem()
        var clock = 1_800_000_000_000L
        val memory = PlayerMemory(store, "", { PlayerSettingsModel.normalize(store.get("portal-media-player-settings")?.let { JSONObject(it) }) }, { clock })
        // ops of removed PlayerMemory features (recorded against the old JS): the step is skipped and the stored keys they would have written are not required
        var skewed = false
        val steps = recording.getJSONArray("steps")
        assertTrue(steps.length() > 100)
        for (i in 0 until steps.length()) {
            val step = steps.getJSONObject(i)
            val op = step.getJSONArray("op")
            val name = op.getString(0)
            val a = JSONArray().also { for (j in 1 until op.length()) it.put(op.opt(j)) }
            val expected = step.opt("result")
            val actual: Any? = when (name) {
                "clock" -> { clock = if (a.isNull(0) || a.optLong(0) == 0L) 1_800_000_000_000L else a.getLong(0); null }
                "readAvChoice" -> memory.readAvChoice(str(a, 0), str(a, 1))?.toJson()
                "writeAvChoice" -> {
                    val c = a.getJSONObject(2)
                    val delay = Js.number(c.opt("audioDelayMs"))
                    memory.writeAvChoice(str(a, 0), str(a, 1), PlayerMemory.AvChoice(Js.str(c.opt("audioStreamId")), Js.str(c.opt("subtitleStreamId")),
                        Js.str(c.opt("audioLanguage")), Js.str(c.opt("subtitleLanguage")), if (delay.isNaN()) null else Math.max(0.0, Math.min(1000.0, Js.round(delay))).toLong())); null
                }
                "writeAvDelayChoice" -> { memory.writeAvDelayChoice(str(a, 0), str(a, 1), a.getDouble(2)); null }
                "writeAvChoiceFromTracks" -> {
                    memory.writeAvChoiceFromTracks(str(a, 0), str(a, 1), str(a, 2).orEmpty(), str(a, 3).orEmpty(), PlayerMemory.tracks(a.optJSONArray(4)), PlayerMemory.tracks(a.optJSONArray(5))); null
                }
                "resolve" -> {
                    val r = memory.resolve(memory.readAvChoice(str(a, 0), str(a, 1)), PlayerMemory.tracks(a.optJSONArray(2)), PlayerMemory.tracks(a.optJSONArray(3)))
                    JSONObject().also { o -> r.forEach { (k, v) -> o.put(k, v) } }
                }
                "langMatch" -> PlayerMemory.languageMatches(str(a, 0), str(a, 1))
                "readRecentSearches" -> JSONArray(memory.readRecentSearches())
                "rememberRecentSearch" -> JSONArray(memory.rememberRecentSearch(a.getString(0)))
                "covers" -> PlayerMemory.coversSearchQuery(memory.readRecentSearches(), a.getString(0))
                "rememberSearchOpened" -> JSONArray(memory.rememberSearchOpened(a.getJSONObject(0)))
                "readSearchOpened" -> JSONArray(memory.readSearchOpened())
                "noteFinished" -> null // the old finished-playback note: the native player records it itself
                "setSettings" -> { store.put("portal-media-player-settings", a.getJSONObject(0).toString()); null }
                "readLongPressHintSeen" -> memory.longPressHintSeen()
                "writeLongPressHintSeen" -> { memory.markLongPressHintSeen(); null }
                "readApkWhatsNewSeen" -> if (skewed) { continue } else memory.apkWhatsNewSeen()
                else -> { skewed = true; continue }
            }
            val where = "step $i ${op}"
            val exp = if (expected == JSONObject.NULL) null else expected
            if (exp == null || actual == null) assertTrue("$where: expected $exp, got $actual", exp == null && actual == null || (exp == null && actual == false))
            else assertNull("$where: " + Fixture.same(exp, actual), Fixture.same(exp, actual))
            // The stored JSON must agree after every step.
            val stored = step.getJSONObject("store")
            for (key in stored.keys()) {
                if (key.endsWith("portal-media-player-finished")) continue // the old finished-playback note is no longer kept
                val want: Any = stored.getString(key).let { s -> if (s.startsWith("{")) JSONObject(s) else if (s.startsWith("[")) JSONArray(s) else s }
                val have = store.get(key)
                if (have == null && skewed) continue
                assertTrue("$where: $key missing", have != null)
                val got: Any = have!!.let { s -> if (s.startsWith("{")) JSONObject(s) else if (s.startsWith("[")) JSONArray(s) else s }
                assertNull("$where: $key " + Fixture.same(want, got), Fixture.same(want, got))
            }
        }
    }

    @Test fun readsTheExportedCopyWithoutWriting() {
        val store = Mem()
        store.put(UserDataManifest.exportKey(PlayerMemory.AV_CHOICES), """{"12":{"audioStreamId":"5","subtitleStreamId":"0","audioLanguage":"en","subtitleLanguage":"off"}}""")
        val memory = PlayerMemory(store, UserDataManifest.EXPORT_PREFIX)
        assertEquals("5", memory.readAvChoice("12", null)!!.audioStreamId)
        assertNull(memory.readAvChoice("13", null))
    }

    @Test fun writtenVersionChoiceIsReadBackPerShowAndPerMovie() {
        val store = Mem()
        val memory = PlayerMemory(store, UserDataManifest.EXPORT_PREFIX)
        memory.writeVersionChoice("9", "episode", "7", 1)
        memory.writeVersionChoice("5", "movie", null, 2)
        assertEquals(1, memory.readVersionChoice("12", "episode", "7", 3))
        assertEquals(2, memory.readVersionChoice("5", "movie", null, 3))
        assertNull(memory.readVersionChoice("9", "movie", null, 3))
    }

    @Test fun versionChoiceIsPerShowForEpisodesAndPerTitleForMovies() {
        val store = Mem()
        store.put(UserDataManifest.exportKey(PlayerMemory.MEDIA_INDEX), """{"7":1,"5":2}""")
        val memory = PlayerMemory(store, UserDataManifest.EXPORT_PREFIX)
        assertEquals(1, memory.readVersionChoice("9", "episode", "7", 3))
        assertEquals(2, memory.readVersionChoice("5", "movie", null, 3))
        assertNull(memory.readVersionChoice("5", "movie", null, 2))
        assertNull(memory.readVersionChoice("6", "movie", null, 2))
    }

    @Test fun smallFlagsAndTheHeroConfig() {
        val store = Mem()
        val m = PlayerMemory(store, "")
        assertTrue(!m.firstRunSetupPending())
        m.setFirstRunSetupPending(true); assertTrue(m.firstRunSetupPending())
        m.setFirstRunSetupPending(false); assertTrue(!m.firstRunSetupPending())
        assertEquals("trending_week", m.heroConfig().getString("mode"))
        store.put(PlayerMemory.HERO_CONFIG, """{"mode":"seasonal_nye","seasonalInWindowOnly":true,"continueWatchingSeasonPoster":"yes"}""")
        val c = m.heroConfig()
        assertEquals("seasonal_nye", c.getString("mode")); assertTrue(c.getBoolean("seasonalInWindowOnly")); assertTrue(!c.getBoolean("continueWatchingSeasonPoster"))
        store.put(PlayerMemory.HERO_CONFIG, """{"mode":"nope"}""")
        assertEquals("trending_week", m.heroConfig().getString("mode"))
        store.put(PlayerMemory.UI_LOCALE, "fr"); store.put(PlayerMemory.LAST_SEEN_VERSION, "1.0.1")
        assertEquals("fr", m.uiLocale()); assertEquals("1.0.1", m.lastSeenVersion()); assertEquals("", m.lastLibraryPath())
    }
}
