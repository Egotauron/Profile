package app.waypoint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.waypoint.BuildConfig
import app.waypoint.data.AppSettings
import app.waypoint.data.Colours
import app.waypoint.graph
import app.waypoint.music.MusicController
import app.waypoint.music.TripStartMusic
import app.waypoint.session.VoiceMode
import app.waypoint.trip.Continuation
import app.waypoint.trip.DistanceUnits
import app.waypoint.trip.DriveArea
import app.waypoint.trip.TimeBucket
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The settings, by what you'd come to change. */
enum class SettingsPage(val title: String, val group: String, val icon: ImageVector) {
    COLOURS("Colours and theme", "Look", Icons.Filled.Palette),
    MAP("Map and buttons", "Look", Icons.Filled.Map),
    ROUTES("Routes and stops", "Trips", Icons.Filled.Route),
    NAVIGATION("Voice and navigation", "Trips", Icons.AutoMirrored.Filled.VolumeUp),
    MUSIC("Music", "Connections", Icons.Filled.MusicNote),
    CAR("Car and Bluetooth", "Connections", Icons.Filled.DirectionsCar),
    ADVANCED("Advanced", "Waypoint", Icons.Filled.Tune),
    ABOUT("About and updates", "Waypoint", Icons.Filled.Info),
}

/** What a page is set to now, in a line. [player]: the default music player's name. */
internal fun summary(page: SettingsPage, s: AppSettings, player: String?): String = when (page) {
    SettingsPage.COLOURS -> listOf(
        s.themeMode.label.let { if (s.themeMode == app.waypoint.data.ThemeMode.SYSTEM) "Light or dark with your phone" else it },
        if (s.accentFromWallpaper) "Wallpaper's colour" else Colours.name(s.accent),
    ).joinToString(" · ")
    SettingsPage.MAP -> "${s.dayMap.label} by day, ${s.nightMap.label.lowercase()} at night"
    SettingsPage.ROUTES -> listOfNotNull("tolls".takeIf { s.avoidTolls }, "motorways".takeIf { s.avoidMotorways }, "ferries".takeIf { s.avoidFerries })
        .let { if (it.isEmpty()) "What to avoid, parking and stays" else "Avoiding ${it.joinToString(", ")}" }
    SettingsPage.NAVIGATION -> voiceLabel(s.voice).let { "Voice: ${it.lowercase()}" } + if (s.units == DistanceUnits.MILES) " · Miles" else " · Kilometres"
    SettingsPage.MUSIC -> listOfNotNull(
        player ?: "Any player",
        when (s.tripStartMusic) {
            TripStartMusic.NOTHING -> null
            TripStartMusic.RESUME -> "resumes when a trip starts"
            TripStartMusic.PLAYLIST -> "a playlist when a trip starts"
        },
    ).joinToString(" · ")
    SettingsPage.CAR -> s.openOnConnect?.let { "Opens with ${it.name}" } ?: "Open Waypoint when your car connects"
    SettingsPage.ADVANCED -> if (BuildConfig.STORE_BUILD) "Drive times, testing" else "Service keys, drive times, testing"
    SettingsPage.ABOUT -> "Version ${BuildConfig.VERSION_NAME}"
}

private fun voiceLabel(mode: VoiceMode) = when (mode) {
    VoiceMode.ON -> "On"
    VoiceMode.QUIET -> "Road changes only"
    VoiceMode.OFF -> "Off"
}

/** Settings: the pages, each with what it's set to. */
@Composable
fun SettingsScreen(onOpen: (SettingsPage) -> Unit, onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val s by graph.settings.settings.collectAsState()
    val player = remember(s.defaultMusicPackage) { s.defaultMusicPackage?.let { p -> graph.music.installedPlayers().firstOrNull { it.packageName == p }?.name } }
    SettingsFrame("Settings", onBack) {
        SettingsPage.entries.groupBy { it.group }.forEach { (group, pages) ->
            SettingsGroup(group) { pages.forEach { page -> OpenRow(page.title, summary(page, s, player), page.icon) { onOpen(page) } } }
        }
    }
}

/** One page of settings. */
@Composable
fun SettingsPageScreen(page: SettingsPage, onLicences: () -> Unit, onBack: () -> Unit) {
    val graph = LocalContext.current.graph
    val s by graph.settings.settings.collectAsState()
    val update: ((AppSettings) -> AppSettings) -> Unit = graph.settings::update
    val looks = page == SettingsPage.COLOURS || page == SettingsPage.MAP
    SettingsFrame(page.title, onBack, header = if (looks) ({ AppearancePreview(s) }) else null) {
        when (page) {
            SettingsPage.COLOURS -> ColourSettings(s, update)
            SettingsPage.MAP -> MapSettings(s, update)
            SettingsPage.ROUTES -> RouteSettings(s, update)
            SettingsPage.NAVIGATION -> NavigationSettings(s, update)
            SettingsPage.MUSIC -> MusicSettings(s, update)
            SettingsPage.CAR -> SettingsGroup("Open automatically") {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { OpenOnConnectSettings(s.openOnConnect) { device -> update { it.copy(openOnConnect = device) } } }
            }
            SettingsPage.ADVANCED -> AdvancedSettings(s, update)
            SettingsPage.ABOUT -> AboutSettings(onLicences)
        }
        if (looks && s != s.withDefaultLook()) ResetLook { update { it.withDefaultLook() } }
    }
}

/** [header] stays in place while the settings scroll under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsFrame(title: String, onBack: () -> Unit, header: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad)) {
            if (header != null) Column(Modifier.padding(PaddingValues(start = 16.dp, end = 16.dp, bottom = 8.dp))) { header() }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp)),
                verticalArrangement = Arrangement.spacedBy(20.dp), content = content,
            )
        }
    }
}

@Composable
private fun ResetLook(onReset: () -> Unit) {
    var asking by remember { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text("Reset the look") }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Reset the look?") },
        text = { Text("Colours, theme, map and buttons go back to how they came. Your other settings stay.") },
        confirmButton = { TextButton(onClick = { asking = false; onReset() }) { Text("Reset") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

private fun durations(vararg minutes: Int): List<Pair<Duration, String>> = minutes.map { m -> m.minutes to if (m == 0) "None" else Format.duration(m.minutes) }

@Composable
private fun RouteSettings(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    SettingsGroup("Avoid when driving") {
        SwitchRow("Tolls", s.avoidTolls) { v -> update { it.copy(avoidTolls = v) } }
        SwitchRow("Motorways", s.avoidMotorways) { v -> update { it.copy(avoidMotorways = v) } }
        SwitchRow("Ferries", s.avoidFerries) { v -> update { it.copy(avoidFerries = v) } }
    }
    SettingsGroup("Your car") {
        SwitchRow("Meets the ULEZ standards", s.ulezCompliantCar, "Most petrol cars from 2006 and diesels from 2015 do") { v -> update { it.copy(ulezCompliantCar = v) } }
        MenuRow("Time to park", durations(0, 3, 5, 10, 15), s.defaultParkingTime, "Added after each drive") { d -> update { it.copy(defaultParkingTime = d) } }
    }
    SettingsGroup("At each stop") {
        MenuRow("Usual stay", durations(0, 5, 15, 30, 60), s.defaultStay, "New stops start with this") { d -> update { it.copy(defaultStay = d) } }
        ChoiceRow(
            "Carry on to the next stop", listOf(Continuation.Auto to "By itself", Continuation.Manual to "When I say"), s.defaultContinuation,
            "For new trips",
        ) { c -> update { it.copy(defaultContinuation = c) } }
    }
    SettingsGroup("When you choose \u201cFastest\u201d") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { FastestChips(s.fastestDefaults) { o -> update { it.copy(fastestDefaults = o) } } }
    }
}

@Composable
private fun NavigationSettings(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    SettingsGroup("Voice") {
        ChoiceRow("Spoken directions", listOf(VoiceMode.ON, VoiceMode.QUIET, VoiceMode.OFF).map { it to voiceLabel(it) }, s.voice) { m -> update { it.withVoice(m) } }
        SwitchRow("Speak countdowns at stops", s.speakCountdowns, "\u201cContinuing to the museum in 2 minutes\u201d") { v -> update { it.copy(speakCountdowns = v) } }
    }
    SettingsGroup("Screen") {
        ChoiceRow("Distances", listOf(DistanceUnits.MILES to "Miles", DistanceUnits.KILOMETERS to "Kilometres"), s.units) { u -> update { it.copy(units = u) } }
        SwitchRow(
            "Keep the screen on", s.keepScreenOn,
            if (s.keepScreenOn) "Whenever Waypoint is open, with or without a route" else "Only while navigating",
        ) { v -> update { it.copy(keepScreenOn = v) } }
    }
}

@Composable
private fun MusicSettings(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    val context = LocalContext.current
    val graph = context.graph
    val access by graph.music.access.collectAsState()
    LaunchedEffect(Unit) { graph.music.refreshAccess() }
    val players = remember { graph.music.installedPlayers() }
    val player = players.firstOrNull { it.packageName == s.defaultMusicPackage }
    var choosing by remember { mutableStateOf(false) }
    SettingsGroup("Player") {
        if (players.isNotEmpty()) {
            MenuRow("Default player", listOf<Pair<String?, String>>(null to "Any") + players.map { it.packageName to it.name }, s.defaultMusicPackage) { p ->
                update { it.copy(defaultMusicPackage = p) }
            }
        }
        OpenRow("Music controls on the map", if (access) "On: they control whatever is playing" else "Off: tap to allow notification access") {
            context.startActivity(MusicController.notificationAccessIntent())
        }
    }
    SettingsGroup("When a trip starts") {
        ChoiceRow(
            "Play", listOf(TripStartMusic.NOTHING to "Nothing", TripStartMusic.RESUME to "What was last on", TripStartMusic.PLAYLIST to "A playlist"), s.tripStartMusic,
        ) { m -> update { it.copy(tripStartMusic = m) } }
        if (s.tripStartMusic == TripStartMusic.PLAYLIST) {
            if (player == null) SettingNote("Choose a default player first: the playlist comes from its library.")
            else OpenRow("Playlist", s.tripStartPlaylist?.takeIf { it.packageName == player.packageName }?.title ?: "None chosen") { choosing = true }
            SettingNote("If a player won't let other apps open its playlists, Waypoint resumes what was last on instead.")
        }
    }
    if (choosing && player != null) {
        PlaylistPicker(
            library = graph.music.library, packageName = player.packageName, playerName = player.name,
            onDismiss = { choosing = false }, onPick = { c -> choosing = false; update { it.copy(tripStartPlaylist = c) } },
        )
    }
}

@Composable
private fun AdvancedSettings(s: AppSettings, update: ((AppSettings) -> AppSettings) -> Unit) {
    val graph = LocalContext.current.graph
    // Your own keys: for your personal build. The Play Store build uses the built-in ones only.
    if (!BuildConfig.STORE_BUILD) SettingsGroup("Your own service keys (optional)") {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            var stadia by remember { mutableStateOf(s.stadiaApiKey) }
            OutlinedTextField(
                stadia, { stadia = it; update { st -> st.copy(stadiaApiKey = it.trim()) } },
                label = { Text("Stadia Maps API key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            var tfl by remember { mutableStateOf(s.tflAppKey) }
            OutlinedTextField(
                tfl, { tfl = it; update { st -> st.copy(tflAppKey = it.trim()) } },
                label = { Text("TfL app key") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
        }
        SettingNote(
            when {
                s.stadiaApiKey.isNotBlank() -> "Routes and search come from Stadia Maps, with your key."
                s.usesStadia -> "Routes and search come from Stadia Maps, built in. No key needed."
                else -> "No key: routes come from the public FOSSGIS server (fair use; can't avoid the charge zone)."
            },
        )
    }
    val calibration by graph.calibration.collectAsState()
    SettingsGroup("Learned drive times") {
        SettingNote("The maps don't know live traffic, so drive times are multiplied by these. Each drive you finish tunes them (in brackets: how many so far).")
        for (area in DriveArea.entries) for (bucket in TimeBucket.entries) {
            val cell = calibration.cell(area, bucket)
            Row(Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) {
                Text("${areaLabel(area)}, ${if (bucket == TimeBucket.WEEKDAY_PEAK) "weekday peaks" else "other times"}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("×%.2f".format(java.util.Locale.UK, cell.factor), style = MaterialTheme.typography.bodyMedium.merge(Numbers))
                Text(" (${cell.samples})", style = MaterialTheme.typography.bodyMedium.merge(Numbers), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextButton(onClick = graph::resetCalibration, modifier = Modifier.padding(horizontal = 4.dp)) { Text("Start learning again") }
    }
    SettingsGroup("Testing") {
        SwitchRow("Simulate driving", s.simulateLocation, "Follow the route without moving") { v -> update { it.copy(simulateLocation = v) } }
        SwitchRow("GPS details on the navigation map", s.showGpsDetails) { v -> update { it.copy(showGpsDetails = v) } }
    }
}

@Composable
private fun AboutSettings(onLicences: () -> Unit) {
    val context = LocalContext.current
    SettingsGroup(null) {
        // The Play version updates through Play: Play doesn't allow apps to update themselves.
        if (BuildConfig.STORE_BUILD) SettingRow("Version", BuildConfig.VERSION_NAME)
        else OpenRow("Get the latest version", "You have ${BuildConfig.VERSION_NAME}. Download the APK and open it to update.") { openUri(context, LATEST_APK_PAGE) }
        OpenRow("Privacy policy") { openUri(context, PRIVACY_POLICY) }
        OpenRow("Open-source licences", onClick = onLicences)
    }
    SettingNote(
        "Maps © OpenStreetMap contributors · tiles OpenFreeMap · routing Valhalla via ${context.graph.routeEndpoint.name} · " +
            "search Photon by komoot · Powered by TfL Open Data · transit elsewhere Transitous · navigation Ferrostar.",
    )
}

private fun areaLabel(a: DriveArea) = when (a) {
    DriveArea.CENTRAL_LONDON -> "Central London"
    DriveArea.LONDON -> "Rest of London"
    DriveArea.ELSEWHERE -> "Elsewhere"
}

/** Waypoint's privacy policy (waypoint/PRIVACY.md), also linked from the Play listing. */
const val PRIVACY_POLICY = "https://github.com/Egotauron/Profile/blob/main/waypoint/PRIVACY.md"

/** The newest Waypoint release (built by .github/workflows/waypoint-apk.yml). */
const val LATEST_APK_PAGE = "https://github.com/Egotauron/Profile/releases/latest"
