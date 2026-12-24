package app.waypoint.session

import app.waypoint.trip.line
import app.waypoint.providers.PlaceKind
import app.waypoint.providers.FoundPlace
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.location.LocationManager
import android.os.SystemClock
import android.util.Log
import androidx.car.app.connection.CarConnection
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.waypoint.AppGraph
import app.waypoint.R
import app.waypoint.WaypointApp
import app.waypoint.providers.TflClient
import app.waypoint.trip.Continuation
import app.waypoint.trip.Geo
import app.waypoint.trip.LatLng
import app.waypoint.trip.London
import app.waypoint.trip.NavRoute
import app.waypoint.trip.Plan
import app.waypoint.trip.RouteRequest
import app.waypoint.trip.RuntimeEffect
import app.waypoint.trip.Segment
import app.waypoint.trip.StopWait
import app.waypoint.trip.TransitVehicle
import app.waypoint.trip.TravelMode
import app.waypoint.trip.TripPhase
import app.waypoint.trip.TripRuntime
import app.waypoint.trip.TripSnapshot
import app.waypoint.trip.runCatchingUnlessCancelled
import app.waypoint.ui.friendlyMessage
import app.waypoint.trip.Here
import app.waypoint.trip.Stop
import app.waypoint.trip.insertPoints
import app.waypoint.trip.Trip
import app.waypoint.trip.vehiclesAfter
import app.waypoint.trip.vehiclesOnLeg
import kotlin.math.roundToInt
import com.stadiamaps.ferrostar.core.AndroidTtsObserver
import com.stadiamaps.ferrostar.core.CustomRouteProvider
import com.stadiamaps.ferrostar.core.FerrostarCore
import com.stadiamaps.ferrostar.core.NavigationUiState
import com.stadiamaps.ferrostar.core.NavigationViewModel
import com.stadiamaps.ferrostar.core.extensions.fromOsrm
import com.stadiamaps.ferrostar.core.http.OkHttpClientProvider
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import uniffi.ferrostar.CourseFiltering
import uniffi.ferrostar.CourseOverGround
import uniffi.ferrostar.RouteDeviation
import uniffi.ferrostar.NavigationControllerConfig
import uniffi.ferrostar.Route
import uniffi.ferrostar.RouteAdapter
import uniffi.ferrostar.RouteDeviationTracking
import uniffi.ferrostar.SpokenInstruction
import uniffi.ferrostar.TripState
import uniffi.ferrostar.UserLocation
import uniffi.ferrostar.Waypoint
import uniffi.ferrostar.WaypointAdvanceMode
import uniffi.ferrostar.WellKnownRouteProvider
import uniffi.ferrostar.stepAdvanceDistanceEntryAndExit
import uniffi.ferrostar.stepAdvanceDistanceToEndOfStep

/** What the current part of a leg needs from you (spec §4.5, §6.5). */
sealed interface SegmentUi {
    data object Idle : SegmentUi
    data class Preparing(val text: String) : SegmentUi
    /** Turn-by-turn by Ferrostar (drive, walk, cycle). */
    data class Guiding(val mode: TravelMode, val destination: String) : SegmentUi
    data class TransitWait(val ride: Segment.TransitRide, val arrivals: List<TflClient.Arrival>) : SegmentUi
    data class TransitRide(val ride: Segment.TransitRide, val getOffNext: Boolean) : SegmentUi
    /** This part couldn't start (usually no connection); it's tried again by itself, or now. */
    data class Stuck(val text: String) : SegmentUi
}

enum class UserAction { ON_BOARD, OFF_VEHICLE, RETRY }

/** What the trip cards can ask of the running trip (the session in the app, a stub in previews). */
interface TripControls {
    fun startNextLeg()
    fun skipNextStop()
    fun pauseCountdown()
    fun confirm(action: UserAction)
}

data class SessionState(
    val plan: Plan? = null,
    val phase: TripPhase = TripPhase.NotStarted,
    val segment: SegmentUi = SegmentUi.Idle,
    val segmentIndex: Int = 0,
    val countdownLeft: Duration? = null,
    val message: String? = null,
    val userLocation: LatLng? = null,
    val carConnected: Boolean = false,
    val gps: GpsStatus = GpsStatus.OK,
) {
    val active: Boolean get() = plan != null && phase !is TripPhase.Finished && phase != TripPhase.NotStarted
    val stopCount: Int get() = plan?.legs?.size ?: 0
    val stopNumber: Int
        get() = when (val p = phase) {
            TripPhase.NotStarted -> 1
            is TripPhase.OnLeg -> p.legIndex + 1
            is TripPhase.AtStop -> p.stopIndex + 1
            is TripPhase.Finished -> stopCount
        }
    val legIndex: Int? get() = (phase as? TripPhase.OnLeg)?.legIndex
    val atStop: TripPhase.AtStop? get() = phase as? TripPhase.AtStop
    /** Where a new stop can go in the stop list. */
    val insertPoints: IntRange get() = phase.insertPoints(stopCount, onBoard = segment is SegmentUi.TransitRide)
    /** Under way to a stop with another after it, and not on a bus or train. */
    val canSkipCurrent: Boolean get() = legIndex?.let { it + 1 < stopCount } == true && segment !is SegmentUi.TransitRide
    val stopName: String? get() = plan?.trip?.stops?.getOrNull(stopNumber - 1)?.place?.label
    val nextStopName: String? get() = atStop?.let { plan?.trip?.stops?.getOrNull(it.stopIndex + 1)?.place?.label }
    val nextLegMode: TravelMode? get() = atStop?.let { plan?.legs?.getOrNull(it.stopIndex + 1)?.mode }
}

/**
 * Owns the trip while it runs (spec §2.2 "Trip runtime"): the phone screens and the Android Auto
 * screen are both views of this object, kept alive by [TripSessionService].
 */
class TripSession(private val app: Application, private val graph: AppGraph) : TripControls {
    // An unexpected failure in the background shows as a message; it mustn't end the trip.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e ->
                Log.e("TripSession", "background work failed", e)
                show("Something went wrong: ${e.message ?: e.javaClass.simpleName}")
            },
    )
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** The trip planned in the builder, offered to Android Auto ("current trip"). */
    val preparedPlan = MutableStateFlow<Plan?>(null)

    val location = SwitchableLocationProvider(app, graph.settings.current.simulateLocation)
    /** Ferrostar's speech; only [voice] talks to it. */
    private val speech = AndroidTtsObserver(app).also { it.start() }

    /** The navigation voice: on, quiet (road changes only) or off (see [VoiceGuidance]). */
    val voice = VoiceGuidance(speech) { (core.state.value.tripState as? TripState.Navigating)?.remainingSteps?.firstOrNull() }

    /** Turn-by-turn (Ferrostar) behind the spec's NavigationEngine interface. */
    val engine = FerrostarNavigationEngine(graph.http, location, { graph.routeEndpoint.url }, voice) { json -> graph.routes().nameWalkways(json) }
    val core: FerrostarCore get() = engine.core

    val navigationViewModel: NavigationViewModel = SessionNavigationViewModel()

    /**
     * The same, for the phone and car maps, with the car moved on between GPS fixes
     * ([LocationPredictor]) five times a second. It only ticks while a map is showing it.
     */
    val mapViewModel: NavigationViewModel = MapNavigationViewModel(navigationViewModel)

    private var runtime: TripRuntime? = null
    private var legJob: Job? = null
    private var tickJob: Job? = null
    private var trackJob: Job? = null
    private val actions = Channel<UserAction>(Channel.CONFLATED)
    private var lastProgressAt: Instant = Instant.DISTANT_PAST
    private var gpsJob: Job? = null
    private var lastFixAt = 0L
    /** After a missed ride: not checked again before this, so a stop with no later service isn't asked non-stop. */
    private var nextMissedCheck: Instant = Instant.DISTANT_PAST

    private val store = TripStore(app.noBackupFilesDir)
    private val _resumable = MutableStateFlow<TripSnapshot?>(null)

    /** A trip that was running when Android closed the app, to offer to carry on. */
    val resumable: StateFlow<TripSnapshot?> = _resumable.asStateFlow()

    init {
        CarConnection(app).type.observeForever { type ->
            val connected = type == CarConnection.CONNECTION_TYPE_PROJECTION || type == CarConnection.CONNECTION_TYPE_NATIVE
            val was = _state.value.carConnected
            _state.update { it.copy(carConnected = connected) }
            if (connected != was) onCarConnectionChanged(connected)
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) { store.load() } ?: return@launch
            if (runtime != null) return@launch // a new trip already started
            if (saved.resumable(now())) _resumable.value = saved else withContext(Dispatchers.IO) { store.clear() }
        }
        scope.launch {
            graph.settings.settings.collect { s ->
                location.simulate = s.simulateLocation
                if (s.voice != voice.mode.value) voice.setMode(s.voice)
            }
        }
    }

    // ---- Commands from the phone, the notification and the car -------------------------------

    fun start(plan: Plan) {
        endTrip(silently = true)
        val rt = TripRuntime(plan)
        begin(rt, plan)
        handle(rt.start(now()))
        scope.launch { runCatchingUnlessCancelled { graph.music.onTripStart() } }
    }

    /** Carries on the trip that was running when the app was closed ([resumable]). */
    fun resume() {
        val saved = _resumable.value ?: return
        endTrip(silently = true)
        val rt = TripRuntime.restore(saved, now())
        begin(rt, saved.plan)
        publish()
        when (val p = rt.phase) {
            is TripPhase.OnLeg -> beginLeg(p.legIndex, fromSegment = saved.segmentIndex, resumed = true)
            is TripPhase.AtStop -> onArrival(p.stopIndex, announce = false)
            else -> endTrip()
        }
    }

    fun dismissResumable() {
        _resumable.value = null
        persist(null)
    }

    /** What every running trip needs: the service that keeps it alive, and your position. */
    private fun begin(rt: TripRuntime, plan: Plan) {
        _resumable.value = null
        runtime = rt
        nextMissedCheck = Instant.DISTANT_PAST
        _state.value = SessionState(plan = plan, carConnected = _state.value.carConnected)
        // Without location there's nothing to keep alive (the service would have to stop at once,
        // which Android treats as a crash).
        if (app.hasLocationPermission()) {
            runCatching { ContextCompat.startForegroundService(app, Intent(app, TripSessionService::class.java)) }
                .onFailure { Log.e("TripSession", "couldn't start the trip service", it) }
        }
        lastFixAt = SystemClock.elapsedRealtime()
        trackJob = scope.launch {
            location.locationUpdates(2_000).collect { loc ->
                lastFixAt = SystemClock.elapsedRealtime()
                _state.update { it.copy(userLocation = loc.toLatLng()) }
            }
        }
        gpsJob = scope.launch {
            val lm = app.getSystemService(LocationManager::class.java)
            while (isActive) {
                val gps = GpsStatus.of(
                    guiding = _state.value.segment is SegmentUi.Guiding,
                    simulated = location.simulate,
                    locationOn = LocationManagerCompat.isLocationEnabled(lm),
                    sinceFixMs = SystemClock.elapsedRealtime() - lastFixAt,
                )
                if (gps != _state.value.gps) _state.update { it.copy(gps = gps) }
                delay(2_000)
            }
        }
    }

    private var persistJob: Job? = null

    /** Writes the running trip (null: none) off the main thread, in order. */
    private fun persist(snapshot: TripSnapshot?) {
        val previous = persistJob
        persistJob = scope.launch(Dispatchers.IO) {
            previous?.join()
            if (snapshot != null) store.save(snapshot) else store.clear()
        }
    }

    private fun persistRunning() {
        val rt = runtime ?: return
        persist(TripSnapshot(rt.plan, rt.phase, _state.value.segmentIndex, now()))
    }

    override fun startNextLeg() {
        runtime?.let { handle(it.startNextLeg(now())) }
    }

    override fun skipNextStop() {
        runtime?.let { handle(it.skipNextStop()) }
    }

    override fun pauseCountdown() {
        runtime?.pauseCountdown()
        publish()
    }

    override fun confirm(action: UserAction) {
        actions.trySend(action)
    }

    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun endTrip(silently: Boolean = false) {
        legJob?.cancel()
        tickJob?.cancel()
        trackJob?.cancel()
        gpsJob?.cancel()
        changeJob?.cancel()
        engine.stop()
        if (runtime != null) persist(null)
        runtime?.end(now())
        runtime = null
        if (!silently) _state.update { SessionState(carConnected = it.carConnected) }
        app.stopService(Intent(app, TripSessionService::class.java))
    }

    // ---- Effects --------------------------------------------------------------------------------

    private fun handle(effects: List<RuntimeEffect>) {
        for (e in effects) {
            when (e) {
                is RuntimeEffect.StartLeg -> beginLeg(e.legIndex)
                is RuntimeEffect.ShowArrival -> onArrival(e.stopIndex)
                is RuntimeEffect.Retime -> scope.launch { retime(e.fromLeg, e.departAt) }
                is RuntimeEffect.SkipStop -> scope.launch { skip(e.atStopIndex, e.skippedStopId) }
                is RuntimeEffect.DriveCompleted -> graph.recordDrive(e.area, e.bucket, e.planned, e.actual)
                RuntimeEffect.Finished -> finish()
            }
        }
        publish()
    }

    private fun publish() {
        val rt = runtime ?: return
        val before = _state.value
        _state.update { it.copy(plan = rt.plan, phase = rt.phase) }
        if (rt.phase is TripPhase.Finished) persist(null)
        else if (before.plan !== rt.plan || before.phase != rt.phase) persistRunning()
    }

    private suspend fun retime(fromLeg: Int, departAt: Instant, position: LatLng? = null) {
        val rt = runtime ?: return
        val planned = rt.plan
        val updated = runCatchingUnlessCancelled { graph.planner().retime(planned, fromLeg, departAt, now(), position) }
            .getOrElse { return show("Couldn't update the timetable. ${it.friendlyMessage()}") }
        // The trip moved on while this was being worked out (ended, skipped a stop, a later leg
        // started): its answer no longer fits.
        if (runtime !== rt || rt.plan !== planned || (rt.currentLegIndex ?: -1) > fromLeg) return
        val current = _state.value
        rt.replacePlan(updated)
        publish()
        // The leg you're on got a different transit or bike journey before you set off: restart it.
        // (Drive, walk and cycle legs are only shifted in time, so guidance carries on.)
        if (current.legIndex == fromLeg && current.segmentIndex == 0 &&
            updated.legs[fromLeg].segments != current.plan?.legs?.getOrNull(fromLeg)?.segments
        ) {
            beginLeg(fromLeg)
        }
    }

    private suspend fun skip(atStop: Int, skippedId: String) {
        val rt = runtime ?: return
        val here = _state.value.userLocation ?: rt.plan.trip.stops[atStop].place.latLng
        val planned = rt.plan
        show("Skipping ${planned.trip.stops.firstOrNull { it.id == skippedId }?.place?.label ?: "the next stop"}…")
        val updated = runCatchingUnlessCancelled {
            graph.planner().replanFrom(planned, atStop, here, now(), skippedId, planned.vehiclesAfter(atStop))
        }.getOrElse { return show("Couldn't skip the stop. ${it.friendlyMessage()}") }
        // You set off, or skipped again, in the meantime: this answer no longer fits.
        if (runtime !== rt || rt.plan !== planned || (rt.phase as? TripPhase.AtStop)?.stopIndex != atStop) return
        rt.replacePlan(updated)
        publish()
        if (updated.legs.size == atStop + 1) finish() else show("Skipped. Next: ${updated.trip.stops[atStop + 1].place.label}")
    }

    // ---- Changing the stops on the way ----------------------------------------------------------

    /** How much later than planned the current leg looks like ending, for judging a detour's cost. */
    private var lateBy: Duration = Duration.ZERO

    /**
     * The trip with [stop] at [at], or null [stop]: without the one at [at]. Legs before that are
     * untouched. If it changes where you're going now, the way there starts from here.
     */
    private suspend fun changed(plan: Plan, phase: TripPhase, stop: Stop?, at: Int): Plan {
        val after = plan.trip.stops.drop(if (stop == null) at + 1 else at)
        val rest = if (stop == null) after
        // Travelled to the way the stop it comes before was going to be.
        else listOf(stop.copy(modeToHere = after.firstOrNull()?.modeToHere ?: stop.modeToHere)) + after
        val position = _state.value.userLocation
        val here = when (phase) {
            is TripPhase.OnLeg -> if (at != phase.legIndex) null else {
                val p = position ?: throw IllegalStateException("Waiting for your location.")
                Here(p, location.recentCourse()?.roundToInt(), plan.vehiclesOnLeg(at, p))
            }
            is TripPhase.AtStop -> if (at != phase.stopIndex + 1) null
            else Here(position ?: plan.trip.stops[phase.stopIndex].place.latLng, vehicles = plan.vehiclesAfter(phase.stopIndex))
            else -> throw IllegalStateException("The trip has ended.")
        }
        // At a stop with a countdown, the next leg starts when that ends.
        val from = ((phase as? TripPhase.AtStop)?.wait as? StopWait.Countdown)?.until?.let { maxOf(it, now()) } ?: now()
        return graph.planner().replanRest(plan, at, rest, from, here)
    }

    /** What going to [stop] at [at] adds to the trip; null if it can't be told right now. */
    suspend fun extraTime(stop: Stop, at: Int): Duration? {
        val rt = runtime ?: return null
        val plan = rt.plan
        val restarts = rt.currentLegIndex == at
        return runCatchingUnlessCancelled { changed(plan, rt.phase, stop, at).arriveAt - plan.arriveAt - (if (restarts) lateBy else Duration.ZERO) }.getOrNull()
    }

    /** Adds [stop] to the running trip at [at] (one of [SessionState.insertPoints]). */
    fun addStop(stop: Stop, at: Int) = change("Adding ${stop.place.label}…", "Couldn't add ${stop.place.label}.") { plan, phase ->
        if (plan.trip.stops.size >= Trip.MAX_STOPS) throw IllegalStateException("${Trip.MAX_STOPS} stops is the most a trip can have.")
        // The trip may have moved past the chosen place while you were choosing: then it's next.
        val first = _state.value.insertPoints.first
        Change(changed(plan, phase, stop, maxOf(at, first)), maxOf(at, first), "${stop.place.label} added")
    }

    /** The way still to go from [here]: the route being guided (as re-routed), then the rest of the plan. */
    private fun wayAhead(here: LatLng): List<LatLng> {
        val plan = runtime?.plan ?: return emptyList()
        val s = _state.value
        val i = s.legIndex ?: return listOf(here) + plan.legs.drop(s.insertPoints.first).flatMap { l -> l.segments.flatMap { it.line } }
        val leg = plan.legs[i]
        val guided = if (s.segment is SegmentUi.Guiding) navigationViewModel.navigationUiState.value.routeGeometry?.map { LatLng(it.lat, it.lng) } else null
        val current = guided?.takeIf { it.size > 1 } ?: leg.segments.getOrNull(s.segmentIndex)?.line.orEmpty()
        return Geo.ahead(current, here) + leg.segments.drop(s.segmentIndex + 1).flatMap { it.line } + plan.legs.drop(i + 1).flatMap { l -> l.segments.flatMap { it.line } }
    }

    /**
     * [kind] of place along the way ahead; near you if there's none along it, or on public
     * transport (you can't stop the bus for a coffee).
     */
    suspend fun findOnTheWay(kind: PlaceKind): List<FoundPlace> {
        val here = _state.value.userLocation ?: location.lastLocation()?.toLatLng() ?: throw IllegalStateException("Waiting for your location.")
        val mode = _state.value.let { s -> s.plan?.legs?.getOrNull(s.legIndex ?: s.insertPoints.first)?.mode }
        val along = when (mode) {
            // Driving, not the one you're passing right now.
            TravelMode.DRIVE -> graph.placesAlong.ahead(kind, wayAhead(here), width = 500.0, skip = 300.0)
            TravelMode.CYCLE -> graph.placesAlong.ahead(kind, wayAhead(here), width = 250.0, skip = 50.0)
            TravelMode.WALK -> graph.placesAlong.ahead(kind, wayAhead(here), width = 150.0, skip = 0.0)
            else -> emptyList()
        }
        return along.ifEmpty { graph.placesAlong.near(kind, here) }
    }

    /** Drops the stop you're on the way to and carries on to the one after it. */
    fun skipCurrentStop() {
        val name = _state.value.stopName
        change("Skipping $name…", "Couldn't skip $name.") { plan, phase ->
            val at = (phase as? TripPhase.OnLeg)?.legIndex ?: return@change null
            if (plan.trip.stops[at].place.label != name || at + 1 >= plan.legs.size) return@change null
            Change(changed(plan, phase, null, at), at, "Skipped. Next: ${plan.trip.stops[at + 1].place.label}")
        }
    }

    private class Change(val plan: Plan, val at: Int, val done: String)

    private var changeJob: Job? = null

    /** Works out a change and applies it; worked out again if the trip moved on meanwhile. */
    private fun change(doing: String, failed: String, work: suspend (Plan, TripPhase) -> Change?) {
        changeJob?.cancel()
        changeJob = scope.launch {
            show(doing)
            repeat(3) {
                val rt = runtime ?: return@launch
                val plan = rt.plan
                val phase = rt.phase
                val change = runCatchingUnlessCancelled { work(plan, phase) }.getOrElse { return@launch show("$failed ${it.friendlyMessage()}") }
                if (runtime !== rt) return@launch
                if (change == null) return@launch dismissMessage()
                if (rt.plan === plan && rt.phase == phase) {
                    handle(rt.changeStops(change.plan, restartLeg = rt.currentLegIndex == change.at, now()))
                    showBriefly(change.done)
                    return@launch
                }
            }
            show("$failed Try again in a moment.")
        }
    }

    /** A message that goes away by itself. */
    private fun showBriefly(message: String) {
        show(message)
        scope.launch {
            delay(6_000)
            _state.update { if (it.message == message) it.copy(message = null) else it }
        }
    }

    private fun finish() {
        legJob?.cancel()
        tickJob?.cancel()
        gpsJob?.cancel()
        engine.stop()
        persist(null)
        val last = runtime?.plan?.trip?.stops?.lastOrNull()?.place?.label
        speak("You've arrived${last?.let { " at $it" } ?: ""}. Trip complete.")
        publish()
        trackJob?.cancel()
        app.stopService(Intent(app, TripSessionService::class.java))
    }

    // ---- Arrival and continuation (§4.2) --------------------------------------------------------

    private fun onArrival(stopIndex: Int, announce: Boolean = true) {
        val rt = runtime ?: return
        engine.stop()
        _state.update { it.copy(segment = SegmentUi.Idle) }
        val stop = rt.plan.trip.stops[stopIndex]
        val next = rt.plan.trip.stops.getOrNull(stopIndex + 1)
        val wait = (rt.phase as? TripPhase.AtStop)?.wait
        if (!announce) {
            // Carried on after a restart: you've been told already.
        } else if (wait is StopWait.Countdown && graph.settings.current.speakCountdowns && next != null) {
            val mins = ((wait.until - now()).inWholeSeconds + 30) / 60
            speak("Arrived at ${stop.place.label}. Continuing to ${next.place.label} in $mins minute${if (mins == 1L) "" else "s"}.")
        } else {
            speak("Arrived at ${stop.place.label}.")
        }
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                val p = runtime?.phase as? TripPhase.AtStop ?: break
                val w = p.wait
                _state.update { it.copy(countdownLeft = (w as? StopWait.Countdown)?.let { c -> (c.until - now()).coerceAtLeast(Duration.ZERO) }) }
                runtime?.let { handle(it.onTick(now())) }
                delay(1_000)
            }
            _state.update { it.copy(countdownLeft = null) }
        }
    }

    /** Handoff between car and phone (§4.5). */
    private fun onCarConnectionChanged(connected: Boolean) {
        val rt = runtime ?: return
        val at = rt.phase as? TripPhase.AtStop ?: return
        val nextLeg = rt.plan.legs.getOrNull(at.stopIndex + 1) ?: return
        val auto = rt.plan.trip.continuationAt(rt.plan.trip.stops[at.stopIndex]) == Continuation.Auto
        if (connected && nextLeg.mode == TravelMode.DRIVE && auto && at.wait is StopWait.Countdown) {
            // Back in the car: the drive starts straight away.
            startNextLeg()
        } else if (!connected && nextLeg.mode != TravelMode.DRIVE) {
            val nextStop = rt.plan.trip.stops[at.stopIndex + 1]
            notifyAlert("Next: ${modeVerb(nextLeg.mode)} ${nextLeg.duration.inWholeMinutes} min to ${nextStop.place.label}")
        }
    }

    // ---- Legs -----------------------------------------------------------------------------------

    private fun beginLeg(index: Int, fromSegment: Int = 0, resumed: Boolean = false) {
        legJob?.cancel()
        tickJob?.cancel()
        lateBy = Duration.ZERO
        _state.update { it.copy(segmentIndex = fromSegment, countdownLeft = null, segment = SegmentUi.Idle) }
        legJob = scope.launch {
            var from = fromSegment
            var fresh = resumed
            var attempt = 0
            while (true) {
                try {
                    runLeg(index, from, fresh) { attempt = 0 }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Usually no connection. Stay on this part and try again: by itself in a
                    // while, or as soon as you ask.
                    Log.w("TripSession", "leg $index failed", e)
                    engine.stop()
                    from = _state.value.segmentIndex
                    fresh = true
                    _state.update { it.copy(segment = SegmentUi.Stuck(e.friendlyMessage())) }
                    drainActions()
                    withTimeoutOrNull(legRetryDelayMs(attempt++)) {
                        while (actions.receive() != UserAction.RETRY) Unit
                    }
                }
            }
        }
    }

    /**
     * Runs a leg from segment [first]. [fresh]: the trip was interrupted, so the first part gets a
     * new route from where you are now rather than from where it once began. [onUnderway] is told
     * when a part gets going.
     */
    private suspend fun runLeg(index: Int, first: Int, fresh: Boolean, onUnderway: () -> Unit) {
        val rt = runtime ?: return
        var k = first
        while (true) {
            val leg = rt.plan.legs[index]
            val seg = leg.segments.getOrNull(k) ?: break
            _state.update { it.copy(segmentIndex = k) }
            persistRunning()
            val again = fresh && k == first
            when (seg) {
                is Segment.Drive -> guide(if (again) fromHere(seg.route, TravelMode.DRIVE) else seg.route, TravelMode.DRIVE, index, onUnderway)
                is Segment.Cycle -> guide(if (again) fromHere(seg.route, TravelMode.CYCLE) else seg.route, TravelMode.CYCLE, index, onUnderway)
                is Segment.Walk -> guide(seg.route?.let { if (again) fromHere(it, TravelMode.WALK) else it } ?: walkRoute(seg.to), TravelMode.WALK, index, onUnderway)
                is Segment.Park -> Unit
                is Segment.TransitRide -> if (!ride(seg, index)) return // missed: the leg restarts after re-planning
            }
            k++
        }
        engine.stop()
        handle(rt.onArrived(now()))
    }

    /** [route] planned again from where you are; as it was if that isn't possible right now. */
    private suspend fun fromHere(route: NavRoute, mode: TravelMode): NavRoute {
        _state.update { it.copy(segment = SegmentUi.Preparing("Picking up your route…")) }
        val here = _state.value.userLocation ?: withTimeoutOrNull(10_000) { _state.first { it.userLocation != null }.userLocation } ?: return route
        val end = route.geometry.last()
        if (Geo.distanceMeters(here, route.geometry.first()) < FerrostarNavigationEngine.ARRIVAL_RADIUS_M) return route
        val heading = if (mode == TravelMode.WALK) null else location.recentCourse()?.roundToInt()
        return runCatchingUnlessCancelled {
            graph.routes().route(RouteRequest(mode, listOf(here, end), graph.settings.current.plannerSettings().routeOptions, heading)).legs.single()
        }.getOrDefault(route)
    }

    private suspend fun walkRoute(to: LatLng): NavRoute {
        _state.update { it.copy(segment = SegmentUi.Preparing("Finding the walking route…")) }
        val from = _state.value.userLocation ?: location.lastLocation()?.toLatLng()
            ?: withTimeoutOrNull(30_000) { _state.first { it.userLocation != null }.userLocation }
            ?: throw IllegalStateException("No GPS fix yet. Step outside or check location is on.")
        val options = graph.settings.current.plannerSettings().routeOptions
        return graph.routes().route(RouteRequest(TravelMode.WALK, listOf(from, to), options)).legs.single()
    }

    /** Turn-by-turn along exactly the route that was previewed (§2.2). */
    private suspend fun guide(route: NavRoute, mode: TravelMode, legIndex: Int, onUnderway: () -> Unit) {
        val destination = runtime?.plan?.trip?.stops?.getOrNull(legIndex)?.place?.label ?: ""
        navigationViewModel.setDestination(destination)
        _state.update { it.copy(segment = SegmentUi.Guiding(mode, destination)) }
        engine.guide(route, destination) { p ->
            onUnderway()
            reportProgress(legIndex, p.durationRemaining)
        }
    }

    /**
     * Feeds the runtime the time still needed to reach this leg's stop: what's left of the current
     * segment plus the segments after it (not parking, which the plan adds itself). Running more than
     * 5 minutes behind re-plans the legs after this one (§4.1).
     */
    private fun reportProgress(legIndex: Int, segmentRemaining: Duration) {
        val now = now()
        if (now - lastProgressAt < 15.seconds) return
        lastProgressAt = now
        val rt = runtime ?: return
        val leg = rt.plan.legs.getOrNull(legIndex) ?: return
        val after = leg.segments.drop(_state.value.segmentIndex + 1).fold(Duration.ZERO) { acc, s -> if (s is Segment.Park) acc else acc + s.duration }
        val parking = leg.segments.drop(_state.value.segmentIndex + 1).filterIsInstance<Segment.Park>().fold(Duration.ZERO) { acc, p -> acc + p.duration }
        lateBy = now + segmentRemaining + after + parking - leg.arriveAt
        handle(rt.onProgress(now, segmentRemaining + after))
    }

    /**
     * Transit companion: walk to the stop is a separate segment; this waits for the vehicle
     * (TfL live arrivals in London), then alerts "get off at the next stop". Returns false on a
     * missed connection (the leg is re-planned).
     */
    private suspend fun ride(seg: Segment.TransitRide, legIndex: Int): Boolean {
        engine.stop()
        drainActions()
        val tfl = if (seg.board.id != null && London.inGreaterLondon(seg.board.latLng)) graph.tfl() else null
        var boarded = false
        var alerted = false
        var lastArrivals = 0L
        // How late the vehicle is: from TfL live arrivals while waiting, from the time you boarded after.
        var delay = Duration.ZERO
        _state.update { it.copy(segment = SegmentUi.TransitWait(seg, emptyList())) }
        while (true) {
            val here = _state.value.userLocation
            val now = now()
            val action = actions.tryReceive().getOrNull()
            if (!boarded) {
                if (tfl != null && System.currentTimeMillis() - lastArrivals > 30_000) {
                    lastArrivals = System.currentTimeMillis()
                    val arrivals = runCatchingUnlessCancelled { tfl.arrivals(seg.board.id!!, seg.line).take(3) }.getOrDefault(emptyList())
                    _state.update { s -> if (s.segment is SegmentUi.TransitWait) s.copy(segment = SegmentUi.TransitWait(seg, arrivals)) else s }
                    // The first of your line due no earlier than a minute before the timetable.
                    arrivals.firstOrNull { it.expected >= seg.departAt - 1.minutes }?.let { delay = (it.expected - seg.departAt).coerceAtLeast(Duration.ZERO) }
                }
                if (now > seg.departAt + delay) delay = now - seg.departAt
                reportProgress(legIndex, (seg.arriveAt + delay - now).coerceAtLeast(Duration.ZERO))
                val movedAway = here != null && Geo.distanceMeters(here, seg.board.latLng) > 250 && now > seg.departAt - 2.minutes
                if (action == UserAction.ON_BOARD || movedAway) {
                    boarded = true
                    delay = (now - seg.departAt).coerceAtLeast(Duration.ZERO)
                    _state.update { it.copy(segment = SegmentUi.TransitRide(seg, getOffNext = false)) }
                } else if (here != null && !location.simulate && now > seg.departAt + 4.minutes && now >= nextMissedCheck &&
                    Geo.distanceMeters(here, seg.board.latLng) < 150
                ) {
                    // Asked at most every two minutes: late at night, or offline, there may be nothing later.
                    nextMissedCheck = now + 2.minutes
                    show("Missed the ${seg.line}. Finding the next connection…")
                    val before = runtime?.plan
                    retime(legIndex, now, position = here)
                    if (runtime?.plan !== before && nextRide(legIndex)?.let { it.departAt > now - 1.minutes } == true) {
                        dismissMessage()
                        beginLeg(legIndex)
                        return false
                    }
                    show("No later ${seg.line} found yet. Still looking; or end the trip and pick another way.")
                }
            } else {
                val getOffNext = getOffNext(seg, here)
                if (getOffNext && !alerted) {
                    alerted = true
                    val text = "Get off at the next stop, ${seg.alight.name}."
                    speak(text)
                    notifyAlert(text)
                    _state.update { it.copy(segment = SegmentUi.TransitRide(seg, getOffNext = true)) }
                }
                if (now > seg.arriveAt + delay) delay = now - seg.arriveAt
                reportProgress(legIndex, (seg.arriveAt + delay - now).coerceAtLeast(Duration.ZERO))
                val atAlight = here != null && Geo.distanceMeters(here, seg.alight.latLng) < 120
                if (action == UserAction.OFF_VEHICLE || atAlight) return true
            }
            delay(2_000)
        }
    }

    private fun nextRide(legIndex: Int): Segment.TransitRide? =
        runtime?.plan?.legs?.getOrNull(legIndex)?.segments?.filterIsInstance<Segment.TransitRide>()?.firstOrNull()

    private fun getOffNext(seg: Segment.TransitRide, here: LatLng?): Boolean {
        here ?: return false
        if (seg.intermediateStops.isNotEmpty()) {
            val stops = seg.intermediateStops + seg.alight
            val nearest = stops.indices.minBy { Geo.distanceMeters(here, stops[it].latLng) }
            return nearest >= stops.lastIndex - 1 && Geo.distanceMeters(here, stops[stops.lastIndex - 1].latLng) < 300 ||
                nearest == stops.lastIndex
        }
        val radius = when (seg.vehicle) {
            TransitVehicle.BUS, TransitVehicle.TRAM -> 500.0
            TransitVehicle.SUBWAY -> 1_200.0
            TransitVehicle.TRAIN -> 2_500.0
        }
        return Geo.distanceMeters(here, seg.alight.latLng) < radius
    }

    // ---- Helpers --------------------------------------------------------------------------------

    private fun drainActions() {
        while (actions.tryReceive().isSuccess) Unit
    }

    private fun show(message: String) = _state.update { it.copy(message = message) }

    fun speak(text: String) = voice.announce(text)

    /** The sound button: on → quiet → off, remembered for next time. */
    fun cycleVoice(): VoiceMode {
        val next = voice.mode.value.next()
        graph.settings.update { it.withVoice(next) }
        voice.setMode(next)
        return next
    }

    private fun notifyAlert(text: String) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) return
        val nm = app.getSystemService(NotificationManager::class.java)
        val n = NotificationCompat.Builder(app, WaypointApp.CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_waypoint)
            .setContentTitle(text)
            .setContentIntent(TripSessionService.openAppIntent(app))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .build()
        runCatching { nm.notify(ALERT_ID, n) }
    }

    private fun now(): Instant = Clock.System.now()

    /** Ferrostar's NavigationViewModel for the phone and car navigation views. */
    private inner class SessionNavigationViewModel : NavigationViewModel {
        private val destination = MutableStateFlow<String?>(null)
        override val navigationUiState: StateFlow<NavigationUiState> =
            combine(core.state, voice.muteState, destination) { s, muted, dest ->
                NavigationUiState.fromFerrostar(s, muted).copy(destination = dest)
            }.stateIn(scope, SharingStarted.Eagerly, NavigationUiState.fromFerrostar(core.state.value, voice.isMuted))

        override fun setDestination(destination: String?) {
            this.destination.value = destination
        }

        override fun toggleMute() {
            cycleVoice()
        }

        override fun stopNavigation() = endTrip()
    }

    /** One line of GPS details for the map (Settings → Show GPS details), else null. */
    val gpsDetails = MutableStateFlow<String?>(null)

    /**
     * What the maps show: every fix, where the GPS puts it, and between fixes the car moves on
     * along its course at the speed the GPS reports ([LocationPredictor]; nothing is predicted when
     * stopped). The map's rotation keeps the direction from the last time you were clearly moving:
     * below that the GPS direction of travel is noise, not a measurement.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private inner class MapNavigationViewModel(private val base: NavigationViewModel) : NavigationViewModel by base {
        private val predictor = LocationPredictor()
        private var steadyCourse: CourseOverGround? = null
        private var lastFix: UserLocation? = null
        private var lastFixAt = 0L

        override val navigationUiState: StateFlow<NavigationUiState> =
            base.navigationUiState.flatMapLatest { ui ->
                val raw = ui.location
                if (raw == null || !ui.isNavigating()) return@flatMapLatest flowOf(ui)
                val speed = location.recentSpeed()
                val moving = (speed ?: 0.0) >= STEADY_COURSE_MPS
                if (moving && raw.courseOverGround != null) steadyCourse = raw.courseOverGround
                val fix = if (moving) raw else raw.copy(courseOverGround = steadyCourse ?: raw.courseOverGround)
                describe(raw, speed, ui)
                flow {
                    predictor.update(fix, SystemClock.elapsedRealtime())
                    while (true) {
                        emit(ui.copy(location = predictor.predict(SystemClock.elapsedRealtime())))
                        delay(MAP_FRAME_MS)
                    }
                }
            }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), base.navigationUiState.value)

        /** The GPS details line: accuracy, speed, fix rate, how far this fix moved, on/off route. */
        private fun describe(raw: UserLocation, speed: Double?, ui: NavigationUiState) {
            if (!graph.settings.current.showGpsDetails) {
                gpsDetails.value = null
                return
            }
            val now = SystemClock.elapsedRealtime()
            val every = if (lastFixAt == 0L) null else (now - lastFixAt) / 1000.0
            val moved = lastFix?.let { metresBetween(it, raw) }
            lastFixAt = now
            lastFix = raw
            gpsDetails.value = listOfNotNull(
                "±%.0f m".format(raw.horizontalAccuracy),
                speed?.let { "%.1f m/s".format(it) } ?: "no speed",
                every?.let { "fix %.1fs".format(it) },
                moved?.let { "moved %.1f m".format(it) },
                if (location.isStill()) "still" else "moving",
                if (ui.routeDeviation is RouteDeviation.NoDeviation) "on route" else "off route",
            ).joinToString(" · ")
        }
    }

    companion object {
        const val ALERT_ID = 2
        private const val MAP_FRAME_MS = 200L
        /** Above this (m/s, a brisk walk) the GPS direction of travel is a real measurement. */
        private const val STEADY_COURSE_MPS = 2.5


        fun modeVerb(mode: TravelMode) = when (mode) {
            TravelMode.DRIVE -> "drive"
            TravelMode.WALK -> "walk"
            TravelMode.CYCLE -> "cycle"
            TravelMode.TRANSIT -> "transit"
        }
    }
}
