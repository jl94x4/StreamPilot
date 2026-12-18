package com.servermanagerportal.mediaplayer

/**
 * Settings > Appearance > Theme. A theme decorates the normal look and never recolours its controls (buttons, progress bars
 * and highlights stay white / gold whatever the theme; a theme may swap the artwork fade for its own colours): "christmas" adds snow on Home, tinsel along the top of Home's posters
 * and fairy lights on the side menu and the context menus ([ChristmasDecor]); "newyear" swaps those for gold / silver tinsel and
 * gold / white lights, and fills the sky behind Home and the title pages with fireworks (some bursting into the year), falling
 * confetti and a HAPPY NEW YEAR bunting ([NativeFireworksView]). The colours below are the ones every screen
 * draws with, kept in one place; every theme so far uses Default's.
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
        /** Snow falls on Home ([NativeSnowView]). */
        val snow: Boolean = false,
        /** Tinsel along the top of Home's posters. */
        val tinsel: Boolean = false,
        /** Fairy lights on the side menu and the context menus. */
        val lights: Boolean = false,
        /** The artwork fade (Home and title pages) in these instead of the picture's colour: warm pictures, cool ones (0 = off). */
        val fadeWarm: Int = 0,
        val fadeCool: Int = 0,
        /** Fireworks, confetti and the year's bunting behind Home and the title pages ([NativeFireworksView]). */
        val fireworks: Boolean = false,
        /** The theme's sky behind Home and the title pages ([NativeFireworksView]): its bunting, and its falling / flying pieces. */
        val sky: Boolean = false,
    )

    private val default = Palette(surface = 0xFF060A10.toInt(), page = 0xFF07080C.toInt(), phoneWindow = 0xFF242830.toInt(),
        gold = 0xFFF7C600.toInt(), accent = 0xFFF7C600.toInt())
    private val palettes = mapOf(
        "default" to default,
        "christmas" to Palette(surface = default.surface, page = default.page, phoneWindow = default.phoneWindow,
            gold = default.gold, accent = default.accent, snow = true, tinsel = true, lights = true,
            fadeWarm = 0xFF5C1219.toInt(), fadeCool = 0xFF103D25.toInt()),
        // midnight: deep plum for a warm picture, midnight blue otherwise
        "newyear" to festive(fireworks = true, fadeWarm = 0xFF3B1442.toInt(), fadeCool = 0xFF0D1B44.toInt()),
        // pumpkin for a warm picture, witching purple otherwise
        "halloween" to festive(fadeWarm = 0xFF4A1F06.toInt(), fadeCool = 0xFF27103A.toInt()),
        // ember red / smoky night
        "bonfire" to festive(fireworks = true, fadeWarm = 0xFF4A160A.toInt(), fadeCool = 0xFF161B2B.toInt()),
        // wine / dusk violet
        "valentines" to festive(fadeWarm = 0xFF4C0D24.toInt(), fadeCool = 0xFF2D1236.toInt()),
        // daffodil / spring sky, both kept dark enough for white text
        "easter" to festive(fadeWarm = 0xFF3B3313.toInt(), fadeCool = 0xFF23304A.toInt()),
        // gold-flecked olive / shamrock green (clover garland, falling shamrocks)
        "stpatricks" to festive(fadeWarm = 0xFF3A3510.toInt(), fadeCool = 0xFF0E3B24.toInt()),
        // lantern red / deep plum night (red paper lanterns, gold fireworks)
        "lunar" to festive(fireworks = true, fadeWarm = 0xFF4E0B13.toInt(), fadeCool = 0xFF2B0F26.toInt()),
        // sunlit amber / sea teal (bunting flags, drifting bubbles)
        "summer" to festive(fadeWarm = 0xFF4A3008.toInt(), fadeCool = 0xFF0B3A4C.toInt()),
        // marigold / deep rani pink (diya garland, rising sparks, gold fireworks)
        "diwali" to festive(fireworks = true, fadeWarm = 0xFF4A2504.toInt(), fadeCool = 0xFF3B0F2E.toInt()),
        // emerald night / deep teal (crescent garland, falling stars)
        "eid" to festive(fadeWarm = 0xFF2E3A10.toInt(), fadeCool = 0xFF0B3A33.toInt()),
        // midnight blue / silver-blue (stars of David, falling sparkles); Auto never picks it (it would clash with Christmas)
        "hanukkah" to festive(fadeWarm = 0xFF1B2A5C.toInt(), fadeCool = 0xFF0C1A3F.toInt()),
        // party violet / hot pink (balloon garland, confetti, fireworks); Auto picks it on the birthday set in Settings
        "birthday" to festive(fireworks = true, fadeWarm = 0xFF4A1442.toInt(), fadeCool = 0xFF1B1550.toInt()),
    )

    /** A seasonal theme drawn by [NativeFireworksView] (its sky) and [ChristmasDecor] (tinsel and lights in its colours). */
    private fun festive(fireworks: Boolean = false, fadeWarm: Int, fadeCool: Int) = Palette(surface = default.surface, page = default.page,
        phoneWindow = default.phoneWindow, gold = default.gold, accent = default.accent, tinsel = true, lights = true,
        fireworks = fireworks, sky = true, fadeWarm = fadeWarm, fadeCool = fadeCool)
    /** The Theme setting's choices: Auto (follows [schedule]), Default (no theme, ever) and each theme kept on until changed. */
    val keys: List<String> get() = listOf("auto") + palettes.keys

    /**
     * When Auto turns each theme on: month and day, first to last day inclusive (a window may wrap the new year).
     * Outside every window Auto is Default.
     */
    private data class Window(val theme: String, val fromMonth: Int, val fromDay: Int, val toMonth: Int, val toDay: Int)
    private val schedule = listOf(
        Window("valentines", 2, 7, 2, 14),
        Window("halloween", 10, 24, 10, 31),
        Window("bonfire", 11, 1, 11, 6),
        Window("stpatricks", 3, 10, 3, 17),
        Window("summer", 6, 21, 8, 31),
        Window("christmas", 12, 1, 12, 26),
        Window("newyear", 12, 27, 1, 1),
    )

    /** Easter Sunday of [year] as month * 100 + day (the Gregorian computus, "anonymous" algorithm). */
    @JvmStatic fun easter(year: Int): Int {
        val a = year % 19; val b = year / 100; val c = year % 100; val d = b / 4; val e = b % 4
        val f = (b + 8) / 25; val g = (b - f + 1) / 3; val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4; val l = (32 + 2 * e + 2 * i - h - k) % 7; val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31; val day = ((h + l - 7 * m + 114) % 31) + 1
        return month * 100 + day
    }

    /** Lunar New Year's Day (the new moon's date) of each year, as month * 100 + day. Outside the table there is no Lunar New Year window. */
    private val lunarDays = mapOf(2026 to 217, 2027 to 206, 2028 to 126, 2029 to 213, 2030 to 203, 2031 to 123, 2032 to 211,
        2033 to 131, 2034 to 219, 2035 to 208, 2036 to 128, 2037 to 215, 2038 to 204, 2039 to 124, 2040 to 212)

    /** Auto's Lunar New Year: the day before New Year's Day through the Lantern Festival week (the 7 days after). */
    private fun inLunar(year: Int, month: Int, day: Int): Boolean {
        val d = lunarDays[year] ?: return false
        val ny = java.util.Calendar.getInstance().apply { clear(); set(year, d / 100 - 1, d % 100) }
        val today = java.util.Calendar.getInstance().apply { clear(); set(year, month - 1, day) }
        val diff = Math.round((today.timeInMillis - ny.timeInMillis) / 86_400_000.0)
        return diff in -1..7
    }

    /** Diwali's main day (Lakshmi Puja) of each year, as month * 100 + day: Auto runs the theme from two days before to two days after. */
    private val diwaliDays = mapOf(2026 to 1108, 2027 to 1029, 2028 to 1017, 2029 to 1105, 2030 to 1026)

    /** Eid al-Fitr (the day after Ramadan; moon sighting can move it a day) of each year, as month * 100 + day: Auto runs from the day before to two days after. */
    private val eidDays = mapOf(2026 to 320, 2027 to 309, 2028 to 226, 2029 to 214, 2030 to 204)

    private fun daysFrom(year: Int, mmdd: Int, month: Int, day: Int): Long {
        val base = java.util.Calendar.getInstance().apply { clear(); set(year, mmdd / 100 - 1, mmdd % 100) }
        val today = java.util.Calendar.getInstance().apply { clear(); set(year, month - 1, day) }
        return Math.round((today.timeInMillis - base.timeInMillis) / 86_400_000.0)
    }

    /** The birthday the Theme setting names ("MM-DD", or empty for none): Auto shows the Birthday theme on that day. */
    @Volatile @JvmField var birthday = ""

    private fun isBirthday(month: Int, day: Int): Boolean = birthday == "%02d-%02d".format(month, day)

    /** Auto's Easter: the week before Easter Sunday (Palm Sunday) through Easter Monday. */
    private fun inEaster(year: Int, month: Int, day: Int): Boolean {
        val e = easter(year)
        val sunday = java.util.Calendar.getInstance().apply { clear(); set(year, e / 100 - 1, e % 100) }
        val today = java.util.Calendar.getInstance().apply { clear(); set(year, month - 1, day) }
        val diff = Math.round((today.timeInMillis - sunday.timeInMillis) / 86_400_000.0)
        return diff in -7..1
    }

    /** The year New Year's Eve celebrates on [month] / [year]: next year in December, this one in January. */
    @JvmStatic @JvmOverloads fun celebratedYear(month: Int = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH) + 1,
                                  year: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): Int =
        if (month == 12) year + 1 else year

    /** The theme Auto picks on [month] (1-12) / [day]: today by default. */
    @JvmStatic @JvmOverloads fun scheduled(month: Int = java.util.Calendar.getInstance().get(java.util.Calendar.MONTH) + 1,
                             day: Int = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_MONTH),
                             year: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)): String {
        if (isBirthday(month, day)) return "birthday"
        if (inEaster(year, month, day)) return "easter"
        // Valentine's Day itself (13-14 Feb) keeps its theme when the two windows meet
        if (inLunar(year, month, day) && !(month == 2 && day >= 13)) return "lunar"
        // Halloween night (31 October) and Bonfire Night (5 November) keep their themes when they fall inside Diwali's days
        diwaliDays[year]?.let { if (daysFrom(year, it, month, day) in -2..2 && !(month == 10 && day == 31) && !(month == 11 && day == 5)) return "diwali" }
        val today = month * 100 + day
        for (w in schedule) {
            val from = w.fromMonth * 100 + w.fromDay
            val to = w.toMonth * 100 + w.toDay
            val inside = if (from <= to) today in from..to else today >= from || today <= to
            if (inside) return w.theme
        }
        // Eid yields to any other theme whose dates it touches (St Patrick's Day, Valentine's Day, Easter...)
        eidDays[year]?.let { if (daysFrom(year, it, month, day) in -1..2) return "eid" }
        return "default"
    }

    @Volatile @JvmField var key = "default"
    @Volatile @JvmField var surface = palettes.getValue("default").surface
    @Volatile @JvmField var page = palettes.getValue("default").page
    @Volatile @JvmField var phoneWindow = palettes.getValue("default").phoneWindow
    @Volatile @JvmField var gold = palettes.getValue("default").gold
    @Volatile @JvmField var accent = palettes.getValue("default").accent
    @Volatile @JvmField var snow = false
    @Volatile @JvmField var tinsel = false
    @Volatile @JvmField var lights = false
    @Volatile @JvmField var fadeWarm = 0
    @Volatile @JvmField var fadeCool = 0
    @Volatile @JvmField var fireworks = false
    @Volatile @JvmField var sky = false
    /** Decorations may move (snow, fireworks, flying pieces, twinkling lights): false on "No moving effects" and "Lights only". */
    @Volatile @JvmField var motion = true
    /** Settings > Appearance > Decorations: "full", "still" (no moving effects) or "lights" (the lights only). */
    @Volatile @JvmField var strength = "full"
    val strengths = listOf("full", "still", "lights")

    /** Switch to the theme [name] (an unknown one is Default) at decoration [level]; true when anything changed. */
    @JvmStatic @JvmOverloads fun apply(name: String?, level: String? = strength): Boolean {
        val wanted = if (name == null || name == "auto") scheduled() else name
        val next = if (wanted in palettes) wanted else "default"
        val lvl = if (level in strengths) level!! else "full"
        if (next == key && lvl == strength) return false
        val p = palettes.getValue(next)
        val full = lvl == "full"; val lightsOnly = lvl == "lights"
        surface = p.surface; page = p.page; phoneWindow = p.phoneWindow; gold = p.gold; accent = p.accent
        lights = p.lights
        snow = p.snow && full
        tinsel = p.tinsel && !lightsOnly
        fadeWarm = if (lightsOnly) 0 else p.fadeWarm; fadeCool = if (lightsOnly) 0 else p.fadeCool
        fireworks = p.fireworks && full
        sky = p.sky && !lightsOnly // still: the bunting stays, nothing in the sky moves
        motion = full
        key = next
        strength = lvl
        return true
    }

    /** The fade colour taken from a picture, swapped for the theme's own (Christmas: holly red for a warm picture, pine green otherwise; New Year: plum / midnight blue). */
    @JvmStatic fun festiveFade(c: Int): Int {
        if (fadeWarm == 0 || fadeCool == 0) return c
        val (r, g, b) = rgbOf(c)
        return if (r >= g && r >= b) fadeWarm else fadeCool
    }

    /** [c] with its alpha replaced by [a] (0-255). */
    @JvmStatic fun alpha(a: Int, c: Int): Int = (a.coerceIn(0, 255) shl 24) or (c and 0xFFFFFF)

    @JvmStatic fun rgbOf(c: Int): Triple<Int, Int, Int> = Triple((c shr 16) and 255, (c shr 8) and 255, c and 255)

    /** "r g b", the form the screen payloads carry their accent and surface in. */
    @JvmStatic fun spaced(c: Int): String = rgbOf(c).let { (r, g, b) -> "$r $g $b" }

    /** "#RRGGBB". */
    @JvmStatic fun hex(c: Int): String = String.format("#%06X", c and 0xFFFFFF)

    /** "#AARRGGBB". */
    @JvmStatic fun hexA(c: Int): String = String.format("#%08X", c.toLong() and 0xFFFFFFFFL)

    /** "rgb(r, g, b)", the form the phone payloads carry. */
    @JvmStatic fun css(c: Int): String = rgbOf(c).let { (r, g, b) -> "rgb($r, $g, $b)" }

    /** "rgba(r, g, b, [a])" with [a] written as given (the payloads keep "1.000"). */
    @JvmStatic fun cssA(c: Int, a: String): String = rgbOf(c).let { (r, g, b) -> "rgba($r, $g, $b, $a)" }
}
