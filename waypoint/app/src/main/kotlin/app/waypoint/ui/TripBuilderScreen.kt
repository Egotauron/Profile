@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.waypoint.ui

import app.waypoint.trip.ShortestTrip
import androidx.compose.material.icons.filled.SportsScore
import androidx.compose.foundation.selection.toggleable
import kotlinx.coroutines.delay
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.outlined.Navigation
import androidx.compose.runtime.LaunchedEffect
import app.waypoint.graph
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.material3.LocalContentColor
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import app.waypoint.trip.LatLng
import app.waypoint.trip.Place
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waypoint.trip.Continuation
import app.waypoint.trip.FastestOptions
import app.waypoint.trip.Leg
import app.waypoint.trip.ModeChoice
import app.waypoint.trip.OpenIn
import app.waypoint.trip.Origin
import app.waypoint.trip.Stop
import app.waypoint.trip.TimeConstraint
import app.waypoint.trip.TransitVehicle
import app.waypoint.trip.TravelMode
import app.waypoint.trip.Trip
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@Composable
fun TripBuilderScreen(
    vm: BuilderViewModel,
    dark: Boolean,
    onSearch: (PickTarget) -> Unit,
    onTimeline: () -> Unit,
    onStart: () -> Unit,
    onSaved: () -> Unit,
    onSettings: () -> Unit,
) {
    val trip by vm.trip.collectAsState()
    val planState by vm.plan.collectAsState()
    val here by vm.here.collectAsState()
    val plan = planState.shown
    val start = (trip.origin as? Origin.Fixed)?.place?.latLng ?: here
    var saveDialog by remember { mutableStateOf(false) }

    // Favourites: pins on the map before a route is planned, and Home/Work/your own quick buttons.
    val favourites by vm.favourites.collectAsState()
    var selected by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<FavouriteEdit?>(null) }
    var choosingThird by remember { mutableStateOf(false) }

    // Long-press on the map drops a pin: add it as a stop or start from it.
    var dropped by remember { mutableStateOf<Place?>(null) }
    val scope = rememberCoroutineScope()
    val onLongPress: (LatLng) -> Unit = { point ->
        selected = null
        dropped = BuilderViewModel.droppedPin(point)
        scope.launch {
            val place = vm.placeAt(point)
            if (dropped?.latLng == point) dropped = place
        }
    }
    @Composable
    fun Pin(modifier: Modifier) {
        dropped?.let { place ->
            DroppedPinCard(
                place, modifier,
                onAddStop = { vm.addStopAt(place); dropped = null },
                onStart = { vm.startAt(place); dropped = null },
                onClose = { dropped = null },
                onSave = { editing = FavouriteEdit.New(place); dropped = null },
            )
        }
    }

    // No stops yet: the whole screen is the map, with "Where to?" on top, like Google Maps, and
    // the music, call and centre-on-me buttons on the right as while navigating.
    if (trip.stops.isEmpty()) {
        val context = LocalContext.current
        val controls = rememberMapControls(context.graph.music)
        // Following you (the dot moves every few seconds while this shows); panning stops it.
        var following by remember { mutableStateOf(true) }
        // Drive view (toggled on the map, remembered): like the navigation map, with your position
        // twice a second.
        val settings by context.graph.settings.settings.collectAsState()
        val driveView = settings.driveView
        val heading by vm.heading.collectAsState()
        val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
        LaunchedEffect(lifecycleOwner, driveView) {
            lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                vm.locationUpdates(if (driveView) BuilderViewModel.LIVE_DRIVE_MS else BuilderViewModel.LIVE_DOT_MS).collect {}
            }
        }
        BackHandler(enabled = dropped != null || selected != null) { dropped = null; selected = null }
        val closed by vm.closed.collectAsState()
        LaunchedEffect(closed) { if (closed != null) { delay(UNDO_MS); vm.forgetClosed() } }
        // Top of what's at the bottom (a card, the player), to keep the buttons above it.
        var panelTop by remember { mutableFloatStateOf(Float.NaN) }
        Box(Modifier.fillMaxSize()) {
            TripMap(
                Modifier.fillMaxSize(), trip, null, (trip.origin as? Origin.Fixed)?.place?.latLng, dark, user = here,
                onLongPress = onLongPress, pin = dropped?.latLng,
                favourites = favourites,
                onFavourite = { id -> dropped = null; selected = id },
                onMapTap = { selected = null },
                followUser = following,
                onStopFollowing = { following = false },
                driveView = driveView,
                heading = heading,
            )
            Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = { onSearch(PickTarget.AddStop) },
                    shape = MaterialTheme.shapes.extraLarge,
                    tonalElevation = 3.dp,
                    shadowElevation = 3.dp,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Search, null)
                        Spacer(Modifier.width(12.dp))
                        Text("Where to?", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                MapButton(Icons.Filled.Bookmarks, "Saved", onSaved)
                MapButton(Icons.Filled.Settings, "Settings", onSettings)
            }
            if (settings.showQuickButtons) QuickButtons(
                favourites,
                onGo = vm::directionsTo,
                onSet = { category -> onSearch(PickTarget.Favourite(category)) },
                onChooseThird = { choosingThird = true },
            )
            }
            FloatingRightButtons(panelTop, Modifier.statusBarsPadding().padding(end = 12.dp)) {
                RoundMapButton(
                    if (driveView) "Back to the flat map" else "Drive view",
                    onClick = {
                        val on = !driveView
                        context.graph.settings.update { it.copy(driveView = on) }
                        if (on) following = true
                        android.widget.Toast.makeText(context, if (on) "Drive view" else "Map view", android.widget.Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Icon(
                        if (driveView) Icons.Filled.Navigation else Icons.Outlined.Navigation, null,
                        tint = if (driveView) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
                RoundMapButton(if (following) "Following your position" else "Centre on my position", onClick = { following = true; vm.refreshLocation() }) {
                    Icon(
                        if (following) Icons.Filled.MyLocation else Icons.Filled.LocationSearching, null,
                        tint = if (following) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                    )
                }
                controls.buttons()
            }
            Column(
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)
                    .onGloballyPositioned { panelTop = it.positionInWindow().y },
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val tapped = favourites.firstOrNull { it.id == selected }
                if (dropped != null) {
                    Pin(Modifier)
                } else if (tapped != null) {
                    FavouriteCard(
                        tapped, Modifier,
                        onDirections = { selected = null; vm.directionsTo(tapped) },
                        onEdit = { editing = FavouriteEdit.Existing(tapped) },
                        onClose = { selected = null },
                    )
                }
                controls.panel?.invoke(Modifier.fillMaxWidth())
                closed?.let { UndoBar(if (it.stops.size == 1) "Route closed" else "Trip closed", onUndo = vm::undoClear) }
            }
        }
        editing?.let { edit -> FavouriteEditorFor(edit, vm, favourites) { editing = null } }
        if (choosingThird) ThirdButtonPicker(favourites, onPick = { id -> vm.setQuick(id); choosingThird = false }, onDismiss = { choosingThird = false })
        return
    }

    // A trip: the map fills the screen and the planner is a sheet over it, like Google Maps.
    // Drag it down to see just the route (the summary with Start stays), up for the full planner.
    val density = LocalDensity.current
    val screen = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val sheetMax = screen * 0.66f
    var summaryHeight by remember { mutableStateOf(80.dp) }
    val peek = summaryHeight + SHEET_HANDLE + navBar
    val sheet = rememberBottomSheetScaffoldState(rememberStandardBottomSheetState(initialValue = SheetValue.Expanded))
    // The route is framed in what the sheet leaves visible, once it settles.
    val mapBottom = if (sheet.bottomSheetState.currentValue == SheetValue.Expanded) sheetMax else peek

    LaunchedEffect(Unit) { vm.forgetClosed() }
    // "Leave now" keeps meaning now while the plan is on screen.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                vm.refreshIfStale()
                delay(30_000)
            }
        }
    }
    // Back: the pin, then the sheet down to the route, then the trip (which can be undone).
    BackHandler {
        when {
            dropped != null -> dropped = null
            sheet.bottomSheetState.currentValue == SheetValue.Expanded -> scope.launch { sheet.bottomSheetState.partialExpand() }
            else -> vm.clear()
        }
    }

    BottomSheetScaffold(
        scaffoldState = sheet,
        sheetPeekHeight = peek,
        sheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        sheetDragHandle = {
            Box(Modifier.fillMaxWidth().height(SHEET_HANDLE).semantics { contentDescription = "Drag handle" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).background(MaterialTheme.colorScheme.outlineVariant, CircleShape))
            }
        },
        sheetContent = {
            Column(Modifier.heightIn(max = sheetMax - SHEET_HANDLE)) {
                Box(Modifier.onSizeChanged { summaryHeight = with(density) { it.height.toDp() } }) {
                    SummaryBar(planState, trip, onTimeline, onStart, { vm.replan() })
                }
                LazyColumn(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp + navBar),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item { TripModeBar(vm, trip) }
                    item { StartAndTime(vm, trip, onSearch) }
                    if (ShortestTrip.possible(trip)) item { ShortestTripOption(vm, trip, planState is PlanState.Planning) }
                    else if (trip.stops.size > 2) item { OrderSuggestion(vm, trip, here) }
                    itemsIndexed(trip.stops, key = { _, st -> st.id }) { i, stop ->
                        StopCard(vm, trip, stop, i, plan?.legs?.firstOrNull { it.toStopId == stop.id }, onSearch)
                    }
                    item {
                        FilledTonalButton(
                            onClick = { onSearch(PickTarget.AddStop) },
                            enabled = trip.stops.size < Trip.MAX_STOPS,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Add, null)
                            Spacer(Modifier.width(8.dp))
                            Text(if (trip.stops.size < Trip.MAX_STOPS) "Add stop" else "10 stops is the most a trip can have")
                        }
                    }
                    if (trip.stops.size > 1) item { AtEachStop(vm, trip) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { saveDialog = true }) { Text("Save trip") }
                            TextButton(onClick = vm::clear) { Text("Close trip") }
                        }
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            TripMap(
                Modifier.fillMaxSize(), trip, plan, start, dark, user = here,
                bottomPadding = mapBottom.value.toInt(),
                onLongPress = onLongPress, pin = dropped?.latLng,
            )
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MapButton(Icons.Filled.Close, "Close trip", vm::clear)
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        trip.name?.let { name ->
                            Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp, shadowElevation = 2.dp) {
                                Text(
                                    name, style = MaterialTheme.typography.titleMedium,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    MapButton(Icons.Filled.Bookmarks, "Saved", onSaved)
                    Spacer(Modifier.width(8.dp))
                    MapButton(Icons.Filled.Settings, "Settings", onSettings)
                }
                Pin(Modifier)
            }
        }
        editing?.let { edit -> FavouriteEditorFor(edit, vm, favourites) { editing = null } }
    }

    if (saveDialog) {
        var name by remember { mutableStateOf(trip.name ?: "") }
        AlertDialog(
            onDismissRequest = { saveDialog = false },
            title = { Text("Save trip") },
            text = { OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.save(name); saveDialog = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { saveDialog = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun MapButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 3.dp, shadowElevation = 2.dp) {
        IconButton(onClick = onClick) { Icon(icon, label) }
    }
}

/** Where from, and when: one line, the time as a menu. */
@Composable
private fun StartAndTime(vm: BuilderViewModel, trip: Trip, onSearch: (PickTarget) -> Unit) {
    var picker by remember { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Change the start") { onSearch(PickTarget.Origin) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(Icons.Filled.MyLocation, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 2.dp))
            Column {
                SectionLabel("From")
                Text(
                    when (val o = trip.origin) {
                        Origin.CurrentLocation -> "Current location"
                        is Origin.Fixed -> o.place.label
                    },
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        MenuChip(
            label = when (val t = trip.time) {
                TimeConstraint.LeaveNow -> "Leave now"
                is TimeConstraint.DepartAt -> "Leave ${Format.dayAndClock(t.at)}"
                is TimeConstraint.ArriveBy -> "Arrive ${Format.dayAndClock(t.at)}"
            },
            selected = trip.time != TimeConstraint.LeaveNow,
            icon = Icons.Filled.Schedule,
            options = listOf(MenuOption("Leave now", "now"), MenuOption("Leave at…", "depart"), MenuOption("Arrive by…", "arrive")),
            onPick = { if (it == "now") vm.setTime(TimeConstraint.LeaveNow) else picker = it },
        )
    }
    picker?.let { kind ->
        TimeDialog(
            current = (trip.time as? TimeConstraint.DepartAt)?.at ?: (trip.time as? TimeConstraint.ArriveBy)?.at,
            onDismiss = { picker = null },
            onPick = { at ->
                vm.setTime(if (kind == "depart") TimeConstraint.DepartAt(at) else TimeConstraint.ArriveBy(at))
                picker = null
            },
        )
    }
}

/** Driving to several places: let Waypoint order them for the least driving, and say where to finish. */
@Composable
private fun ShortestTripOption(vm: BuilderViewModel, trip: Trip, planning: Boolean) {
    val result by vm.shortestResult.collectAsState()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (trip.shortest) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 12.dp, top = 6.dp, bottom = 6.dp)) {
            Row(
                Modifier.fillMaxWidth().toggleable(trip.shortest, role = Role.Switch) { vm.setShortest(it) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.Route, null, Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text("Shortest trip", style = MaterialTheme.typography.titleMedium)
                    Text(shortestText(trip, result, planning), style = MaterialTheme.typography.bodySmall)
                }
                Switch(trip.shortest, onCheckedChange = null)
            }
            if (trip.shortest) {
                val end = trip.stops.firstOrNull { it.id == trip.endAt }
                MenuChip(
                    label = "Finish: ${end?.place?.label ?: "anywhere"}",
                    selected = end != null,
                    icon = Icons.Filled.SportsScore,
                    options = listOf(MenuOption<String?>("Anywhere (shortest)", null)) + ShortestTrip.inEnteredOrder(trip).map { MenuOption<String?>(it.place.label, it.id) },
                    onPick = vm::finishAt,
                )
            }
        }
    }
}

internal fun shortestText(trip: Trip, result: ShortestTrip.Result?, planning: Boolean): String = when {
    !trip.shortest -> "Put the stops in the order with the least driving"
    result == null || (planning && result.trip != trip) -> "Working out the best order…"
    !result.byRoad -> "Partly ordered by distance: some drive times weren't available"
    result.saves < 1.minutes -> "Your order was already the shortest"
    else -> "Saves ${Format.duration(result.saves)} of driving"
}

/** Offers a clearly shorter order for the stops; once used, offers the old one back. */
@Composable
private fun OrderSuggestion(vm: BuilderViewModel, trip: Trip, here: LatLng?) {
    var before by remember { mutableStateOf<List<Stop>?>(null) }
    var used by remember { mutableStateOf<List<String>>(emptyList()) }
    val ids = trip.stops.map { it.id }
    val undo = before?.takeIf { used == ids }
    val suggestion = remember(ids, trip.origin, here != null) { vm.shorterOrder() }
    val (text, action) = when {
        undo != null -> "Stops put in a shorter order" to "Undo"
        suggestion != null -> "A different order is about ${(suggestion.saving * 100).toInt()}% shorter, still ending at ${trip.stops.last().place.label}" to "Use it"
        else -> return
    }
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Route, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
            Text(
                text, Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            TextButton(onClick = {
                if (undo != null) {
                    before = null
                    vm.edit { it.copy(stops = undo) }
                } else if (suggestion != null) {
                    before = trip.stops
                    used = suggestion.stops.map { it.id }
                    vm.edit { it.copy(stops = suggestion.stops) }
                }
            }) { Text(action) }
        }
    }
}

/** Picks a day (today and the next 13 days) and a clock time. */
@Composable
private fun TimeDialog(current: Instant?, onDismiss: () -> Unit, onPick: (Instant) -> Unit) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val initial = current?.let { java.time.Instant.ofEpochMilli(it.toEpochMilliseconds()).atZone(zone).toLocalDateTime() }
        ?: java.time.LocalDateTime.now().plusHours(1).withMinute(0)
    var day by remember { mutableStateOf(if (initial.toLocalDate().isBefore(today)) today else initial.toLocalDate()) }
    val state = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = true)
    val chosen = day.atTime(state.hour, state.minute)
    val inPast = chosen.isBefore(java.time.LocalDateTime.now().minusMinutes(1))
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(14) { i ->
                        val d = today.plusDays(i.toLong())
                        FilterChip(
                            selected = d == day,
                            onClick = { day = d },
                            label = {
                                Text(
                                    when (i) {
                                        0 -> "Today"
                                        1 -> "Tomorrow"
                                        else -> d.format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM", java.util.Locale.UK))
                                    },
                                )
                            },
                        )
                    }
                }
                TimePicker(state)
                if (inPast) Text("That time has already passed.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(enabled = !inPast, onClick = {
                onPick(Instant.fromEpochMilliseconds(chosen.atZone(zone).toInstant().toEpochMilli()))
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** How to travel: one mode for every leg, or Fastest with its mode chips (spec §1 "Mode picker"). */
@Composable
private fun TripModeBar(vm: BuilderViewModel, trip: Trip) {
    val mode = trip.defaultMode
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(18.dp)).padding(4.dp).selectableGroup(),
        ) {
            fixedModes.forEach { m ->
                ModeTile(ModeUi.icon(m), ModeUi.shortLabel(m), mode is ModeChoice.Fixed && mode.mode == m, Modifier.weight(1f)) {
                    if ((mode as? ModeChoice.Fixed)?.mode != m) vm.setDefaultMode(ModeChoice.Fixed(m))
                }
            }
            ModeTile(Icons.Filled.Bolt, "Fastest", mode is ModeChoice.Fastest, Modifier.weight(1f)) {
                if (mode !is ModeChoice.Fastest) vm.setDefaultMode(ModeChoice.Fastest(vm.fastestDefaults()))
            }
        }
        if (mode is ModeChoice.Fastest) {
            FastestChips(mode.options) { vm.setDefaultMode(ModeChoice.Fastest(it)) }
        }
        if (mode is ModeChoice.Fixed && mode.mode == TravelMode.TRANSIT) {
            VehicleChips(mode.transit) { vm.setDefaultMode(mode.copy(transit = it)) }
        }
    }
}

@Composable
private fun ModeTile(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val content = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.clip(RoundedCornerShape(14.dp))
            .background(if (selected) MaterialTheme.colorScheme.primary else androidx.compose.ui.graphics.Color.Transparent)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, null, tint = content, modifier = Modifier.size(22.dp))
        Text(label, color = content, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** What happens at every stop, unless a stop says otherwise. */
@Composable
private fun AtEachStop(vm: BuilderViewModel, trip: Trip) {
    var askStay by remember { mutableStateOf(false) }
    if (askStay) {
        StayPrompt(
            title = "Manual at every stop",
            initial = trip.defaultStay.takeIf { it > Duration.ZERO } ?: Continuation.DEFAULT_MANUAL_STAY,
            onDismiss = { askStay = false },
            onPick = { d -> askStay = false; vm.edit { it.copy(defaultContinuation = Continuation.Manual, defaultStay = d) } },
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("At each stop", style = MaterialTheme.typography.bodyLarge)
            Text(
                if (trip.defaultContinuation == Continuation.Auto) "The next leg starts by itself after your stay" else "Waits until you tap Start next leg",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SingleChoiceSegmentedButtonRow {
            listOf(Continuation.Auto to "Auto", Continuation.Manual to "Manual").forEachIndexed { i, (c, label) ->
                SegmentedButton(
                    selected = trip.defaultContinuation == c,
                    onClick = {
                        if (c == Continuation.Manual && trip.defaultContinuation != Continuation.Manual) askStay = true
                        else vm.edit { it.copy(defaultContinuation = c) }
                    },
                    shape = SegmentedButtonDefaults.itemShape(i, 2),
                    icon = {},
                ) { Text(label) }
            }
        }
    }
}

@Composable
fun FastestChips(options: FastestOptions, onChange: (FastestOptions) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(options.walk, { onChange(options.copy(walk = !options.walk)) }, { Text("Walk") })
        for (v in listOf(TransitVehicle.BUS, TransitVehicle.TRAIN, TransitVehicle.SUBWAY, TransitVehicle.TRAM)) {
            val on = v in options.transit
            FilterChip(on, { onChange(options.copy(transit = if (on) options.transit - v else options.transit + v)) }, { Text(ModeUi.vehicleLabel(v)) })
        }
        FilterChip(options.cycle, { onChange(options.copy(cycle = !options.cycle)) }, { Text("Cycling") })
        FilterChip(options.drive, { onChange(options.copy(drive = !options.drive)) }, { Text("Drive") })
    }
    if (options.drive) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Avoid the Congestion Charge zone", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(options.avoidChargeZone, { onChange(options.copy(avoidChargeZone = it)) })
        }
    }
}

@Composable
private fun VehicleChips(selected: Set<TransitVehicle>, onChange: (Set<TransitVehicle>) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (v in listOf(TransitVehicle.BUS, TransitVehicle.TRAIN, TransitVehicle.SUBWAY, TransitVehicle.TRAM)) {
            val on = v in selected
            FilterChip(on, { onChange(if (on) selected - v else selected + v) }, { Text(ModeUi.vehicleLabel(v)) })
        }
    }
}

@Composable
private fun StopCard(vm: BuilderViewModel, trip: Trip, stop: Stop, index: Int, leg: Leg?, onSearch: (PickTarget) -> Unit) {
    val isLast = index == trip.stops.lastIndex
    var menu by remember { mutableStateOf(false) }
    // Options that are set always show; the rest unfold.
    var options by rememberSaveable(stop.id) { mutableStateOf(false) }
    var askStay by remember { mutableStateOf(false) }
    if (askStay) {
        StayPrompt(
            title = "Manual at ${stop.place.label}",
            initial = stop.stay?.takeIf { it > Duration.ZERO } ?: Continuation.DEFAULT_MANUAL_STAY,
            onDismiss = { askStay = false },
            onPick = { d -> askStay = false; vm.setManual(stop.id, d) },
        )
    }
    val context = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StopBadge(index + 1)
                Column(Modifier.weight(1f).clickable(onClickLabel = "Change place") { onSearch(PickTarget.ReplaceStop(stop.id)) }) {
                    Text(stop.place.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    stop.place.address?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Stop options") }
                    DropdownMenu(menu, { menu = false }) {
                        if (index > 0) DropdownMenuItem({ Text("Move up") }, { vm.moveStop(stop.id, -1); menu = false })
                        if (!isLast) DropdownMenuItem({ Text("Move down") }, { vm.moveStop(stop.id, 1); menu = false })
                        DropdownMenuItem({ Text("Change place") }, { onSearch(PickTarget.ReplaceStop(stop.id)); menu = false })
                        DropdownMenuItem({ Text("Save as favourite") }, { vm.favourite(stop.place, stop.arrivalPoint); menu = false })
                        DropdownMenuItem({ Text("Open in Google Maps from here") }, {
                            menu = false
                            val remaining = trip.stops.drop(index).map { OpenIn.Target(it.place.latLng, it.place.label) }
                            openUri(context, OpenIn.googleMaps(null, remaining, leg?.mode ?: TravelMode.DRIVE))
                        })
                        DropdownMenuItem({ Text("Remove") }, { vm.removeStop(stop.id); menu = false }, leadingIcon = { Icon(Icons.Filled.Close, null) })
                    }
                }
            }
            leg?.let { LegLine(it, vm, index) }
            if (leg != null && leg.transitOptions.size > 1) {
                TransitOptions(leg) { route -> vm.updateStop(stop.id) { it.copy(transitRoute = route) } }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (trip.stops.size > 1 && (options || stop.modeToHere != null)) MenuChip(
                    label = "To here: ${modeChoiceLabel(stop.modeToHere)}",
                    selected = stop.modeToHere != null,
                    icon = modeChoiceIcon(stop.modeToHere),
                    options = listOf(MenuOption<ModeChoice?>("Trip default", null)) +
                        fixedModes.map { MenuOption<ModeChoice?>(ModeUi.label(it), ModeChoice.Fixed(it), ModeUi.icon(it)) } +
                        MenuOption<ModeChoice?>("Fastest", ModeChoice.Fastest(vm.fastestDefaults())),
                    onPick = { m -> vm.updateStop(stop.id) { it.copy(modeToHere = m) } },
                )
                if (!isLast) {
                    val c = trip.continuationAt(stop)
                    if (options || stop.continuation != null) FilterChip(
                        selected = c == Continuation.Manual,
                        onClick = {
                            if (c == Continuation.Manual) vm.setContinuation(stop.id, Continuation.Auto) else askStay = true
                        },
                        label = { Text(if (c == Continuation.Manual) "Manual" else "Auto") },
                    )
                    val stay = trip.stayAt(stop)
                    if (options || stay > Duration.ZERO) MenuChip(
                        label = if (stay == Duration.ZERO) "No stay" else "Stay ${Format.duration(stay)}",
                        selected = stop.stay != null,
                        icon = Icons.Filled.Schedule,
                        options = listOf(Duration.ZERO, 5.minutes, 15.minutes, 30.minutes, 60.minutes, 120.minutes).map {
                            MenuOption(if (it == Duration.ZERO) "Straight on" else Format.duration(it), it)
                        },
                        onPick = { d -> vm.updateStop(stop.id) { it.copy(stay = d) } },
                    )
                }
                val mode = trip.modeTo(stop)
                val drives = (mode as? ModeChoice.Fixed)?.mode == TravelMode.DRIVE || (mode as? ModeChoice.Fastest)?.options?.drive == true
                if (drives && (options || stop.arrivalPoint != null)) {
                    FilterChip(
                        selected = stop.arrivalPoint != null,
                        onClick = {
                            if (stop.arrivalPoint != null) vm.updateStop(stop.id) { it.copy(arrivalPoint = null) }
                            else onSearch(PickTarget.CarPark(stop.id))
                        },
                        label = { Text(if (stop.arrivalPoint != null) "Car park set" else "Navigate to car park") },
                        leadingIcon = { Icon(Icons.Filled.LocalParking, null, Modifier.size(18.dp)) },
                    )
                }
                val cycles = (mode as? ModeChoice.Fixed)?.mode == TravelMode.CYCLE || (mode as? ModeChoice.Fastest)?.options?.cycle == true
                if (!isLast && (drives || cycles) && (options || stop.leaveVehicle)) {
                    FilterChip(
                        selected = stop.leaveVehicle,
                        onClick = { vm.updateStop(stop.id) { it.copy(leaveVehicle = !it.leaveVehicle) } },
                        label = { Text(if (drives) "Park here" else "Lock bike here") },
                    )
                }
                if (drives || !isLast || trip.stops.size > 1) {
                    TextButton(onClick = { options = !options }) { Text(if (options) "Fewer options" else "Options") }
                }
            }
        }
    }
}

@Composable
private fun LegLine(leg: Leg, vm: BuilderViewModel, index: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(ModeUi.icon(leg.mode), null, tint = ModeUi.tint(leg.mode), modifier = Modifier.size(18.dp))
            Text(
                buildString {
                    if (leg.chosenByFastest) append("Fastest: ")
                    append(ModeUi.label(leg.mode)).append(" · ").append(Format.duration(leg.duration))
                    append(" · arrive ").append(Format.clock(leg.arriveAt))
                },
                style = MaterialTheme.typography.bodyMedium.merge(Numbers),
            )
        }
        leg.segments.filterIsInstance<app.waypoint.trip.Segment.TransitRide>().takeIf { it.isNotEmpty() }?.let { rides ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { rides.forEach { LineBadge(it.line, it.vehicle) } }
        }
        leg.runnerUp?.let { ru ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${ModeUi.label(ru.mode)} would take ${Format.duration(ru.duration)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { vm.useRunnerUp(index) }) { Text("Use ${ModeUi.label(ru.mode).lowercase()}") }
            }
        }
        leg.warnings.filterNot { ModeUi.isInfo(it) }.forEach { WarningLine(it) }
    }
}

/** The trip in a line, how long and when, with Start. Stays put while a new plan is worked out. */
@Composable
private fun SummaryBar(state: PlanState, trip: Trip, onTimeline: () -> Unit, onStart: () -> Unit, onRetry: () -> Unit) {
    val p = state.shown
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            state is PlanState.Failed -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(if (state.connection) Icons.Filled.CloudOff else Icons.Filled.WarningAmber, null, tint = MaterialTheme.colorScheme.error)
                Column(Modifier.weight(1f)) {
                    Text(state.message, style = MaterialTheme.typography.bodyMedium)
                    if (state.connection) {
                        Text("Tries again by itself when you're back online.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                FilledTonalButton(onClick = onRetry) { Text("Try again") }
            }
            p != null -> {
                val stops = "${p.legs.size} stop${if (p.legs.size == 1) "" else "s"}"
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f).alpha(if (state is PlanState.Planning) 0.5f else 1f)) {
                        Text(
                            Format.duration(p.arriveAt - p.departAt),
                            style = MaterialTheme.typography.headlineMedium.merge(Numbers), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                            color = NavColors.eta(), maxLines = 1,
                        )
                        Text(
                            "${Format.clock(p.departAt)} → ${Format.clock(p.arriveAt)}" + if (p.legs.size > 1) " · $stops" else "",
                            style = MaterialTheme.typography.bodyMedium.merge(Numbers), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                        )
                        p.arriveBySlack?.let { slack ->
                            Text(
                                if (slack.isNegative()) "${Format.duration(-slack)} late" else "Leave by ${Format.clock(p.latestDeparture!!)}",
                                style = MaterialTheme.typography.labelLarge.merge(Numbers),
                                color = if (slack.isNegative()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    FilledTonalIconButton(onClick = onTimeline, modifier = Modifier.size(52.dp)) { Icon(Icons.Filled.Timeline, "Timeline") }
                    Button(onClick = onStart, enabled = state is PlanState.Ready, modifier = Modifier.height(52.dp)) {
                        Icon(Icons.Filled.Navigation, null); Spacer(Modifier.width(6.dp)); Text("Start", style = MaterialTheme.typography.titleMedium)
                    }
                }
                // Always takes its space, so nothing moves while planning.
                if (state is PlanState.Planning) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp)) else Spacer(Modifier.height(3.dp))
                p.allWarnings.filterNot { ModeUi.isInfo(it) }.forEach { WarningLine(it) }
            }
            else -> Row(Modifier.height(56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                Text(if (trip.stops.size == 1) "Finding the way to ${trip.stops.first().place.label}…" else "Planning ${trip.stops.size} stops…", maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** For a few seconds after closing a trip. */
@Composable
internal fun UndoBar(text: String, onUndo: () -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 4.dp) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f), color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onUndo) { Text("Undo", color = MaterialTheme.colorScheme.inversePrimary) }
        }
    }
}

private val SHEET_HANDLE = 24.dp
private const val UNDO_MS = 8_000L

fun openUri(context: android.content.Context, uri: String) {
    runCatching {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        android.widget.Toast.makeText(context, "No app can open that link", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** The long-pressed point: its address, and add it as a stop or start the trip from it. */
@Composable
internal fun DroppedPinCard(
    place: Place,
    modifier: Modifier,
    onAddStop: () -> Unit,
    onStart: () -> Unit,
    onClose: () -> Unit,
    /** Save it as a favourite (on the map before a route is planned). */
    onSave: (() -> Unit)? = null,
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), tonalElevation = 3.dp, shadowElevation = 6.dp) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Place, null, tint = Palette.Warn)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(place.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    place.address?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Remove pin") }
            }
            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAddStop) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add as stop")
                }
                FilledTonalButton(onClick = onStart) { Text("Set as start") }
                onSave?.let { save ->
                    IconButton(onClick = save) { Icon(Icons.Filled.StarBorder, "Save as favourite") }
                }
            }
        }
    }
}
