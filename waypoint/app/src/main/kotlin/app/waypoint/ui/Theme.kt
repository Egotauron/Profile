package app.waypoint.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.waypoint.data.AppSettings
import app.waypoint.data.BannerText
import app.waypoint.data.Colours
import app.waypoint.data.MarkerSize
import app.waypoint.data.Surfaces

/** Colours that mean something and so don't follow the theme: how you travel, and warnings. */
object Palette {
    val Ink = Color(0xFF17181A)
    val Warn = Color(0xFFB3261E)

    val Drive = Color(0xFF2B5FD9)
    val Walk = Color(0xFF5A5F66)
    val Cycle = Color(0xFF0B8F5A)
    val Transit = Color(0xFF6A3FB5)
    val Bus = Color(0xFFD12A2A)
    val Tube = Color(0xFF1C3F94)
    val Train = Color(0xFF4A5560)
    val Tram = Color(0xFF5EA637)
}

/**
 * The whole scheme from one accent colour. Backgrounds are plain grey unless asked otherwise
 * ([Surfaces]); raised surfaces get lighter in the dark instead of picking up the accent.
 */
internal fun colourScheme(accent: Color, surfaces: Surfaces, dark: Boolean): ColorScheme {
    val seed = Tone.of(accent)
    val tint = if (surfaces == Surfaces.TINTED) (if (dark) 0.022 else 0.012) else 0.0
    fun grey(l: Double) = seed.at(l, tint)
    if (!dark) return lightColorScheme(
        primary = seed.at(0.49, 0.17), onPrimary = Color.White,
        primaryContainer = seed.at(0.92, 0.05), onPrimaryContainer = seed.at(0.30, 0.09),
        secondary = seed.at(0.42, 0.05), onSecondary = Color.White,
        secondaryContainer = seed.at(0.91, 0.035), onSecondaryContainer = seed.at(0.28, 0.04),
        tertiary = Color(0xFF8A5A00), tertiaryContainer = Color(0xFFFFE3A8), onTertiaryContainer = Color(0xFF3B2600),
        background = grey(0.965), onBackground = grey(0.22), surface = grey(1.0), onSurface = grey(0.22),
        surfaceVariant = grey(0.925), onSurfaceVariant = grey(0.45), surfaceTint = grey(1.0),
        surfaceContainerLowest = grey(1.0), surfaceContainerLow = grey(0.985), surfaceContainer = grey(0.975),
        surfaceContainerHigh = grey(0.95), surfaceContainerHighest = grey(0.925), surfaceBright = grey(1.0), surfaceDim = grey(0.89),
        inverseSurface = grey(0.30), inverseOnSurface = grey(0.95), inversePrimary = seed.at(0.80, 0.11),
        outline = grey(0.60), outlineVariant = grey(0.84), error = Palette.Warn,
    )
    val black = surfaces == Surfaces.BLACK
    fun level(l: Double, inBlack: Double) = grey(if (black) inBlack else l)
    return darkColorScheme(
        primary = seed.at(0.80, 0.11), onPrimary = seed.at(0.25, 0.07),
        primaryContainer = seed.at(0.38, 0.09), onPrimaryContainer = seed.at(0.92, 0.05),
        secondary = seed.at(0.82, 0.04), onSecondary = seed.at(0.27, 0.03),
        secondaryContainer = seed.at(0.36, 0.05), onSecondaryContainer = seed.at(0.93, 0.03),
        tertiary = Color(0xFFF2B53A), tertiaryContainer = Color(0xFF5C4300), onTertiaryContainer = Color(0xFFFFE3A8),
        background = level(0.17, 0.0), onBackground = grey(0.93), surface = level(0.205, 0.14), onSurface = grey(0.93),
        surfaceVariant = level(0.285, 0.23), onSurfaceVariant = grey(0.78), surfaceTint = grey(0.80),
        surfaceContainerLowest = level(0.14, 0.0), surfaceContainerLow = level(0.19, 0.12), surfaceContainer = level(0.22, 0.16),
        surfaceContainerHigh = level(0.255, 0.20), surfaceContainerHighest = level(0.295, 0.24), surfaceBright = level(0.32, 0.27), surfaceDim = level(0.17, 0.0),
        inverseSurface = grey(0.90), inverseOnSurface = grey(0.24), inversePrimary = seed.at(0.49, 0.17),
        outline = grey(0.62), outlineVariant = grey(0.37), error = Color(0xFFF2B8B5),
    )
}

private val Type = Typography().let { t ->
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = t.labelSmall.copy(letterSpacing = 0.6.sp, fontWeight = FontWeight.Medium),
    )
}

/** Times and durations line up in columns. */
val Numbers = TextStyle(fontFeatureSettings = "tnum")

/** Your look (Settings) for what's outside Material's scheme: the banner, the map and its buttons. */
data class Look(
    /** The instruction banner, and the text on it. */
    val banner: Color,
    val onBanner: Color,
    val eta: Color,
    val route: Color,
    val routeWidth: Float,
    /** You on the map. */
    val marker: Color,
    val markerSize: MarkerSize,
    val stop: Color,
    val largeBannerText: Boolean,
    val buttonSize: Int,
    val mapUrl: String,
) {
    /** The same choices on Ferrostar's navigation map, in proportion to its own sizes (10 dp line, 7 dp radius). */
    val guidedWidth: Float get() = routeWidth * 10f / 5.5f
    val guidedDot: Dp get() = (markerSize.dot * 7f / 18f).dp
    /** The pointer beside the dot: a shade deeper than it. */
    val pointer: Color get() = Tone.of(marker).let { it.at((it.lightness - 0.12).coerceAtLeast(0.2), it.chroma) }
}

/** The accent in use: your colour, or the wallpaper's. */
@Composable
internal fun accentOf(settings: AppSettings): Color {
    if (settings.accentFromWallpaper && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        return dynamicLightColorScheme(LocalContext.current).primary
    }
    return Color(settings.accent)
}

internal fun look(settings: AppSettings, accent: Color, dark: Boolean): Look {
    val seed = Tone.of(accent)
    fun own(argb: Long, match: Color) = if (argb == Colours.MATCH) match else Color(argb)
    // Your colour as it is by day; at night a little deeper, so the banner doesn't glare.
    val banner = own(settings.bannerArgb, accent).let { c -> if (dark) Tone.of(c).let { it.at(it.lightness * 0.86, it.chroma) } else c }
    // The accent on the map, kept clear of both the night map's greys and the day map's white.
    val onMap = seed.at(seed.lightness.coerceIn(if (dark) 0.62 else 0.35, if (dark) 0.85 else 0.62), seed.chroma)
    return Look(
        banner = banner,
        onBanner = readableOn(banner),
        eta = if (dark) seed.at(0.80, 0.13) else seed.at(0.49, 0.18),
        route = own(settings.route, onMap),
        routeWidth = settings.routeWidth.dp,
        marker = own(settings.markerArgb, onMap),
        markerSize = settings.markerSize,
        stop = own(settings.stopArgb, onMap),
        largeBannerText = settings.bannerText == BannerText.LARGE,
        buttonSize = settings.buttonSize.dp,
        mapUrl = settings.mapUrl(dark),
    )
}

val LocalLook = staticCompositionLocalOf { AppSettings().let { look(it, Color(it.accent), dark = false) } }

@Composable
fun WaypointTheme(dark: Boolean = isSystemInDarkTheme(), settings: AppSettings = AppSettings(), content: @Composable () -> Unit) {
    val accent = accentOf(settings)
    val scheme = remember(accent, settings.surfaces, dark) { colourScheme(accent, settings.surfaces, dark) }
    val look = remember(settings, accent, dark) { look(settings, accent, dark) }
    CompositionLocalProvider(LocalLook provides look) {
        MaterialTheme(colorScheme = scheme, typography = Type, content = content)
    }
}

/** Your look for maps outside [WaypointTheme] (Android Auto). */
@Composable
fun MapAppearance(settings: AppSettings, dark: Boolean, content: @Composable () -> Unit) {
    val accent = accentOf(settings)
    CompositionLocalProvider(LocalLook provides remember(settings, accent, dark) { look(settings, accent, dark) }, content = content)
}
