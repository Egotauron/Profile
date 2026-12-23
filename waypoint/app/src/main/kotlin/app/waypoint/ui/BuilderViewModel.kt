package app.waypoint.ui

import app.waypoint.trip.ShortestTrip
import android.app.Application
import androidx.lifecycle.SavedStateHandle
import app.waypoint.data.online
import app.waypoint.trip.Geo
import app.waypoint.trip.StopOrder
import app.waypoint.trip.isServiceUnreachable
import app.waypoint.trip.runCatchingUnlessCancelled
import kotlinx.serialization.json.Json
import kotlin.time.Duration.Companion.minutes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.waypoint.data.Favourite
import app.waypoint.data.Preset
import app.waypoint.graph
import app.waypoint.session.currentLocation
import app.waypoint.trip.Continuation
import app.waypoint.trip.LatLng
import app.waypoint.trip.ModeChoice
import app.waypoint.trip.Origin
import app.waypoint.trip.Place
import app.waypoint.trip.Plan
import app.waypoint.trip.Stop
import app.waypoint.trip.TimeConstraint
import app.waypoint.trip.TravelMode
import app.waypoint.trip.Trip
import java.util.UUID
import kotlin.time.Clock
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.map
import app.waypoint.session.toLatLng
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface PlanState {
    data object Empty : PlanState
    /** Working it out; [previous] stays on screen meanwhile. */
    data class Planning(val previous: Plan? = null) : PlanState
    data class Ready(val plan: Plan) : PlanState
    /** [connection]: for want of a connection, so it's tried again when there is one. */
    data class Failed(val message: String, val connection: Boolean = false) : PlanState

    /** The plan to show: the current one, or the last one while it's being updated. */
    val shown: Plan? get() = when (this) {
        is Ready -> plan
        is Planning -> previous
        else -> null
    }
}

/** Where a picked place goes. */
sealed interface PickTarget {
    data object AddStop : PickTarget
    data object Origin : PickTarget
    data class ReplaceStop(val stopId: String) : PickTarget
    data class CarPark(val stopId: String) : PickTarget

    /** Another stop for the trip that's running; you're asked when to go there. */
    data object DuringTrip : PickTarget

    /** Choosing the place for a favourite category (setting Home or Work). */
    data class Favourite(val category: String) : PickTarget
}

/** The trip builder (spec §6.1). Re-plans about a second after you stop editing. */
@OptIn(FlowPreview::class)
class BuilderViewModel @JvmOverloads constructor(
    app: Application,
    /** Keeps the trip being planned when Android closes the app in the background (null in tests). */
    private val saved: SavedStateHandle? = null,
) : AndroidViewModel(app) {
    private val graph = app.graph

    private val json = Json { ignoreUnknownKeys = true }
    private val _trip = MutableStateFlow(draft() ?: blankTrip())
    val trip: StateFlow<Trip> = _trip.asStateFlow()

    private val _plan = MutableStateFlow<PlanState>(PlanState.Empty)
    val plan: StateFlow<PlanState> = _plan.asStateFlow()

    private val _here = MutableStateFlow<LatLng?>(null)
    val here: StateFlow<LatLng?> = _here.asStateFlow()

    /** Your direction of travel (degrees from north) while moving; kept while you stand still. */
    private val _heading = MutableStateFlow<Double?>(null)
    val heading: StateFlow<Double?> = _heading.asStateFlow()

    var pickTarget: PickTarget = PickTarget.AddStop

    val favourites: StateFlow<List<Favourite>> = graph.repo.favourites.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val recents: StateFlow<List<Place>> = graph.repo.recents.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val savedTrips: StateFlow<List<Trip>> = graph.repo.savedTrips.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val presets: StateFlow<List<Preset>> = graph.repo.presets.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private var planJob: Job? = null

    /** Screenshot tests: show this trip and plan without asking any service. */
    private var previewOnly = false

    @androidx.annotation.VisibleForTesting
    internal fun showForPreview(trip: Trip, plan: Plan?, here: LatLng?, heading: Double? = null) {
        previewOnly = true
        planJob?.cancel()
        _here.value = here
        _heading.value = heading
        _trip.value = trip
        _plan.value = plan?.let { PlanState.Ready(it) } ?: PlanState.Empty
    }

    init {
        refreshLocation()
        viewModelScope.launch {
            _trip.drop(1).distinctUntilChanged().debounce(EDIT_PAUSE_MS).collect { if (it != settled) replan() }
        }
        viewModelScope.launch { _trip.collect { t -> saved?.set(DRAFT, json.encodeToString(Trip.serializer(), t)) } }
        if (_trip.value.stops.isNotEmpty()) replan()
        // Planning failed for want of a connection: try again as soon as there is one.
        viewModelScope.launch {
            app.online().drop(1).collect { online -> if (online && (_plan.value as? PlanState.Failed)?.connection == true) replan() }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun showStateForPreview(state: PlanState) {
        _plan.value = state
    }

    private fun draft(): Trip? = saved?.get<String>(DRAFT)?.let { runCatching { json.decodeFromString(Trip.serializer(), it) }.getOrNull() }

    private fun blankTrip(): Trip {
        val s = graph.settings.current
        return Trip(
            id = UUID.randomUUID().toString(),
            defaultMode = ModeChoice.Fixed(TravelMode.DRIVE),
            defaultContinuation = s.defaultContinuation,
            defaultStay = s.defaultStay,
        )
    }

    /**
     * Your position (and direction) as it changes, while collected: every few seconds for the
     * map's dot before a route is planned, twice a second ([LIVE_DRIVE_MS]) in drive view.
     */
    fun locationUpdates(intervalMs: Long = LIVE_DOT_MS): kotlinx.coroutines.flow.Flow<LatLng> =
        app.waypoint.session.GpsLocationProvider(getApplication()).locationUpdates(intervalMs)
            .onEach { if (!previewOnly) _heading.value = travelHeading(_heading.value, it.hasBearing(), it.bearing.toDouble(), it.speed.toDouble()) }
            .map { it.toLatLng() }
            .onEach { if (!previewOnly) _here.value = it }

    fun refreshLocation() {
        if (previewOnly) return
        viewModelScope.launch { getApplication<Application>().currentLocation()?.let { _here.value = it } }
    }

    /**
     * Plans the trip. The plan on screen stays (marked as being updated) until the new one is
     * ready. [quiet]: only keeping it current, so nothing shows and a failure changes nothing.
     */
    fun replan(quiet: Boolean = false) {
        if (previewOnly) return
        planJob?.cancel()
        settled = null
        val trip = _trip.value
        if (trip.stops.isEmpty()) {
            _plan.value = PlanState.Empty
            graph.session.preparedPlan.value = null
            return
        }
        val previous = _plan.value.shown
        planJob = viewModelScope.launch {
            if (!quiet) _plan.value = PlanState.Planning(previous)
            val start = when (val o = trip.origin) {
                is Origin.Fixed -> o.place.latLng
                Origin.CurrentLocation -> {
                    val here = getApplication<Application>().currentLocation()?.also { _here.value = it } ?: _here.value
                    // Hardly moved: keep the same start, so unchanged legs aren't asked for (or redrawn) again.
                    previous?.takeIf { it.trip.origin == Origin.CurrentLocation }?.start
                        ?.takeIf { here != null && Geo.distanceMeters(it, here) < SAME_SPOT_M } ?: here
                }
            }
            if (start == null) {
                if (!quiet) _plan.value = PlanState.Failed("Waiting for your location. Allow location access or choose a start.")
                return@launch
            }
            runCatchingUnlessCancelled { graph.planner().plan(shortestIfAsked(trip, start), start, Clock.System.now()) }
                .onSuccess { plan ->
                    graph.session.preparedPlan.value = plan
                    _plan.value = PlanState.Ready(plan)
                }
                .onFailure { e ->
                    if (!quiet) _plan.value = PlanState.Failed("Couldn't plan this trip. ${e.friendlyMessage()}", connection = e.isServiceUnreachable())
                }
        }
    }

    /** A trip this planned itself (its stops put in order), so it isn't planned a second time for that. */
    private var settled: Trip? = null

    private val _shortest = MutableStateFlow<ShortestTrip.Result?>(null)

    /** What "Shortest trip" did, while it's on. */
    val shortestResult: StateFlow<ShortestTrip.Result?> = _shortest.asStateFlow()

    private suspend fun shortestIfAsked(trip: Trip, start: LatLng): Trip {
        if (!trip.shortest || !ShortestTrip.possible(trip)) {
            _shortest.value = null
            return trip
        }
        val result = ShortestTrip.order(trip, start, graph.routes().driveTimes(graph.settings.current.plannerSettings().routeOptions))
        settled = result.trip
        _trip.compareAndSet(trip, result.trip)
        _shortest.value = result
        return result.trip
    }

    fun setShortest(on: Boolean) = edit { if (on) ShortestTrip.turnOn(it) else ShortestTrip.turnOff(it) }

    /** With "Shortest trip": finish at this stop, or anywhere (null). */
    fun finishAt(stopId: String?) = edit { it.copy(endAt = stopId) }

    /**
     * Called while the plan is on screen: "Leave now" means now, so a plan more than a couple of
     * minutes old is worked out again (times, the next bus, where you are).
     */
    fun refreshIfStale() {
        val plan = (_plan.value as? PlanState.Ready)?.plan ?: return
        if (_trip.value.time == TimeConstraint.LeaveNow && Clock.System.now() - plan.plannedAt > STALE_AFTER) replan(quiet = true)
    }

    // ---- Editing ------------------------------------------------------------------------------

    fun edit(change: (Trip) -> Trip) = _trip.update(change)

    fun pick(place: Place, arrivalPoint: LatLng? = null) {
        viewModelScope.launch { graph.repo.touchRecent(place) }
        when (val target = pickTarget) {
            PickTarget.AddStop -> edit { t ->
                if (t.stops.size >= Trip.MAX_STOPS) t
                else t.copy(stops = t.stops + Stop(UUID.randomUUID().toString(), place, arrivalPoint = arrivalPoint))
            }
            PickTarget.Origin -> edit { it.copy(origin = Origin.Fixed(place)) }
            is PickTarget.ReplaceStop -> updateStop(target.stopId) { it.copy(place = place, arrivalPoint = arrivalPoint ?: it.arrivalPoint) }
            is PickTarget.CarPark -> updateStop(target.stopId) { it.copy(arrivalPoint = place.latLng) }
            is PickTarget.Favourite -> favourite(place, arrivalPoint, target.category)
            PickTarget.DuringTrip -> _adding.value = AddingStop(place, arrivalPoint)
        }
    }

    private val _adding = MutableStateFlow<AddingStop?>(null)

    /** The place just found for the running trip, until you say when to go there. */
    val adding: StateFlow<AddingStop?> = _adding.asStateFlow()

    fun doneAdding() {
        _adding.value = null
    }

    /** Stops added or skipped on the way are changed in the planner's copy of the trip too. */
    fun followRunning(running: Trip) = _trip.update { if (it.id == running.id && it.stops != running.stops) it.copy(stops = running.stops, shortest = false, endAt = null, entered = emptyList()) else it }

    fun useCurrentLocationAsOrigin() = edit { it.copy(origin = Origin.CurrentLocation) }

    /** A long-pressed point as a place: the nearest address (Photon), else its coordinates. */
    suspend fun placeAt(point: LatLng): Place =
        runCatchingUnlessCancelled { graph.places.reverse(point) }.getOrNull()?.copy(latLng = point) ?: droppedPin(point)

    /** A long-pressed point as the trip's next stop (its new destination). */
    fun addStopAt(place: Place) {
        pickTarget = PickTarget.AddStop
        pick(place)
    }

    /** A long-pressed point as where the trip starts. */
    fun startAt(place: Place) = edit { it.copy(origin = Origin.Fixed(place)) }

    companion object {
        private const val DRAFT = "trip"
        /** Pause after the last edit before planning again. */
        private const val EDIT_PAUSE_MS = 600L
        private const val SAME_SPOT_M = 75.0
        private val STALE_AFTER = 2.minutes

        const val LIVE_DOT_MS = 3_000L
        const val LIVE_DRIVE_MS = 500L

        /** Below this you're standing still: GPS directions then wander, so the last one is kept. */
        const val MOVING_MPS = 1.0

        /** The direction to show: the fix's own while moving, else [previous]. */
        fun travelHeading(previous: Double?, hasBearing: Boolean, bearing: Double, speedMps: Double): Double? =
            if (hasBearing && speedMps >= MOVING_MPS) bearing else previous

        fun droppedPin(point: LatLng) = Place(latLng = point, label = "Dropped pin", address = "%.5f, %.5f".format(point.lat, point.lng))
    }

    fun updateStop(id: String, change: (Stop) -> Stop) = edit { t ->
        t.copy(stops = t.stops.map { if (it.id == id) change(it) else it })
    }

    fun removeStop(id: String) = edit { t -> t.copy(stops = t.stops.filterNot { it.id == id }) }

    fun moveStop(id: String, delta: Int) = edit { t ->
        val i = t.stops.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in t.stops.indices) t
        // Your own order from here on.
        else t.copy(shortest = false, endAt = null, entered = emptyList(), stops = t.stops.toMutableList().apply { add(j, removeAt(i)) })
    }

    /** Manual asks roughly how long you'll stay (5 / 15 / 30 / 60 min; default 15). */
    fun setContinuation(id: String, c: Continuation?) = updateStop(id) { s ->
        s.copy(continuation = c, stay = if (c == Continuation.Manual && s.stay == null) Continuation.DEFAULT_MANUAL_STAY else s.stay)
    }

    /** Manual, with the rough stay you picked (only used for ETAs). */
    fun setManual(id: String, stay: kotlin.time.Duration) = updateStop(id) { it.copy(continuation = Continuation.Manual, stay = stay) }

    fun setTime(t: TimeConstraint) = edit { it.copy(time = t) }

    fun setDefaultMode(m: ModeChoice) = edit { it.copy(defaultMode = m) }

    fun fastestDefaults() = graph.settings.current.fastestDefaults

    /** Fastest only: one-tap override with the runner-up. */
    fun useRunnerUp(legIndex: Int) {
        val p = (_plan.value as? PlanState.Ready)?.plan ?: return
        val runnerUp = p.legs.getOrNull(legIndex)?.runnerUp ?: return
        val stopId = p.legs[legIndex].toStopId
        updateStop(stopId) { it.copy(modeToHere = ModeChoice.Fixed(runnerUp.mode)) }
    }

    private val _closed = MutableStateFlow<Trip?>(null)

    /** The trip just closed, for a moment, to undo it. */
    val closed: StateFlow<Trip?> = _closed.asStateFlow()

    /** Back to the empty map; [undoClear] brings the trip back while it's offered. */
    fun clear() {
        _closed.value = _trip.value.takeIf { it.stops.isNotEmpty() }
        reset()
    }

    fun undoClear() {
        _closed.value?.let { t -> _trip.value = t }
        _closed.value = null
    }

    fun forgetClosed() {
        _closed.value = null
    }

    /** The trip is over: nothing to go back to. */
    fun finished() = reset()

    private fun reset() {
        planJob?.cancel()
        _trip.value = blankTrip()
        _plan.value = PlanState.Empty
        graph.session.preparedPlan.value = null
    }

    /** A clearly shorter order for the stops, if there is one ([StopOrder]). */
    fun shorterOrder(): StopOrder.Suggestion? {
        val t = _trip.value
        val start = (t.origin as? Origin.Fixed)?.place?.latLng ?: _here.value ?: return null
        return StopOrder.suggest(start, t.stops)
    }

    fun load(trip: Trip) {
        _trip.value = trip
    }

    fun save(name: String) {
        val t = _trip.value.copy(name = name.ifBlank { "Trip" })
        _trip.value = t
        viewModelScope.launch { graph.repo.saveTrip(t) }
    }

    fun deleteSaved(id: String) = viewModelScope.launch { graph.repo.deleteTrip(id) }

    fun favourite(place: Place, arrivalPoint: LatLng? = null, category: String? = null) =
        viewModelScope.launch { graph.repo.saveFavourite(place, arrivalPoint, category = category) }

    /** A favourite's name, category and quick button, as edited ([quick] is ignored for Home and Work). */
    fun editFavourite(id: String, label: String, category: String?, quick: Boolean) = viewModelScope.launch {
        graph.repo.renameFavourite(id, label)
        graph.repo.classify(id, category)
        val current = favourites.value.firstOrNull { it.quick }?.id
        val wantsQuick = quick && !app.waypoint.data.FavouriteCategories.isUnique(app.waypoint.data.FavouriteCategories.normalise(category))
        when {
            wantsQuick && current != id -> graph.repo.setQuick(id)
            !wantsQuick && current == id -> graph.repo.setQuick(null)
        }
    }

    /** A new favourite from the map (a dropped pin), with its name and category. */
    fun saveFavourite(place: Place, label: String, category: String?, quick: Boolean) = viewModelScope.launch {
        val named = place.copy(label = label.trim().ifEmpty { place.label })
        val id = app.waypoint.data.Repository.placeKey(named)
        graph.repo.saveFavourite(named, category = category)
        if (quick && !app.waypoint.data.FavouriteCategories.isUnique(app.waypoint.data.FavouriteCategories.normalise(category))) graph.repo.setQuick(id)
    }

    fun setQuick(id: String?) = viewModelScope.launch { graph.repo.setQuick(id) }

    /** Directions from where you are to [f]: a trip with it as the one stop, planned straight away. */
    fun directionsTo(f: Favourite) {
        viewModelScope.launch { graph.repo.touchRecent(f.place) }
        edit { it.copy(origin = Origin.CurrentLocation, stops = listOf(Stop(UUID.randomUUID().toString(), f.place, arrivalPoint = f.arrivalPoint))) }
    }

    fun unfavourite(id: String) = viewModelScope.launch { graph.repo.deleteFavourite(id) }

    fun savePresetFromTrip(name: String) {
        val t = _trip.value
        viewModelScope.launch {
            graph.repo.savePreset(Preset(UUID.randomUUID().toString(), name, t.defaultMode, t.defaultContinuation, t.defaultStay))
        }
    }

    fun applyPreset(p: Preset) = edit { it.copy(defaultMode = p.defaultMode, defaultContinuation = p.defaultContinuation, defaultStay = p.defaultStay) }

    fun deletePreset(id: String) = viewModelScope.launch { graph.repo.deletePreset(id) }
}
