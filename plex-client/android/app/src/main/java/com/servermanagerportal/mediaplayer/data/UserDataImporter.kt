package com.servermanagerportal.mediaplayer.data

/**
 * The import half of Phase 0.4: the user's choices the last WebView release exported (`smp.export.v1.<key>`,
 * see `userDataExport.ts`) become the native copies (`smp.native.v1.<key>`), once. After that the native side owns them and
 * the export keys are left alone as a fallback for one more release.
 *
 * Never overwrites a native value (a setting the person already changed natively wins), and does nothing until the
 * exporter has finished a pass, so an early launch cannot mark a half-exported set as imported.
 */
class UserDataImporter(private val store: KeyValueWriter) {
    companion object {
        const val NATIVE_PREFIX = "smp.native.v1."
        const val IMPORTED_KEY = "smp.native.v1.imported"
        fun nativeKey(key: String) = NATIVE_PREFIX + key
    }

    class Report(val ran: Boolean, val reason: String, val imported: List<String>, val kept: List<String>)

    fun alreadyImported() = !store.get(IMPORTED_KEY).isNullOrEmpty()

    fun run(now: () -> Long = { System.currentTimeMillis() }): Report {
        if (alreadyImported()) return Report(false, "already imported", emptyList(), emptyList())
        if (store.get(UserDataManifest.EXPORT_DONE_KEY).isNullOrEmpty()) return Report(false, "nothing exported yet", emptyList(), emptyList())
        val imported = ArrayList<String>()
        val kept = ArrayList<String>()
        for (key in UserDataManifest.MIGRATE) {
            val exported = store.get(UserDataManifest.exportKey(key)) ?: continue
            if (!store.get(nativeKey(key)).isNullOrEmpty()) { kept.add(key); continue }
            store.put(nativeKey(key), exported)
            imported.add(key)
        }
        store.put(IMPORTED_KEY, now().toString())
        return Report(true, "imported", imported, kept)
    }
}
