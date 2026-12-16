package com.servermanagerportal.mediaplayer

/**
 * Settings > Appearance > Theme: the colours the native screens draw with in place of fixed values. Only "default" exists
 * so far, holding exactly the colours the screens used before, so nothing looks different until another theme is added.
 * Screens read these fields when they bind or draw; [NativeAppearance] applies the saved theme at boot and after every save.
 * Plain bit maths only (no android.graphics.Color), so the data layer's JVM tests can read it too.
 */
object NativeTheme {
    class Palette(
        /** The TV pages' base colour under the artwork fade (Home, Live TV, the copy's shadow). */
        val surface: Int,
        /** The plain page behind native screens (phone pages, the TV window before the first draw). */
        val page: Int,
        /** The phone window before the first draw. */
        val phoneWindow: Int,
        /** Progress bars, watched ticks, "Did you know?" labels: never the user's accent. */
        val gold: Int,
        /** The accent a screen starts with before the user's accent reaches it. */
        val accent: Int,
    )

    private val palettes = mapOf(
        "default" to Palette(surface = 0xFF060A10.toInt(), page = 0xFF07080C.toInt(), phoneWindow = 0xFF242830.toInt(),
            gold = 0xFFF7C600.toInt(), accent = 0xFFF7C600.toInt()),
    )
    val keys: List<String> get() = palettes.keys.toList()

    @Volatile @JvmField var key = "default"
    @Volatile @JvmField var surface = palettes.getValue("default").surface
    @Volatile @JvmField var page = palettes.getValue("default").page
    @Volatile @JvmField var phoneWindow = palettes.getValue("default").phoneWindow
    @Volatile @JvmField var gold = palettes.getValue("default").gold
    @Volatile @JvmField var accent = palettes.getValue("default").accent

    /** Switch to the theme [name] (an unknown one is Default); true when it changed. */
    @JvmStatic fun apply(name: String?): Boolean {
        val next = if (name != null && name in palettes) name else "default"
        if (next == key) return false
        val p = palettes.getValue(next)
        surface = p.surface; page = p.page; phoneWindow = p.phoneWindow; gold = p.gold; accent = p.accent
        key = next
        return true
    }

    /** [c] with its alpha replaced by [a] (0-255). */
    @JvmStatic fun alpha(a: Int, c: Int): Int = (a.coerceIn(0, 255) shl 24) or (c and 0xFFFFFF)

    @JvmStatic fun rgbOf(c: Int): Triple<Int, Int, Int> = Triple((c shr 16) and 255, (c shr 8) and 255, c and 255)

    /** "rgb(r, g, b)", the form the phone payloads carry. */
    @JvmStatic fun css(c: Int): String = rgbOf(c).let { (r, g, b) -> "rgb($r, $g, $b)" }

    /** "rgba(r, g, b, [a])" with [a] written as given (the payloads keep "1.000"). */
    @JvmStatic fun cssA(c: Int, a: String): String = rgbOf(c).let { (r, g, b) -> "rgba($r, $g, $b, $a)" }
}
