package com.servermanagerportal.mediaplayer

import android.content.Context
import java.io.File

/**
 * Deletes what the WebView app left on a device that upgraded from it: the WebView's own data (cookies, old
 * localStorage, crash reports, GPU texture cache), its preference files, and the web client's image cache
 * (`cache/plex-images`, hundreds of MB on a used install). Nothing in the native app reads any of it (the settings
 * were imported from the `CapacitorStorage` export on the first native start, see NativeUserData).
 *
 * Runs once per start, in the background, well after Home is up; each item is skipped when it is not there, so after
 * the first run it only costs a few file checks.
 */
object WebViewLeftovers {
    private val dirs = listOf("app_webview", "app_textures")
    private val cacheDirs = listOf("WebView", "Crash Reports", "plex-images", "org.chromium.android_webview")
    private val prefs = listOf("WebViewChromiumPrefs", "CapWebViewSettings", "AwOriginVisitLoggerPrefs")

    fun clearLater(context: Context) {
        val app = context.applicationContext
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            Thread({ clear(app) }, "webview-leftovers").apply { priority = Thread.MIN_PRIORITY }.start()
        }, 20_000)
    }

    fun clear(context: Context) {
        try {
            var freed = 0L
            val data = context.applicationInfo.dataDir?.let(::File)
            for (name in dirs) data?.let { freed += remove(File(it, name)) }
            for (name in cacheDirs) freed += remove(File(context.cacheDir, name))
            for (name in prefs) {
                val f = File(data, "shared_prefs/$name.xml")
                if (f.exists()) { context.deleteSharedPreferences(name); freed += 1 }
            }
            if (freed > 0) android.util.Log.i("WebViewLeftovers", "removed old WebView files: ${freed / 1024} KB")
        } catch (e: Exception) {
            android.util.Log.w("WebViewLeftovers", "clean-up failed: ${SpLog.msg(e)}")
        }
    }

    private fun remove(f: File): Long {
        if (!f.exists()) return 0
        val size = f.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
        f.deleteRecursively()
        return size
    }
}
