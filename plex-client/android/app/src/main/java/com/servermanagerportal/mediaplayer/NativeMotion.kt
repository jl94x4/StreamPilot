package com.servermanagerportal.mediaplayer

/** Settings > Appearance > Reduce motion: the native screens' fades, slides and intros run with no duration while it is on. */
object NativeMotion {
    @Volatile @JvmField var reduce = false
    /** Settings > Appearance > Plain ratings: IMDb / TMDB / TVDB scores as plain text, no coloured box. */
    @Volatile @JvmField var flatRatings = false
    /** Settings > Title pages > Cinematic intro. */
    @Volatile @JvmField var cinematic = false
    @JvmStatic fun dur(ms: Int): Int = if (reduce) 0 else ms
    @JvmStatic fun dur(ms: Long): Long = if (reduce) 0L else ms
}
