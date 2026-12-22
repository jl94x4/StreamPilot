package com.servermanagerportal.mediaplayer

import android.app.Activity
import android.view.ViewGroup
import com.servermanagerportal.mediaplayer.data.AppPrefs
import com.servermanagerportal.mediaplayer.data.HomeLibraries
import com.servermanagerportal.mediaplayer.data.Js
import com.servermanagerportal.mediaplayer.data.MirroredPlexState
import com.servermanagerportal.mediaplayer.data.NativeSettings
import com.servermanagerportal.mediaplayer.data.NativeUserData
import com.servermanagerportal.mediaplayer.data.SettingsSave
import com.servermanagerportal.mediaplayer.data.Strings
import org.json.JSONArray
import org.json.JSONObject

/**
 * The side menu's "More": the official Plex app's All Libraries panel beside the open menu (TV). Hearts choose what the menu and
 * Home show ([HomeLibraries]), Reorder moves a library within its server (`libraryNavOrder`); both are saved at once.
 */
object NativeLibraries {
    private var view: NativeLibrariesView? = null

    fun open(activity: Activity) {
        if (view != null) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val v = NativeLibrariesView(activity, Model(activity)) { close() }
        view = v
        content.addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        v.requestFocus()
    }

    /** The Back gesture (newer Android never sends Back to the view as a key). False when the panel is not up. */
    @JvmStatic
    fun backIfOpen(): Boolean { val v = view ?: return false; v.back(); return true }

    /** Gone, the remote back on the menu's "More". */
    fun close() {
        val v = view ?: return
        view = null
        (v.parent as? ViewGroup)?.removeView(v)
        NativeChrome.backToMore()
    }

    /** Gone without touching the menu: a library is opening, or the menu itself is closing. */
    fun dismiss() {
        val v = view ?: return
        view = null
        (v.parent as? ViewGroup)?.removeView(v)
    }

    class Row(val lib: NativeChrome.Lib, val favourite: Boolean)
    class Group(val serverId: String, val name: String, val owner: String, val local: Boolean?, val picture: String, val rows: List<Row>)

    class Model(private val activity: Activity) {
        private val context = activity.applicationContext
        private val prefs = AppPrefs(context)
        private val strings = Strings.forLocale(context, prefs.get(NativeUserData.dataPrefix() + "discoverUiLocale") ?: "en")

        fun t(key: String): String = strings.t("mediaPlayerPage.$key")

        private fun player() = NativeSettings(prefs).player()

        fun groups(): List<Group> {
            val picks = HomeLibraries.normalizePicks(player().optJSONObject("homeLibraries"))
            val servers = MirroredPlexState(prefs).allServers()
            return NativeChrome.savedOrderLibs().groupBy { it.serverId }.map { (id, libs) ->
                val server = servers.firstOrNull { it.id == id } ?: servers.singleOrNull()
                Group(
                    id, libs.first().serverName.takeIf { it.isNotEmpty() && it != "null" } ?: server?.name ?: t("manageLibrariesServer"),
                    ServerCopies.ownerName(context, id.ifEmpty { server?.id.orEmpty() }), server?.local,
                    ServerCopies.avatar(context, id.ifEmpty { server?.id.orEmpty() }),
                    libs.map { Row(it, HomeLibraries.shown(picks, it.serverId, it.key)) },
                )
            }
        }

        private fun save(change: (JSONObject) -> Unit) {
            try {
                val settings = player()
                change(settings)
                val next = SettingsSave(prefs, NativeUserData.dataPrefix()).saveNow(settings)
                NativeSettingsScreen.savedElsewhere(next, "libraryNavOrder", "homeLibraries")
                NativeChrome.refresh()
            } catch (e: Exception) { SpLog.swallowed(e) }
        }

        fun toggle(row: Row) = save { s ->
            val key = HomeLibraries.homeLibraryKey(row.lib.serverId, row.lib.key)
            if (key.isNotEmpty()) {
                val next = JSONObject(s.optJSONObject("homeLibraries")?.toString() ?: "{}")
                s.put("homeLibraries", next.put(key, !row.favourite))
                NativeChrome.homeNeedsReload()
            }
        }

        /** Swap a library with its neighbour on the same server. False at either end. */
        fun move(lib: NativeChrome.Lib, delta: Int): Boolean {
            val order = NativeChrome.savedOrderLibs()
            val group = order.filter { it.serverId == lib.serverId }
            val at = group.indexOfFirst { it.key == lib.key }
            val other = group.getOrNull(at + delta) ?: return false
            val a = order.indexOfFirst { it.serverId == lib.serverId && it.key == lib.key }
            val b = order.indexOfFirst { it.serverId == other.serverId && it.key == other.key }
            if (a < 0 || b < 0) return false
            val keys = order.map { it.key }.toMutableList()
            keys[a] = other.key; keys[b] = lib.key
            save { it.put("libraryNavOrder", JSONArray(keys)) }
            NativeChrome.homeNeedsReload() // Home's rows follow this order too
            return true
        }

        fun openLibrary(lib: NativeChrome.Lib) { dismiss(); NativeChrome.openLibrary(activity, lib) }

        fun manageServers() { dismiss(); NativeChrome.openScreen("Settings") { NativeSettingsScreen.open(activity, NativeChrome.libraries(), "account") } }

        /** Scan library files / Refresh all metadata, as the library page's own options do. */
        fun scan(lib: NativeChrome.Lib, refresh: Boolean) {
            Thread {
                val message = try {
                    NativeItemExtras.routes(context).handle("/api/media-player/library/" + java.net.URLEncoder.encode(lib.key, "UTF-8") + "/scan", "POST", "", JSONObject().put("refresh", refresh), setOf("all"))
                    t(if (refresh) "libraryRefreshStarted" else "libraryScanStarted").replace("{name}", lib.title)
                } catch (e: Exception) {
                    android.util.Log.w("NativeLibraries", "scan failed: ${SpLog.msg(e)}")
                    t("libraryScanFailed")
                }
                activity.runOnUiThread { AppToast.show(activity, message, false) }
            }.start()
        }
    }
}
