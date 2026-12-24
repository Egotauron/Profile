package app.waypoint.ui

import androidx.compose.material.icons.filled.AddLocationAlt
import kotlin.time.Duration.Companion.hours
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.GpsNotFixed
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.foundation.layout.heightIn
import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waypoint.graph
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.layout.positionInWindow
import androidx.activity.result.contract.ActivityResultContracts
import app.waypoint.music.MusicController
import app.waypoint.session.SegmentUi
import app.waypoint.session.SessionState
import app.waypoint.session.TripControls
import app.waypoint.session.TripSession
import app.waypoint.session.UserAction
import app.waypoint.trip.OpenIn
import app.waypoint.trip.Segment
import app.waypoint.trip.StopWait
import app.waypoint.trip.TripPhase
import androidx.compose.material.icons.filled.Navigation
import com.stadiamaps.ferrostar.maplibreui.runtime.rememberNavigationMapState
import com.stadiamaps.ferrostar.maplibreui.runtime.NavigationCameraMode
import com.stadiamaps.ferrostar.composeui.views.components.InstructionsView
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Clock
import org.maplibre.compose.style.BaseStyle
import androidx.compose.foundation.layout.PaddingValues
import org.maplibre.compose.map.OrnamentOptions
import org.maplibre.compose.map.MapOptions
import com.stadiamaps.ferrostar.maplibreui.routeline.RouteOverlayBuilder
import com.stadiamaps.ferrostar.maplibreui.routeline.BorderedPolyline
import com.stadiamaps.ferrostar.maplibreui.NavigationMapPuckStyle
import com.stadiamaps.ferrostar.maplibreui.NavigationMapView
import kotlinx.coroutines.delay

@Composable
fun NavigationScreen(
    session: TripSession, music: MusicController, dark: Boolean, onTimeline: () -> Unit, onExit: () -> Unit, onFinished: () -> Unit = onExit,
    /** Find another stop; the place comes back as [adding]. */
    onAddStop: () -> Unit = {},
    adding: AddingStop? = null,
    onAdded: () -> Unit = {},
) {
    val state by session.state.collectAsState()
    var confirmEnd by remember { mutableStateOf(false) }
    val plan = state.plan

    if (plan == null) {
        LaunchedEffect(Unit) { onExit() }
        return
    }
    if (state.phase is TripPhase.Finished) {
        TripComplete(state, onDone = { session.endTrip(); onFinished() })
        return
    }

    val context = LocalContext.current
    val units = context.graph.settings.current.units
    val voiceMode by session.voice.mode.collectAsState()

    // The screen stays on while you navigate.
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // Back asks before ending the trip, rather than leaving it running out of sight.
    BackHandler { confirmEnd = true }
    val controls = rememberMapControls(music)

    // Top of the bottom panels, so the buttons on the right can stay clear of them.
    var panelTop by remember { mutableFloatStateOf(Float.NaN) }

    /** Sound, music and calls, on the right like Google Maps. */
    // Following you on the map (see FollowCamera); panning stops it, the recentre button restarts it.
    var following by remember { mutableStateOf(true) }

    @Composable
    fun BoxScope.RightButtons(modifier: Modifier) {
        FloatingRightButtons(panelTop, modifier) {
            if (!following && state.segment is SegmentUi.Guiding) {
                RoundMapButton("Follow my position", onClick = { following = true }) { Icon(Icons.Filled.Navigation, null) }
            }
            SoundButton(voiceMode) {
                val now = session.cycleVoice()
                android.widget.Toast.makeText(
                    context,
                    when (now) {
                        app.waypoint.session.VoiceMode.ON -> "Voice on"
                        app.waypoint.session.VoiceMode.QUIET -> "Voice: road changes only"
                        app.waypoint.session.VoiceMode.OFF -> "Voice off"
                    },
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
            if (state.stopCount < app.waypoint.trip.Trip.MAX_STOPS) {
                RoundMapButton("Add a stop", onClick = onAddStop) { Icon(Icons.Filled.AddLocationAlt, null) }
            }
            controls.buttons()
        }
    }

    /**
     * What floats above the sheet: a message, the transit step strip, a card, the street name.
     * During guidance it floats over the map rather than being part of Ferrostar's bottom view, so
     * it appearing or changing height never moves the map.
     */
    @Composable
    fun FloatingStack(modifier: Modifier, roadName: String?, card: (@Composable () -> Unit)?) {
        Column(
            modifier.fillMaxWidth().onGloballyPositioned { panelTop = it.positionInWindow().y },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GpsNotice(state.gps)
            state.message?.let { msg ->
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
                    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(msg, color = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = session::dismissMessage) { Text("OK", color = MaterialTheme.colorScheme.inversePrimary) }
                    }
                }
            }
            val leg = state.legIndex?.let { plan.legs.getOrNull(it) }
            if (state.atStop == null && leg != null && leg.hasSteps()) LegSteps(leg, state.segmentIndex, state.stopName)
            card?.invoke()
            roadName?.takeIf { it.isNotBlank() }?.let { RoadNamePill(it) }
        }
    }

    /**
     * The bottom of the screen: the ETA sheet, or in its place the live call, the WhatsApp
     * contacts or the music player (the buttons on the right switch them). Same size whatever
     * shows, so nothing else moves.
     */
    @Composable
    fun Sheet(info: SheetInfo) {
        val widget = controls.panel
        BottomSlot(
            sheet = { NavSheet(info, units, onEnd = { confirmEnd = true }) { open, close -> TripMenu(open, close, state, onTimeline, onAddStop, session::skipCurrentStop) } },
            widget = widget,
        )
    }

    val gpsLine by session.gpsDetails.collectAsState()

    // During guidance: where the bottom slot starts (window pixels), to keep you above it.
    var sheetTop by remember { mutableFloatStateOf(Float.NaN) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val windowHeight = with(density) { androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() }

    val seg = state.segment
    if (seg is SegmentUi.Guiding && state.atStop == null) {
        val mapState = rememberNavigationMapState(initialCameraMode = NavigationCameraMode.FREE)
        val ui by session.mapViewModel.navigationUiState.collectAsState()
        val settings by context.graph.settings.settings.collectAsState(context.graph.settings.current)
        val sheetTopDp = if (sheetTop.isNaN()) null else with(density) { sheetTop.toDp() }
        LaunchedEffect(Unit) { following = true }
        FollowCamera(
            state = mapState,
            following = following,
            onStopFollowing = { following = false },
            here = ui.location,
            mode = seg.mode,
            tilted = settings.tiltedMap,
            aboveY = sheetTopDp,
        )
        val look = LocalLook.current
        val routeLine = remember(look.route, look.routeWidth) {
            RouteOverlayBuilder(navigationPath = { u -> u.routeGeometry?.let { BorderedPolyline(points = it, color = look.route, lineWidth = look.guidedWidth) } })
        }
        // Ferrostar's map only. The banner, buttons and bottom slot are Waypoint's: Ferrostar's
        // own navigation screen adds a centre button that fights the follow camera.
        Box(Modifier.fillMaxSize()) {
            NavigationMapView(
                baseStyle = BaseStyle.Uri(look.mapUrl),
                navigationMapState = mapState,
                uiState = ui,
                mapOptions = MapOptions(
                    ornamentOptions = OrnamentOptions(
                        isLogoEnabled = false,
                        isAttributionEnabled = true,
                        isCompassEnabled = false,
                        isScaleBarEnabled = false,
                        // "© OpenStreetMap contributors" stays visible above the bottom slot.
                        padding = PaddingValues(bottom = sheetTopDp?.let { windowHeight - it } ?: 160.dp),
                    ),
                ),
                routeOverlayBuilder = routeLine,
                locationPuckStyle = NavigationMapPuckStyle(
                    dotFillColorCurrentLocation = look.marker, dotFillColorOldLocation = look.marker, bearingColor = look.pointer, dotRadius = look.guidedDot,
                ),
            ) { _ ->
                // Ferrostar draws the segment being guided; this adds the rest of the trip.
                TripLayers(plan.trip, plan, null, dark, fromLeg = state.legIndex ?: 0, afterSegment = state.segmentIndex)
            }
            ui.visualInstruction?.let { instruction ->
                InstructionsView(
                    instructions = instruction,
                    distanceToNextManeuver = ui.progress?.distanceToNextManeuver,
                    modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                    theme = WaypointNavTheme.instructionRowTheme,
                    remainingSteps = ui.remainingSteps,
                )
            }
            gpsLine?.let { line ->
                Surface(
                    Modifier.align(Alignment.CenterStart).padding(start = 8.dp).widthIn(max = 220.dp),
                    shape = RoundedCornerShape(8.dp), color = Color(0xCC000000),
                ) { Text(line, color = Color.White, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(6.dp)) }
            }
            RightButtons(Modifier.statusBarsPadding().padding(end = 12.dp))
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FloatingStack(Modifier, roadName = ui.currentStepRoadName, card = null)
                Box(Modifier.onGloballyPositioned { sheetTop = it.positionInWindow().y }) {
                    Sheet(sheetInfo(state, ui.progress?.durationRemaining?.seconds, ui.progress?.distanceRemaining))
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            val focus = state.legIndex ?: state.atStop?.let { it.stopIndex + 1 }?.takeIf { it < plan.legs.size }
            TripMap(
                Modifier.fillMaxSize(), plan.trip, plan, plan.start, dark, user = state.userLocation, focusLeg = focus, bottomPadding = 260,
                fromLeg = focus ?: 0, afterSegment = if (state.legIndex != null) state.segmentIndex - 1 else -1,
            )
            RightButtons(Modifier.statusBarsPadding().padding(end = 12.dp))
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
            FloatingStack(
                Modifier,
                roadName = null,
                card = when {
                    state.atStop != null -> ({ ArrivalCard(session, state) })
                    seg is SegmentUi.TransitWait -> ({ TransitWaitCard(session, seg) })
                    seg is SegmentUi.TransitRide -> ({ TransitRideCard(session, seg) })
                    seg is SegmentUi.Stuck -> ({ StuckCard(session, seg) })
                    seg is SegmentUi.Preparing -> ({
                        InfoCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.size(12.dp))
                                Text(seg.text)
                            }
                        }
                    })
                    else -> null
                },
            )
            Sheet(sheetInfo(state, null, null))
            }
        }
    }

    if (adding != null) {
        val stop = remember(adding) { app.waypoint.trip.Stop(java.util.UUID.randomUUID().toString(), adding.place, arrivalPoint = adding.arrivalPoint) }
        val first = state.insertPoints.first
        AddStopSheet(
            adding,
            // The next stop is only "next" when it can still be changed (not from a moving bus).
            insertChoices(state.insertPoints, plan.trip.stops.map { it.place.label }, nextIndex = if (seg is SegmentUi.TransitRide) -1 else first),
            extra = { c -> session.extraTime(stop, c.at) },
            onPick = { c -> session.addStop(stop, c.at); onAdded() },
            onDismiss = onAdded,
        )
    }

    if (confirmEnd) {
        AlertDialog(
            onDismissRequest = { confirmEnd = false },
            title = { Text("End this trip?") },
            text = { Text("Guidance stops. The trip stays in the builder.") },
            confirmButton = { TextButton(onClick = { confirmEnd = false; session.endTrip(); onExit() }) { Text("End trip") } },
            dismissButton = { TextButton(onClick = { confirmEnd = false }) { Text("Keep going") } },
        )
    }
}

/**
 * The sheet's numbers: time and distance to the next stop, its arrival time, and the trip's end.
 * [segmentLeft] is Ferrostar's time left on the step being guided; the steps after it (the bus,
 * the walk from the stop) are added so the sheet shows when you reach the stop, not the bus stop.
 */
private fun sheetInfo(state: SessionState, segmentLeft: kotlin.time.Duration?, distanceMeters: Double?): SheetInfo {
    val plan = state.plan
    val nowT = Clock.System.now()
    val leg = state.legIndex?.let { plan?.legs?.getOrNull(it) }
    val arriveAt = when {
        state.atStop != null || leg == null -> null
        else -> {
            val here = leg.segments.getOrNull(state.segmentIndex)
            val currentEnds = when {
                segmentLeft != null -> nowT + segmentLeft
                here is Segment.TransitRide -> maxOf(nowT, here.arriveAt)
                else -> null
            }
            currentEnds?.let { legArrival(leg, state.segmentIndex, it) } ?: maxOf(nowT, leg.arriveAt)
        }
    }
    // Ferrostar's distance is for this step only, so it's shown only when nothing else follows.
    val lastStep = leg != null && leg.segments.drop(state.segmentIndex + 1).all { it is Segment.Park }
    return SheetInfo(
        remaining = arriveAt?.let { it - nowT },
        distanceMeters = if (arriveAt != null && lastStep) distanceMeters else null,
        arriveAt = arriveAt,
        stopNumber = state.stopNumber,
        stopCount = state.stopCount,
        stopName = state.stopName,
        tripEndsAt = plan?.arriveAt,
    )
}

/** The sheet's menu: timeline, open the remaining stops in another app, end the trip. */
@Composable
private fun TripMenu(
    open: Boolean, close: () -> Unit, state: SessionState, onTimeline: () -> Unit, onAddStop: () -> Unit, onSkip: () -> Unit,
) {
    val context = LocalContext.current
    DropdownMenu(open, close) {
        if (state.stopCount < app.waypoint.trip.Trip.MAX_STOPS) DropdownMenuItem({ Text("Add a stop") }, { close(); onAddStop() })
        if (state.canSkipCurrent) {
            DropdownMenuItem({ Text("Skip ${state.stopName}", maxLines = 1, overflow = TextOverflow.Ellipsis) }, { close(); onSkip() })
        }
        DropdownMenuItem({ Text("Timeline") }, { close(); onTimeline() })
        remainingTargets(state).takeIf { it.isNotEmpty() }?.let { remaining ->
            val mode = state.plan?.legs?.getOrNull(state.stopNumber - 1)?.mode ?: app.waypoint.trip.TravelMode.DRIVE
            DropdownMenuItem({ Text("Open in Google Maps") }, { close(); openUri(context, OpenIn.googleMaps(state.userLocation, remaining, mode)) })
            DropdownMenuItem({ Text("Open in OsmAnd") }, { close(); openUri(context, OpenIn.osmAndAllStops(remaining, mode)) })
            DropdownMenuItem({ Text("Open in Organic Maps (next stop)") }, { close(); openUri(context, OpenIn.organicMaps(state.userLocation, remaining.first(), mode)) })
        }
    }
}

private fun remainingTargets(state: SessionState): List<OpenIn.Target> {
    val plan = state.plan ?: return emptyList()
    val from = when (val p = state.phase) {
        is TripPhase.OnLeg -> p.legIndex
        is TripPhase.AtStop -> p.stopIndex + 1
        else -> 0
    }
    return plan.trip.stops.drop(from).map { OpenIn.Target(it.place.latLng, it.place.label) }
}

/** Long-press on the music button: choose the player it opens. */
@Composable
internal fun PlayerPicker(music: MusicController, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val players = remember { music.installedPlayers() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Default music player") },
        text = {
            Column {
                players.forEach { p ->
                    TextButton(onClick = {
                        context.graph.settings.update { it.copy(defaultMusicPackage = p.packageName) }
                        onDismiss()
                    }) { Text(p.name) }
                }
                if (players.isEmpty()) Text("No music apps found.")
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
internal fun MusicAccessDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Music and calls on the map") },
        text = {
            Text(
                "To show what's playing with previous, play/pause and next, and to show calls with their answer and " +
                    "hang-up buttons, Waypoint needs notification access. It only reads your player and call " +
                    "notifications; nothing is stored or leaves the phone.\n\n" +
                    "If the switch is greyed out: App info → ⋮ → Allow restricted settings, then try again.",
            )
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); context.startActivity(MusicController.notificationAccessIntent()) }) { Text("Open settings") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Not now") } },
    )
}

@Composable
internal fun InfoCard(content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}

/** Arrival card (spec §4.2): countdown (Auto) or Start next leg / Skip next stop (Manual). */
@Composable
internal fun ArrivalCard(session: TripControls, state: SessionState) {
    val at = state.atStop ?: return
    val plan = state.plan ?: return
    val stop = plan.trip.stops[at.stopIndex]
    val nextLeg = plan.legs.getOrNull(at.stopIndex + 1)
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
            Text("Arrived at ${stop.place.label}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (nextLeg != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(ModeUi.icon(nextLeg.mode), null, tint = ModeUi.tint(nextLeg.mode))
                Column(Modifier.weight(1f)) {
                    Text("Next: ${state.nextStopName}", style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${ModeUi.label(nextLeg.mode)} · ${Format.duration(nextLeg.duration)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                (at.wait as? StopWait.Countdown)?.let { w ->
                    // Labelled: "12:30" alone reads as a time of day.
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Starts in", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            Format.countdown(state.countdownLeft ?: (w.until - Clock.System.now())),
                            style = MaterialTheme.typography.headlineMedium.merge(Numbers), fontWeight = FontWeight.Bold, color = NavColors.eta(),
                        )
                    }
                }
            }
        }
        when (at.wait) {
            is StopWait.Countdown -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = session::startNextLeg, Modifier.weight(1f)) { Text("Start now") }
                    OutlinedButton(onClick = session::pauseCountdown, Modifier.weight(1f)) { Text("Pause") }
                }
            }
            StopWait.ForYou -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = session::startNextLeg, Modifier.weight(1f)) { Text("Start next leg") }
                if (plan.legs.size > at.stopIndex + 2) {
                    OutlinedButton(onClick = session::skipNextStop, Modifier.weight(1f)) { Text("Skip next stop") }
                }
            }
        }
    }
}

/** Over the map while guiding, when your position can't be trusted. */
@Composable
internal fun GpsNotice(gps: app.waypoint.session.GpsStatus) {
    if (gps == app.waypoint.session.GpsStatus.OK) return
    val context = LocalContext.current
    val off = gps == app.waypoint.session.GpsStatus.OFF
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.tertiaryContainer, shadowElevation = 4.dp) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (off) Icons.Filled.LocationOff else Icons.Filled.GpsNotFixed, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Text(
                if (off) "Location is switched off" else "Searching for GPS… the map shows where you last were",
                Modifier.weight(1f).padding(horizontal = 12.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            if (off) {
                TextButton(onClick = {
                    runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }) { Text("Turn on") }
            }
        }
    }
}

/** A part of the trip that couldn't start; it's tried again by itself. */
@Composable
internal fun StuckCard(session: TripControls, seg: SegmentUi.Stuck) {
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.CloudOff, null, tint = MaterialTheme.colorScheme.error)
            Text("Couldn't get this part's route", style = MaterialTheme.typography.titleMedium)
        }
        Text("${seg.text} Waypoint keeps trying.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = { session.confirm(UserAction.RETRY) }, Modifier.fillMaxWidth()) { Text("Try now") }
    }
}

@Composable
internal fun TransitWaitCard(session: TripControls, seg: SegmentUi.TransitWait) {
    val ride = seg.ride
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LineBadge(ride.line, ride.vehicle)
            Text("to ${ride.headsign}", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("Board at ${ride.board.name} · ${Format.clock(ride.departAt)}", style = MaterialTheme.typography.bodyMedium.merge(Numbers))
        if (seg.arrivals.isNotEmpty()) {
            val now = Clock.System.now()
            Text(
                "Live: " + seg.arrivals.joinToString(" · ") { a ->
                    val m = (a.expected - now).inWholeMinutes
                    if (m <= 0) "due" else "$m min"
                },
                style = MaterialTheme.typography.titleSmall.merge(Numbers), color = MaterialTheme.colorScheme.primary,
            )
        }
        Text("Get off at ${ride.alight.name} · ${Format.clock(ride.arriveAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = { session.confirm(UserAction.ON_BOARD) }, Modifier.fillMaxWidth()) { Text("I'm on board") }
        Text(
            if (app.waypoint.trip.London.inGreaterLondon(ride.board.latLng)) "Powered by TfL Open Data" else "Timetables from Transitous",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun TransitRideCard(session: TripControls, seg: SegmentUi.TransitRide) {
    val ride = seg.ride
    InfoCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LineBadge(ride.line, ride.vehicle)
            Text("to ${ride.headsign}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (seg.getOffNext) {
            Text("Get off at the next stop", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
        }
        Text("Get off at ${ride.alight.name} · ${Format.clock(ride.arriveAt)}", style = MaterialTheme.typography.titleMedium.merge(Numbers))
        OutlinedButton(onClick = { session.confirm(UserAction.OFF_VEHICLE) }, Modifier.fillMaxWidth()) { Text("I'm off") }
        Text(
            if (app.waypoint.trip.London.inGreaterLondon(ride.board.latLng)) "Powered by TfL Open Data" else "Timetables from Transitous",
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun TripComplete(state: SessionState, onDone: () -> Unit) {
    val plan = state.plan ?: return
    Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Trip complete", style = MaterialTheme.typography.headlineSmall)
            Text(
                plan.trip.stops.last().place.label,
                style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            val ended = (state.phase as? TripPhase.Finished)?.at
            Text(
                listOfNotNull(
                    ended?.let { "Arrived ${Format.clock(it)}" },
                    "${plan.legs.size} stops".takeIf { plan.legs.size > 1 },
                    ended?.takeIf { it > plan.departAt && it - plan.departAt < 24.hours }?.let { Format.duration(it - plan.departAt) },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium.merge(Numbers), color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val drives = plan.legs.flatMap { it.segments }.filterIsInstance<Segment.Drive>()
            if (drives.isNotEmpty()) {
                Text(
                    "Your drive time will make the next ETAs better.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            Button(onClick = onDone) { Text("Done") }
        }
    }
}
