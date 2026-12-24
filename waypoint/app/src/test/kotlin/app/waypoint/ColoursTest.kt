package app.waypoint

import androidx.compose.ui.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.waypoint.data.AppSettings
import app.waypoint.data.ButtonSize
import app.waypoint.data.Colours
import app.waypoint.data.NightMap
import app.waypoint.data.Surfaces
import app.waypoint.data.ThemeMode
import app.waypoint.ui.SettingsPage
import app.waypoint.ui.Tone
import app.waypoint.ui.colourScheme
import app.waypoint.ui.contrast
import app.waypoint.ui.look
import app.waypoint.ui.readableOn
import app.waypoint.ui.summary
import kotlin.math.abs
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Any colour can be the accent: whatever is picked, everything stays readable. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ColoursTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
    private fun load(text: String) = json.decodeFromString(AppSettings.serializer(), text)

    private val accents = Colours.all.keys.map { Color(it) } + (0 until 360 step 15).flatMap { h ->
        listOf(Color.hsv(h.toFloat(), 1f, 1f), Color.hsv(h.toFloat(), 0.4f, 0.9f), Color.hsv(h.toFloat(), 1f, 0.25f))
    } + listOf(Color.Black, Color.White)

    @Test
    fun everyAccentGivesReadableText() {
        for (accent in accents) for (surfaces in Surfaces.entries) for (dark in listOf(false, true)) {
            val c = colourScheme(accent, surfaces, dark)
            fun check(what: String, text: Color, on: Color, least: Float = 4.5f) =
                assertTrue("$what on $accent, $surfaces, dark=$dark: ${contrast(text, on)}", contrast(text, on) >= least)
            check("button", c.onPrimary, c.primary)
            check("accent on a page", c.primary, c.background)
            check("accent on a card", c.primary, c.surfaceContainerHigh)
            check("chosen", c.onPrimaryContainer, c.primaryContainer)
            check("chip", c.onSecondaryContainer, c.secondaryContainer)
            check("text", c.onSurface, c.surfaceContainerHighest, 7f)
            check("small text", c.onSurfaceVariant, c.surfaceContainerHighest)
            check("message", c.inverseOnSurface, c.inverseSurface)
            val l = look(AppSettings(surfaces = surfaces), accent, dark)
            check("banner", l.onBanner, l.banner, 3f)
            check("time left", l.eta, c.surface)
        }
    }

    @Test
    fun greyHasNoColourInItAndBlackIsBlack() {
        for (dark in listOf(false, true)) {
            val c = colourScheme(Color(Colours.GREEN), Surfaces.GREY, dark)
            for (s in listOf(c.background, c.surface, c.surfaceVariant, c.surfaceContainer, c.surfaceContainerHigh, c.surfaceTint, c.outline)) {
                assertTrue("$s", maxOf(abs(s.red - s.green), abs(s.green - s.blue)) < 0.006f)
            }
        }
        assertEquals(Color.Black, colourScheme(Color(Colours.GREEN), Surfaces.BLACK, true).background)
    }

    @Test
    fun aColourSurvivesTheTripThroughTones() {
        for (c in Colours.all.keys.map { Color(it) }) {
            val back = Tone.of(c).color()
            assertTrue("$c $back", abs(c.red - back.red) < 0.01f && abs(c.green - back.green) < 0.01f && abs(c.blue - back.blue) < 0.01f)
        }
        // By day the banner is exactly the colour picked; a light one gets dark text.
        val amber = look(AppSettings(bannerArgb = Colours.AMBER), Color(Colours.BLUE), dark = false)
        assertEquals(Color(Colours.AMBER), amber.banner)
        assertTrue(contrast(amber.onBanner, amber.banner) > 7)
        assertEquals(Color.White, readableOn(Color(Colours.BLUE)))
    }

    @Test
    fun earlierChoicesCarryOverAndTheOldGreenDoesnt() {
        assertEquals(Colours.BLUE, load("""{"palette":"PINE"}""").accent)
        val berry = load("""{"palette":"BERRY","routeColour":"ORANGE","themeMode":"DARK","tiltedMap":false}""")
        assertEquals(Colours.PURPLE, berry.accent)
        assertEquals(Colours.ORANGE, berry.route)
        assertEquals(ThemeMode.DARK, berry.themeMode)
        // Green is still there for whoever picks it now.
        assertEquals(Colours.GREEN, load(json.encodeToString(AppSettings.serializer(), berry.copy(accentArgb = Colours.GREEN))).accent)
    }

    @Test
    fun resettingTheLookLeavesTheRest() {
        val mine = AppSettings(accentArgb = Colours.PINK, buttonSize = ButtonSize.LARGE, nightMap = NightMap.NAVY, showCallButton = false, tiltedMap = false, avoidTolls = true, stadiaApiKey = "k")
        assertEquals(AppSettings(avoidTolls = true, stadiaApiKey = "k", units = mine.units), mine.withDefaultLook())
    }

    @Test
    fun colourCodesAndMapsAndSummaries() {
        assertEquals(0xFF1A73E8, Colours.parse(" #1a73E8 "))
        assertNull(Colours.parse("#12345"))
        assertNull(Colours.parse("+12345"))
        assertEquals("#123456", Colours.name(0xFF123456))
        val day = AppSettings(nightMap = NightMap.DAY)
        assertEquals(day.mapUrl(false), day.mapUrl(true))
        assertEquals("asset://styles/night_navy.json", AppSettings(nightMap = NightMap.NAVY).mapUrl(true))
        assertEquals("Dark · Pink", summary(SettingsPage.COLOURS, AppSettings(themeMode = ThemeMode.DARK, accentArgb = Colours.PINK), null))
        assertEquals("Avoiding tolls, ferries", summary(SettingsPage.ROUTES, AppSettings(avoidTolls = true, avoidFerries = true), null))
    }
}
