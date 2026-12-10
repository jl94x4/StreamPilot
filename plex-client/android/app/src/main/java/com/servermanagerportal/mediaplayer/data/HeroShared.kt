package com.servermanagerportal.mediaplayer.data

import android.content.Context

/**
 * What earlier Home and library-home loads learned (hero collection labels, random order, cover art), one copy for the
 * process so the Home route and the library Recommended route share it. Persisted in SharedPreferences `smp_hero_rows`
 * (the JS kept the same maps in localStorage).
 */
object HeroShared {
    val cache = HeroRowCache()
    val covers = HeroCoverStore()
    @Volatile private var restored = false
    @Volatile private var saved = -1

    fun restoreOnce(context: Context) {
        synchronized(cache) {
            if (restored) return
            cache.restore(context.getSharedPreferences("smp_hero_rows", Context.MODE_PRIVATE).getString("rows", null))
            restored = true
        }
    }

    fun saveIfLearned(context: Context) {
        val learned = cache.hero.size
        if (learned == saved) return
        saved = learned
        context.getSharedPreferences("smp_hero_rows", Context.MODE_PRIVATE).edit().putString("rows", cache.toJson()).apply()
    }
}
