package com.servermanagerportal.mediaplayer.data

/**
 * Hands a finished Save to the stores native code reads while the WebView still exists. [SettingsSave] works out what Save
 * writes (`writes`: each page `localStorage` key to its new text, null to remove). The page applies the same writes to its own
 * `localStorage`; this puts them where Kotlin reads them: the player settings, the direct store and the hero config under
 * [dataPrefix] (the exporter's copy until `NativeUserData.NATIVE_ONLY` flips, then the native one), and the portal and Watch
 * Together relay addresses under their own names in Capacitor Preferences (the auth keys, read in place, no prefix).
 * So a Save no longer has to wait for the exporter (1.5 s) before a native screen sees it.
 * The native copy (`smp.native.v1.*`) is deliberately not written before the flip: the importer fills it from the export copy once,
 * and a half-written native copy would be kept over newer exported choices (hearts are still saved by the page).
 */
object SettingsCommit {
    private val AUTH = setOf(SettingsSave.KEY_PORTAL, SettingsSave.KEY_RELAY)
    private val DATA = setOf(NativeSettings.PLAYER_KEY, NativeSettings.DIRECT_KEY, PlayerMemory.HERO_CONFIG)

    /** Writes [writes] into [store]; returns the keys written (as stored). Keys that are neither settings nor addresses are ignored. */
    fun apply(store: KeyValueWriter, writes: Map<String, String?>, dataPrefix: String = NativeUserData.dataPrefix()): List<String> {
        val done = ArrayList<String>()
        for ((key, value) in writes) {
            val target = when (key) {
                in AUTH -> key
                in DATA -> dataPrefix + key
                else -> continue
            }
            if (value == null) store.remove(target) else store.put(target, value)
            done.add(target)
        }
        return done
    }
}
