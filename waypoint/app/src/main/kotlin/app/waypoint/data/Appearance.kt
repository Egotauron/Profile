package app.waypoint.data

import kotlinx.serialization.Serializable

/** Light or dark: the phone's setting, or always one. */
@Serializable
enum class ThemeMode(val label: String) { SYSTEM("Phone's setting"), LIGHT("Light"), DARK("Dark") }

/** The colour of backgrounds, cards and buttons, apart from the accent. */
@Serializable
enum class Surfaces(val label: String) { GREY("Grey"), TINTED("Tinted"), BLACK("Black") }

/** The first versions' fixed palettes. Only read, to carry an earlier choice over ([AppSettings.accent]). */
@Serializable
enum class AccentPalette(val accent: Long) {
    /** The old default green: whoever never chose anything gets the new default. */
    PINE(Colours.BLUE), OCEAN(Colours.BLUE), SUNSET(Colours.ORANGE), BERRY(Colours.PURPLE), GRAPHITE(Colours.GRAPHITE)
}

/** The first versions' route colours. Only read, as [AccentPalette]. */
@Serializable
enum class RouteColour(val argb: Long) {
    BLUE(Colours.BLUE), GREEN(Colours.GREEN), PURPLE(Colours.PURPLE), ORANGE(Colours.ORANGE), RED(Colours.RED),
}

/** The ready-made colours; any other can be mixed. As 0xAARRGGBB. */
object Colours {
    /** Not a colour of its own: the accent's. */
    const val MATCH = 0L

    const val BLUE = 0xFF2F6FED
    const val INDIGO = 0xFF5458D6
    const val PURPLE = 0xFF8E3BB5
    const val PINK = 0xFFD6417E
    const val RED = 0xFFD93025
    const val ORANGE = 0xFFE8710A
    const val AMBER = 0xFFF2B53A
    const val GREEN = 0xFF1E8E3E
    const val TEAL = 0xFF0B8793
    const val GRAPHITE = 0xFF5F6368

    val all: Map<Long, String> = linkedMapOf(
        BLUE to "Blue", INDIGO to "Indigo", PURPLE to "Purple", PINK to "Pink", RED to "Red",
        ORANGE to "Orange", AMBER to "Amber", GREEN to "Green", TEAL to "Teal", GRAPHITE to "Graphite",
    )

    fun name(argb: Long): String = when (argb) {
        MATCH -> "Same as accent"
        else -> all[argb] ?: "#%06X".format(argb and 0xFFFFFF)
    }

    /** "#1A73E8" or "1a73e8" as a colour; null when it isn't one. */
    fun parse(text: String): Long? = text.trim().removePrefix("#")
        .takeIf { t -> t.length == 6 && t.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } }
        ?.toLong(16)?.or(0xFF000000)
}

/** OpenFreeMap's daytime map styles. */
@Serializable
enum class DayMap(val label: String, val url: String) {
    LIBERTY("Detailed", "https://tiles.openfreemap.org/styles/liberty"),
    BRIGHT("Bright", "https://tiles.openfreemap.org/styles/bright"),
    POSITRON("Minimal", "https://tiles.openfreemap.org/styles/positron"),
}

/** The map in the dark theme: Waypoint's own readable styles (tools/night_style.py), or the daytime one. */
@Serializable
enum class NightMap(val label: String, val url: String?, /** For the preview in Settings. */ val background: Long) {
    BLACK("Black", "asset://styles/night.json", 0xFF0C0C0C),
    NAVY("Navy", "asset://styles/night_navy.json", 0xFF111722),
    DAY("Same as daytime", null, 0xFFE4E5E7),
}

/** You on the map: the dot when still, the arrow when moving (dp). */
@Serializable
enum class MarkerSize(val label: String, val dot: Int, val arrow: Int) { SMALL("Small", 14, 26), MEDIUM("Medium", 18, 32), LARGE("Large", 26, 42) }

@Serializable
enum class RouteWidth(val label: String, val dp: Float) { THIN("Thin", 4f), NORMAL("Normal", 5.5f), THICK("Thick", 8f) }

/** The round buttons on the map (dp). */
@Serializable
enum class ButtonSize(val label: String, val dp: Int) { SMALL("Small", 48), NORMAL("Normal", 56), LARGE("Large", 66) }

@Serializable
enum class BannerText(val label: String) { NORMAL("Normal"), LARGE("Large") }
