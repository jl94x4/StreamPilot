package com.servermanagerportal.mediaplayer.data

import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * The native Library's browse state per library (stage 3 of the native Library): the object the page keeps in its session
 * storage (`LibraryBrowseState`: sort, facet filters, switches, media filters), held natively for the life of the process.
 * The page writes it through before it draws; the native pager reads it from here, and a native toolbar changes it with [patch].
 */
object LibraryStates {
    private val states = ConcurrentHashMap<String, JSONObject>()
    private const val KEY_SORTS = "native.librarySorts"
    @Volatile private var prefs: CapacitorPrefs? = null
    @Volatile private var loaded = false
    @Volatile private var remember = true

    /** Open the saved sort orders: "Default sort: where I left it" has to survive the app being closed, not only the next visit. Call before the first [get]. */
    fun attach(context: android.content.Context) {
        val p = CapacitorPrefs(context)
        prefs = p
        // a fixed default sort (Settings > Library) opens every library on it, so nothing is carried over a restart
        remember = NativeSettings(p).player().optString("libraryDefaultSort", "remember").let { it.isEmpty() || it == "remember" }
        if (loaded || !remember) return
        loaded = true
        try {
            val saved = JSONObject(p.get(KEY_SORTS) ?: "{}")
            for (k in saved.keys()) if (!states.containsKey(k)) states[k] = JSONObject().put("sort", saved.optString(k)).put("media", JSONObject())
        } catch (_: Exception) { }
    }

    private fun saveSort(libraryKey: String, sort: String?) {
        val p = prefs ?: return
        if (!remember) return
        try {
            val saved = JSONObject(p.get(KEY_SORTS) ?: "{}")
            if (sort.isNullOrEmpty()) saved.remove(libraryKey) else if (saved.optString(libraryKey) == sort) return else saved.put(libraryKey, sort)
            p.put(KEY_SORTS, saved.toString())
        } catch (_: Exception) { }
    }

    fun get(libraryKey: String): JSONObject? = states[libraryKey]?.let { JSONObject(it.toString()) }

    fun put(libraryKey: String, state: JSONObject) {
        if (libraryKey.isEmpty()) return
        states[libraryKey] = JSONObject(state.toString())
        saveSort(libraryKey, state.optString("sort"))
    }

    /** Merge [changes] into the library's state (a missing one starts empty) and return the result. */
    fun patch(libraryKey: String, changes: JSONObject): JSONObject {
        val next = get(libraryKey) ?: JSONObject()
        for (k in changes.keys()) next.put(k, changes.get(k))
        put(libraryKey, next)
        return next
    }

    fun remove(libraryKey: String) { states.remove(libraryKey) }

    fun clear() = states.clear()
}
