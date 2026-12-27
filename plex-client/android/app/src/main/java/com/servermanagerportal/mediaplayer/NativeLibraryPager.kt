package com.servermanagerportal.mediaplayer

import android.content.Context
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HttpUrlTransport
import com.servermanagerportal.mediaplayer.data.LibraryBrowse
import com.servermanagerportal.mediaplayer.data.LibraryQueryState
import com.servermanagerportal.mediaplayer.data.LibraryScreen
import com.servermanagerportal.mediaplayer.data.LibraryStates
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.PlexClient
import org.json.JSONObject

/**
 * The native Browse grid's own paging (stage 2 of the native Library): the next or previous window of a library as native
 * cards, straight from the Kotlin Plex client without going through the web page. Called from the grid's background thread.
 */
object NativeLibraryPager {
    /** `queryJson` is the library's browse state (sort, filters, switches, media) the page sent; [start] / [size] name the window. Returns the [LibraryScreen.page] JSON, or null on a failure. */
    @JvmStatic
    fun fetch(context: Context, libraryKey: String, queryJson: String, stringsJson: String, start: Int, size: Int, letter: String = ""): String? = try {
        val state = MirroredPlexState(AppPrefs(context))
        val browse = LibraryBrowse(PlexClient(state, HttpUrlTransport()), state)
        val strings = JSONObject(stringsJson.ifEmpty { "{}" })
        val one = strings.optString("playOne", "{count} play")
        val many = strings.optString("playMany", "{count} plays")
        val screen = LibraryScreen(browse::browse, NativeSettings(AppPrefs(context))::player,
            playCount = { n -> (if (n == 1) one else many).replace("{count}", n.toString()) }, tvCaptions = true)
        // The library's browse state is the native one (LibraryStates, written through by the page before each draw); the query is built here.
        val query = HashMap(LibraryQueryState.query(LibraryStates.get(libraryKey) ?: JSONObject(queryJson.ifEmpty { "{}" })))
        query["start"] = start.toString()
        query["size"] = size.toString()
        query.remove("letter") // a letter jump is the first window only; paging continues from where it landed
        if (letter.isNotEmpty()) query["letter"] = letter
        screen.page(libraryKey, query).toString()
    } catch (_: Exception) {
        null
    }
}
