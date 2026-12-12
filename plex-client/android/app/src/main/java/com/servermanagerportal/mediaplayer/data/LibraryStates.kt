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

    fun get(libraryKey: String): JSONObject? = states[libraryKey]?.let { JSONObject(it.toString()) }

    fun put(libraryKey: String, state: JSONObject) {
        if (libraryKey.isNotEmpty()) states[libraryKey] = JSONObject(state.toString())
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
