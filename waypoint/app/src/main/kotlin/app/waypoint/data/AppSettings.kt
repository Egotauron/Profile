package app.waypoint.data

import android.content.Context
import app.waypoint.BuildConfig
import app.waypoint.trip.Continuation
import app.waypoint.trip.DistanceUnits
import app.waypoint.trip.FastestOptions
import app.waypoint.trip.PlannerSettings
import app.waypoint.trip.RouteOptions
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Everything on the Settings screen (spec §6.7). */
@Serializable
data class AppSettings(
    /**
     * Your own Stadia Maps key, typed in Settings. Empty = the key built into the app
     * ([BuildConfig.STADIA_API_KEY]), or the public FOSSGIS Valhalla server if there's none.
     */
    val stadiaApiKey: String = "",
    /** Your own TfL Unified API key. Empty = the built-in one, or anonymous (50 requests/minute). */
    val tflAppKey: String = "",
    val defaultContinuation: Continuation = Continuation.Auto,
    val defaultStay: Duration = Duration.ZERO,
    val defaultParkingTime: Duration = 5.minutes,
    val fastestDefaults: FastestOptions = FastestOptions(),
    val avoidTolls: Boolean = false,
    val avoidMotorways: Boolean = false,
    val avoidFerries: Boolean = false,
    /** Your car meets the ULEZ standards (most petrol cars from 2006 and diesels from 2015 do). */
    val ulezCompliantCar: Boolean = true,
    /** Miles where the phone's region uses them (UK, US, Liberia, Myanmar), otherwise km. */
    val units: DistanceUnits = defaultUnits(),
    /** Older on/off voice switch; off still wins (see [voice]). */
    val voiceGuidance: Boolean = true,
    /** On, quiet (road changes only) or off. */
    val voiceMode: app.waypoint.session.VoiceMode = app.waypoint.session.VoiceMode.ON,
    /** Read the Auto countdowns out ("Continuing to the Ashmolean in 2 minutes"). */
    val speakCountdowns: Boolean = true,
    /** Package of the player the music chip opens when nothing is playing. */
    val defaultMusicPackage: String? = null,
    /** Music when a trip starts: nothing, resume the last player, or a chosen playlist. */
    val tripStartMusic: app.waypoint.music.TripStartMusic = app.waypoint.music.TripStartMusic.NOTHING,
    val tripStartPlaylist: app.waypoint.music.PlaylistChoice? = null,
    /** Developer option: move along the route instead of using GPS. */
    val simulateLocation: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Earlier versions' choices, used until [accentArgb] and [routeArgb] are chosen. */
    val palette: AccentPalette = AccentPalette.PINE,
    val routeColour: RouteColour = RouteColour.BLUE,
    /** The colour of buttons, highlights, the ETA and (unless it has its own) the instruction banner. */
    val accentArgb: Long? = null,
    /** The accent from the phone's wallpaper (Android 12 and later), in place of [accentArgb]. */
    val accentFromWallpaper: Boolean = false,
    val surfaces: Surfaces = Surfaces.GREY,
    /** The instruction banner, the route, you and the stops on the map; [Colours.MATCH]: the accent. */
    val bannerArgb: Long = Colours.MATCH,
    val routeArgb: Long? = null,
    val markerArgb: Long = Colours.BLUE,
    val stopArgb: Long = Colours.AMBER,
    val routeWidth: RouteWidth = RouteWidth.NORMAL,
    val markerSize: MarkerSize = MarkerSize.MEDIUM,
    val bannerText: BannerText = BannerText.NORMAL,
    val buttonSize: ButtonSize = ButtonSize.NORMAL,
    /** Which buttons the map shows. */
    val showMusicButton: Boolean = true,
    val showCallButton: Boolean = true,
    val showQuickButtons: Boolean = true,
    val dayMap: DayMap = DayMap.LIBERTY,
    val nightMap: NightMap = NightMap.BLACK,
    /** Tilted (3D) view while following you on the navigation map; flat when off. */
    val tiltedMap: Boolean = true,
    /**
     * The map before a route in drive view (its toggle is on the map): following you, turned to
     * your direction and tilted, like the navigation map.
     */
    val driveView: Boolean = false,
    /** The screen stays on whenever Waypoint is open, not only while navigating. */
    val keepScreenOn: Boolean = false,
    /** A line of GPS details on the navigation map, for diagnosing map jumps. */
    val showGpsDetails: Boolean = false,
    /** Open Waypoint when this Bluetooth device (your car) connects; null: don't. */
    val openOnConnect: app.waypoint.bluetooth.OpenOnConnect? = null,
) {
    /** The Stadia key in use: yours, else the built-in one. Never shown in Settings. */
    val effectiveStadiaKey: String get() = stadiaApiKey.trim().ifBlank { BuildConfig.STADIA_API_KEY }
    val effectiveTflKey: String get() = tflAppKey.trim().ifBlank { BuildConfig.TFL_APP_KEY }
    val usesStadia: Boolean get() = effectiveStadiaKey.isNotBlank()

    val accent: Long get() = accentArgb ?: palette.accent
    val route: Long get() = routeArgb ?: routeColour.argb

    /** The map style to draw. */
    fun mapUrl(dark: Boolean): String = if (dark) nightMap.url ?: dayMap.url else dayMap.url

    /** Colours, map look and buttons back to how they came; everything else stays. */
    fun withDefaultLook(): AppSettings = AppSettings().let { d ->
        copy(
            themeMode = d.themeMode, palette = d.palette, routeColour = d.routeColour, accentArgb = d.accentArgb,
            accentFromWallpaper = d.accentFromWallpaper, surfaces = d.surfaces, bannerArgb = d.bannerArgb, routeArgb = d.routeArgb,
            markerArgb = d.markerArgb, stopArgb = d.stopArgb, routeWidth = d.routeWidth, markerSize = d.markerSize,
            bannerText = d.bannerText, buttonSize = d.buttonSize, showMusicButton = d.showMusicButton, showCallButton = d.showCallButton,
            showQuickButtons = d.showQuickButtons, dayMap = d.dayMap, nightMap = d.nightMap, tiltedMap = d.tiltedMap,
        )
    }

    /** The navigation voice: off when either switch says so. */
    val voice: app.waypoint.session.VoiceMode
        get() = if (!voiceGuidance) app.waypoint.session.VoiceMode.OFF else voiceMode

    fun withVoice(mode: app.waypoint.session.VoiceMode) = copy(voiceMode = mode, voiceGuidance = mode != app.waypoint.session.VoiceMode.OFF)

    fun plannerSettings(): PlannerSettings = PlannerSettings(
        defaultParkingTime = defaultParkingTime,
        avoidChargeZone = fastestDefaults.avoidChargeZone,
        ulezCompliantCar = ulezCompliantCar,
        routeOptions = RouteOptions(
            avoidTolls = avoidTolls,
            avoidMotorways = avoidMotorways,
            avoidFerries = avoidFerries,
            distanceUnits = units,
            language = voiceLanguage(),
        ),
    )
}

/** Miles in the UK, the US, Liberia and Myanmar; kilometres everywhere else. */
fun defaultUnits(region: String = java.util.Locale.getDefault().country): DistanceUnits =
    if (region.uppercase() in setOf("GB", "US", "LR", "MM")) DistanceUnits.MILES else DistanceUnits.KILOMETERS

/**
 * Spoken and written directions in the phone's language ("it-IT", "de-DE"…). Valhalla falls back
 * to English for languages it doesn't have.
 */
fun voiceLanguage(locale: java.util.Locale = java.util.Locale.getDefault()): String =
    locale.toLanguageTag().takeIf { locale.language.isNotEmpty() && it != "und" } ?: "en-GB"

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        // A choice this version doesn't know goes back to its default, instead of resetting every setting.
        coerceInputValues = true
    }
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()
    val current: AppSettings get() = _settings.value

    private fun load(): AppSettings = prefs.getString(KEY, null)
        ?.let { runCatching { json.decodeFromString(AppSettings.serializer(), it) }.getOrNull() }
        ?: AppSettings()

    fun update(change: (AppSettings) -> AppSettings) {
        val next = change(_settings.value)
        _settings.value = next
        prefs.edit().putString(KEY, json.encodeToString(AppSettings.serializer(), next)).apply()
    }

    private companion object {
        const val KEY = "settings.v1"
    }
}
