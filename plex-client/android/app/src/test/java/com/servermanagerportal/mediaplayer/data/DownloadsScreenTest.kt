package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadsScreenTest {
    private val strings = mapOf("navDownloads" to "Downloads", "downloadsEmpty" to "No downloads yet", "downloadsEmptyHint" to "Open a title", "downloadProgress" to "{percent}% downloaded", "downloadRemove" to "Remove")

    private fun ep(id: String, show: String, season: Int, n: Int, status: String = "complete", bytes: Long = 1_048_576) = JSONObject()
        .put("id", id).put("ratingKey", id).put("title", "$show $n").put("type", "episode").put("status", status).put("bytes", bytes)
        .put("meta", JSONObject().put("showTitle", show).put("showRatingKey", show).put("seasonIndex", season).put("episodeIndex", n).put("episodeTitle", "Ep $n"))

    private fun movie(id: String, title: String) = JSONObject().put("id", id).put("ratingKey", id).put("title", title).put("type", "movie").put("status", "complete")

    private fun keys(node: Any?, out: MutableList<String> = ArrayList()): List<String> {
        when (node) {
            is JSONObject -> { node.optString("key").takeIf { it.isNotEmpty() }?.let { out.add(it) }; node.keys().forEach { keys(node.opt(it), out) } }
            is JSONArray -> for (i in 0 until node.length()) keys(node.opt(i), out)
        }
        return out
    }

    @Test fun emptyShowsTheEmptyWords() {
        val p = DownloadsScreen().page(emptyList(), strings, JSONObject().put("phone", true).put("vw", 224))
        assertTrue(p.toString().contains("No downloads yet"))
        assertEquals(listOf("dl-back"), keys(p))
    }

    @Test fun showsGroupBySeriesAndOpenToSeasons() {
        val rows = listOf(ep("1", "Alpha", 1, 1), ep("2", "Alpha", 1, 2), ep("3", "Alpha", 2, 1), movie("m", "Film"))
        val home = DownloadsScreen().page(rows, strings, JSONObject().put("vw", 224))
        val k = keys(home)
        assertTrue(k.containsAll(listOf("open~Alpha", "removeshow~Alpha", "tab~tv", "tab~movies")))
        val open = DownloadsScreen().page(rows, strings, JSONObject().put("vw", 224).put("openShow", "Alpha").put("openSeason", 2))
        val ok = keys(open)
        assertTrue(ok.containsAll(listOf("season~1", "season~2", "removeall", "removeseason~2", "play~3", "remove~3")))
        assertTrue("season 1 rows are not shown on season 2", !ok.contains("play~1"))
    }

    @Test fun runningAndFailedRowsGetProgressAndRetry() {
        val rows = listOf(ep("a", "Alpha", 1, 1, "downloading", 500).put("totalBytes", 1000), ep("b", "Alpha", 1, 2, "error"))
        val p = DownloadsScreen().page(rows, strings, JSONObject().put("vw", 224).put("openShow", "Alpha")).toString()
        assertTrue(p.contains("50% downloaded"))
        assertTrue(p.contains("retry~b"))
        assertTrue(!p.contains("play~a"))
    }

    @Test fun formatsBytes() {
        val d = DownloadsScreen()
        assertEquals("", d.formatBytes(0.0))
        assertEquals("512 B", d.formatBytes(512.0))
        assertEquals("5 MB", d.formatBytes(5.0 * 1024 * 1024))
        assertEquals("1.50 GB", d.formatBytes(1.5 * 1024 * 1024 * 1024))
    }
}
