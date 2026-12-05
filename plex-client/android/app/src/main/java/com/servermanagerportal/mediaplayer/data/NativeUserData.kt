package com.servermanagerportal.mediaplayer.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * When the exported user data becomes the native copy (Phase 0.4). [NATIVE_ONLY] is false in every build that still
 * has the WebView: it owns the data, and an early import would freeze the native copies while the person keeps
 * changing settings in the web layer. The native-only release flips it, so its first launch imports once.
 *
 * [dryRun] shows what an import would do without writing anything (used to check a real install).
 */
object NativeUserData {
    const val NATIVE_ONLY = false

    /** Where the app reads the user's settings: the native copy in the native-only build, else the copy the WebView exports. */
    fun dataPrefix(nativeOnly: Boolean = NATIVE_ONLY): String =
        if (nativeOnly) UserDataImporter.NATIVE_PREFIX else UserDataManifest.EXPORT_PREFIX

    /** Called on every launch: imports only in a native-only build, and the importer itself does it once. */
    fun onLaunch(store: KeyValueWriter, nativeOnly: Boolean = NATIVE_ONLY): UserDataImporter.Report? =
        if (nativeOnly) UserDataImporter(store).run() else null

    /** Writes land in memory only; reads see the real store underneath. */
    private class Overlay(private val base: KeyValueWriter) : KeyValueWriter {
        val written = linkedMapOf<String, String>()
        override fun get(key: String) = written[key] ?: base.get(key)
        override fun put(key: String, value: String) { written[key] = value }
        override fun remove(key: String) { written.remove(key) }
    }

    fun dryRun(store: KeyValueWriter): UserDataImporter.Report = UserDataImporter(Overlay(store)).run()

    fun toJson(r: UserDataImporter.Report): JSONObject = JSONObject().put("ran", r.ran).put("reason", r.reason)
        .put("imported", JSONArray(r.imported)).put("kept", JSONArray(r.kept))
}
