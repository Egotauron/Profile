package app.waypoint.ui

import app.waypoint.providers.PlaceKind
import app.waypoint.providers.FoundPlace
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material3.FilterChip
import androidx.compose.material.icons.filled.Wc
import androidx.compose.material.icons.filled.LocalParking
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.EvStation
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.layout.heightIn
import androidx.activity.compose.BackHandler
import app.waypoint.trip.runCatchingUnlessCancelled
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waypoint.data.Repository
import app.waypoint.graph
import app.waypoint.trip.Geo
import app.waypoint.trip.LatLng
import app.waypoint.trip.Place
import kotlinx.coroutines.delay

/**
 * Place search (spec §2.1): Photon, debounced to about one request a second, with favourites and
 * recent places first because Photon is weaker than Google on shop and restaurant names.
 */
@Composable
fun SearchScreen(vm: BuilderViewModel, onDone: () -> Unit) {
    val context = LocalContext.current
    val mapHere by vm.here.collectAsState()
    val favourites by vm.favourites.collectAsState()
    val recents by vm.recents.collectAsState()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val target = vm.pickTarget
    // During a trip, near where you've got to.
    val here = remember { if (target == PickTarget.DuringTrip) context.graph.session.state.value.userLocation else null } ?: mapHere

    // One-tap searches: on the way during a trip, else near you; for a car park, near its stop.
    val parkFor = (target as? PickTarget.CarPark)?.let { t -> vm.trip.value.stops.firstOrNull { it.id == t.stopId }?.place?.latLng }
    var kind by rememberSaveable { mutableStateOf(if (parkFor != null) PlaceKind.PARKING else null) }
    var found by remember { mutableStateOf<List<FoundPlace>?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(kind, attempt) {
        found = null
        error = null
        val k = kind ?: return@LaunchedEffect
        keyboard?.hide()
        loading = true
        runCatchingUnlessCancelled {
            when {
                parkFor != null -> context.graph.placesAlong.near(k, parkFor)
                target == PickTarget.DuringTrip -> context.graph.session.findOnTheWay(k)
                else -> context.graph.placesAlong.near(k, here ?: throw IllegalStateException("Waiting for your location."))
            }
        }.onSuccess { found = it }.onFailure { error = it.friendlyMessage() }
        loading = false
    }
    BackHandler(enabled = kind != null && parkFor == null) { kind = null }

    // During a trip the one-tap searches come first; the keyboard would cover them.
    LaunchedEffect(Unit) { if (kind == null && target != PickTarget.DuringTrip) focus.requestFocus() }
    LaunchedEffect(query) {
        if (query.isNotEmpty()) kind = null
        if (query.trim().length < 2) { results = emptyList(); if (kind == null) { error = null; loading = false }; return@LaunchedEffect }
        // Photon's public server asks for about one request a second; with a Stadia key it can be quicker.
        delay(if (context.graph.settings.current.usesStadia) 350 else 800)
        loading = true
        // Typing on cancels this search: not an error, and the next one takes over the spinner.
        runCatchingUnlessCancelled { context.graph.places.search(query, here, 10) }
            .onSuccess { results = it; error = null }
            .onFailure { error = it.friendlyMessage() }
        loading = false
    }
    // Your own places match as you type, before any answer from the network (and without one).
    val mine = remember(query, favourites, recents) { ownMatches(query, favourites, recents) }
    val units = context.graph.settings.current.units

    fun choose(place: Place, arrival: LatLng? = null) {
        vm.pick(place, arrival)
        onDone()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDone) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = {
                    Text(
                        when (target) {
                            PickTarget.Origin -> "Start from…"
                            PickTarget.DuringTrip -> "Add a stop on the way"
                            is PickTarget.CarPark -> "Car park or entrance…"
                            is PickTarget.Favourite -> "Your ${target.category.lowercase()}: search for it…"
                            else -> "Search places and addresses"
                        },
                    )
                },
                singleLine = true,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    when {
                        loading -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                        query.isNotEmpty() -> IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "Clear") }
                    }
                },
                shape = RoundedCornerShape(28.dp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
        }
        if (query.isEmpty() && target !is PickTarget.Favourite && target != PickTarget.Origin) {
            KindChips(if (parkFor != null) listOf(PlaceKind.PARKING) else PlaceKind.entries, kind) { k -> if (kind == k) attempt++ else kind = k }
        }
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            if (target == PickTarget.Origin) item {
                PlaceRow(Icons.Filled.MyLocation, "Current location", null, null) { vm.useCurrentLocationAsOrigin(); onDone() }
            }
            error?.let { item { Text("Couldn't search. $it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) } }
            val k = kind
            if (query.isEmpty() && k != null) {
                foundPlaces(k, found, loading, units, near = if (parkFor != null) "your stop" else "you") { choose(it.place) }
            } else if (query.isBlank()) {
                if (favourites.isNotEmpty()) item { SectionLabel("Favourites", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)) }
                items(favourites, key = { "f" + it.id }) { f ->
                    PlaceRow(categoryIcon(f.category), f.place.label, f.place.address, distanceText(here, f.place.latLng, units)) { choose(f.place, f.arrivalPoint) }
                }
                if (recents.isNotEmpty()) item { SectionLabel("Recent", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)) }
                items(recents, key = { "r" + Repository.placeKey(it) }) { p ->
                    PlaceRow(Icons.Filled.History, p.label, p.address, distanceText(here, p.latLng, units)) { choose(p) }
                }
            } else {
                val favKeys = favourites.map { it.id }.toSet()
                val mineKeys = mine.map { it.key }.toSet()
                items(mine, key = { "m" + it.key }) { m ->
                    PlaceRow(if (m.favourite) categoryIcon(m.category) else Icons.Filled.History, m.place.label, m.place.address, distanceText(here, m.place.latLng, units)) {
                        choose(m.place, m.arrival)
                    }
                }
                items(results.filter { Repository.placeKey(it) !in mineKeys }, key = { "s" + Repository.placeKey(it) }) { p ->
                    val fav = Repository.placeKey(p) in favKeys
                    PlaceRow(
                        Icons.Filled.Place, p.label, p.address, distanceText(here, p.latLng, units),
                        trailing = {
                            IconButton(onClick = { if (fav) vm.unfavourite(Repository.placeKey(p)) else vm.favourite(p) }) {
                                Icon(if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, if (fav) "Remove favourite" else "Add to favourites")
                            }
                        },
                    ) { choose(p) }
                }
                if (results.isEmpty() && mine.isEmpty() && !loading && error == null && query.trim().length > 2) item {
                    Text(
                        "Nothing found for \u201c${query.trim()}\u201d yet. Try the street and town, or hold the map where it is.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            item {
                Text(
                    when {
                        kind != null && query.isEmpty() -> "Places from OpenFreeMap; opening hours aren't known"
                        context.graph.settings.current.usesStadia -> "Search by Stadia Maps"
                        else -> "Search by Photon"
                    } + " · © OpenStreetMap contributors",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

internal fun kindIcon(k: PlaceKind): ImageVector = when (k) {
    PlaceKind.PETROL -> Icons.Filled.LocalGasStation
    PlaceKind.CHARGING -> Icons.Filled.EvStation
    PlaceKind.COFFEE -> Icons.Filled.LocalCafe
    PlaceKind.TOILETS -> Icons.Filled.Wc
    PlaceKind.PARKING -> Icons.Filled.LocalParking
}

/** Petrol, charging, coffee, toilets, parking: one tap each. */
@Composable
internal fun KindChips(kinds: List<PlaceKind>, selected: PlaceKind?, onPick: (PlaceKind) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(kinds, key = { it.name }) { k ->
            FilterChip(
                selected = k == selected, onClick = { onPick(k) },
                label = { Text(k.label, style = MaterialTheme.typography.titleSmall) },
                leadingIcon = { Icon(kindIcon(k), null, Modifier.size(20.dp)) },
                modifier = Modifier.heightIn(min = 44.dp),
            )
        }
    }
}

/** "1.2 mi ahead · 80 yd off route", or how far away it is. */
internal fun whereFound(f: FoundPlace, units: app.waypoint.trip.DistanceUnits): String {
    val ahead = f.ahead ?: return "${Format.distance(f.off, units)} away"
    return "${Format.distance(ahead, units)} ahead" + if (f.off < 40) " · on your route" else " · ${Format.distance(f.off, units)} off route"
}

internal fun LazyListScope.foundPlaces(
    kind: PlaceKind, found: List<FoundPlace>?, loading: Boolean, units: app.waypoint.trip.DistanceUnits, near: String, onPick: (FoundPlace) -> Unit,
) {
    val along = found?.any { it.ahead != null } == true
    if (!found.isNullOrEmpty()) item { SectionLabel(if (along) "${kind.label} on your way" else "${kind.label} near $near", Modifier.padding(start = 16.dp, top = 12.dp, bottom = 4.dp)) }
    items(found.orEmpty(), key = { "k" + Repository.placeKey(it.place) }) { f ->
        PlaceRow(kindIcon(kind), f.place.label, whereFound(f, units), null) { onPick(f) }
    }
    if (found?.isEmpty() == true && !loading) item {
        Text("No ${kind.label.lowercase()} found near $near on the map.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))
    }
}

private fun distanceText(here: LatLng?, p: LatLng, units: app.waypoint.trip.DistanceUnits): String? =
    here?.let { Format.distance(Geo.distanceMeters(it, p), units) }

/** One of your own places in search. */
internal data class OwnMatch(val key: String, val place: Place, val arrival: LatLng?, val favourite: Boolean, val category: String?)

/**
 * Your favourites, then recent places, with every word you typed at the start of a word in their
 * name, address or category ("home", "kings 406"). At most [MAX_OWN], so the network's answers show too.
 */
internal fun ownMatches(query: String, favourites: List<app.waypoint.data.Favourite>, recents: List<Place>): List<OwnMatch> {
    fun words(s: String) = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).lowercase()
        .replace(Regex("\\p{M}+|['\u2019]"), "").split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    val typed = words(query)
    if (typed.isEmpty()) return emptyList()
    fun matches(vararg text: String?): Boolean = text.filterNotNull().flatMap(::words).let { has -> typed.all { t -> has.any { it.startsWith(t) } } }
    val saved = favourites.filter { matches(it.place.label, it.place.address, it.category) }
        .map { OwnMatch(it.id, it.place, it.arrivalPoint, true, it.category) }
    val recent = recents.filter { matches(it.label, it.address) }.map { OwnMatch(Repository.placeKey(it), it, null, false, null) }
    return (saved + recent).distinctBy { it.key }.take(MAX_OWN)
}

private const val MAX_OWN = 4

@Composable
private fun PlaceRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    trailingText: String?,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        trailingText?.let { Text(it, style = MaterialTheme.typography.labelMedium.merge(Numbers), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        trailing?.invoke()
    }
}
