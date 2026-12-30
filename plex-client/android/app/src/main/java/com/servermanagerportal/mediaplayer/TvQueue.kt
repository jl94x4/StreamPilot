package com.servermanagerportal.mediaplayer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** "Play next on TV": titles lined up from the paired phone. They play in order, each when the one before it ends. Held in memory: a restart clears it. */
object TvQueue {
    private class Item(val key: String, val serverId: String?, val title: String)
    private val items = ArrayList<Item>()

    @Synchronized fun add(key: String, serverId: String?, title: String) { if (key.isNotEmpty() && key.all { it.isDigit() } && items.size < 30) items.add(Item(key, serverId, title)) }
    @Synchronized fun clear() = items.clear()
    @Synchronized @JvmStatic fun hasNext() = items.isNotEmpty()
    @Synchronized fun json(): JSONArray = JSONArray().also { a -> items.forEach { a.put(JSONObject().put("key", it.key).put("title", it.title)) } }

    /** The player has ended and closed: the next lined-up title starts once the screen is back. */
    @JvmStatic fun playNextSoon(c: Context) {
        val next = synchronized(this) { if (items.isEmpty()) null else items.removeAt(0) } ?: return
        Thread {
            try { Thread.sleep(1400); NativeNavigator.playFromRemote(c, next.key, next.serverId) } catch (e: Exception) { android.util.Log.w("TvQueue", "next failed: ${e.message}") }
        }.start()
    }
}
