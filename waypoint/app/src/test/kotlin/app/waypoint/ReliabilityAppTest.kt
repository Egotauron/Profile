package app.waypoint

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.waypoint.data.Favourite
import app.waypoint.session.GpsStatus
import app.waypoint.session.TripStore
import app.waypoint.session.legRetryDelayMs
import app.waypoint.trip.Leg
import app.waypoint.trip.LatLng
import app.waypoint.trip.Place
import app.waypoint.trip.Plan
import app.waypoint.trip.PlanningException
import app.waypoint.trip.Segment
import app.waypoint.trip.ServiceUnreachableException
import app.waypoint.trip.Stop
import app.waypoint.trip.TravelMode
import app.waypoint.trip.Trip
import app.waypoint.trip.TripPhase
import app.waypoint.trip.TripSnapshot
import app.waypoint.ui.BuilderViewModel
import app.waypoint.ui.PickTarget
import app.waypoint.ui.PlanState
import app.waypoint.ui.extraTime
import app.waypoint.ui.friendlyMessage
import app.waypoint.ui.insertChoices
import app.waypoint.ui.ownMatches
import app.waypoint.ui.resumeText
import java.io.File
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Trips that survive a restart, and problems told plainly. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ReliabilityAppTest {
    @get:Rule val folder = TemporaryFolder()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val t0 = Instant.parse("2026-12-01T09:00:00Z")
    private fun place(name: String, address: String? = null, lat: Double = 51.5) = Place(null, LatLng(lat, -0.1), name, address)

    private fun plan(vararg names: String): Plan {
        val stops = names.mapIndexed { i, n -> Stop("$i", place(n, lat = 51.5 + i / 100.0)) }
        val legs = stops.mapIndexed { i, s ->
            val at = s.place.latLng
            Leg(stops.getOrNull(i - 1)?.id, s.id, TravelMode.WALK, t0 + (i * 10).minutes, t0 + (i * 10 + 10).minutes, listOf(Segment.Walk(null, 10.minutes, at, at)), emptyList())
        }
        return Plan(Trip("t", stops = stops), LatLng(51.49, -0.1), legs, plannedAt = t0)
    }

    @Test
    fun theRunningTripIsKeptOnDiskUntilItEnds() {
        val store = TripStore(folder.root)
        assertNull(store.load())
        val s = TripSnapshot(plan("Shop", "Home"), TripPhase.OnLeg(1, t0), 0, t0)
        store.save(s)
        assertEquals(s, TripStore(folder.root).load())
        store.save(s.copy(segmentIndex = 2))
        assertEquals(2, store.load()?.segmentIndex)
        File(folder.root, "running-trip.json").writeText("{ half a file")
        assertNull(store.load())
        store.save(s)
        store.clear()
        assertNull(store.load())
    }

    @Test
    fun theOfferToCarryOnSaysWhichTrip() {
        val on = resumeText(TripSnapshot(plan("Shop", "Home"), TripPhase.OnLeg(1, t0), 0, t0))
        assertTrue(on.endsWith("on the way to Home (stop 2 of 2)."), on)
        val single = resumeText(TripSnapshot(plan("Home"), TripPhase.OnLeg(0, t0), 0, t0))
        assertTrue(single.endsWith("on the way to Home."), single)
    }

    @Test
    fun aTripBeingPlannedSurvivesAndClosingItCanBeUndone() {
        val handle = SavedStateHandle()
        val vm = BuilderViewModel(app, handle)
        vm.addStopAt(place("Shop"))
        assertEquals(listOf("Shop"), BuilderViewModel(app, handle).trip.value.stops.map { it.place.label })
    }

    @Test
    fun theOldPlanStaysWhileANewOneIsWorkedOut() {
        val p = plan("Home")
        assertEquals(p, PlanState.Planning(p).shown)
        assertEquals(p, PlanState.Ready(p).shown)
        assertNull(PlanState.Failed("x").shown)
    }

    @Test
    fun gpsIsOnlyCalledLostWhileGuiding() {
        fun of(guiding: Boolean = true, simulated: Boolean = false, on: Boolean = true, ms: Long = 1_000) = GpsStatus.of(guiding, simulated, on, ms)
        assertEquals(GpsStatus.OK, of())
        assertEquals(GpsStatus.SEARCHING, of(ms = GpsStatus.LOST_MS))
        assertEquals(GpsStatus.OFF, of(on = false))
        assertEquals(GpsStatus.OK, of(guiding = false, ms = 60_000)) // on the Tube
        assertEquals(GpsStatus.OK, of(simulated = true, ms = 60_000))
        assertEquals(listOf(5_000L, 15_000L, 30_000L, 30_000L), (0..3).map(::legRetryDelayMs))
    }

    @Test
    fun connectionProblemsAreSaidPlainly() {
        val offline = PlanningException("Couldn't route to Home: FOSSGIS: no connection (…)", ServiceUnreachableException("x", UnknownHostException("valhalla1")))
        assertEquals("No internet connection.", offline.friendlyMessage())
        assertEquals("The map service is taking too long to answer.", ServiceUnreachableException("x", SocketTimeoutException()).friendlyMessage())
        assertEquals("The map service is busy right now.", ServiceUnreachableException("HTTP 503").friendlyMessage())
        assertEquals("No way found to Home", PlanningException("No way found to Home").friendlyMessage())
    }

    @Test
    fun yourOwnPlacesMatchAsYouType() {
        val favourites = listOf(
            Favourite("h", place("406A King's Road", "Chelsea, London"), null, "Home"),
            Favourite("c", place("Café Nero", "High Street"), null, "Food & drink"),
        )
        val recents = listOf(place("Kingston Station"), place("Tower of London"))
        fun labels(q: String) = ownMatches(q, favourites, recents).map { it.place.label }
        assertEquals(listOf("406A King's Road"), labels("home"))
        assertEquals(listOf("406A King's Road"), labels("kings 406"))
        assertEquals(listOf("406A King's Road", "Kingston Station"), labels("king"))
        assertEquals(listOf("Café Nero"), labels("cafe"))
        assertEquals(emptyList(), labels("ing"))
        assertEquals(emptyList(), labels("  "))
    }

    @Test
    fun aNewStopsPlacesAreNamedByTheStopsAroundThem() {
        val stops = listOf("Shop", "Home")
        assertEquals(listOf("Next, before Shop", "After Shop", "After Home"), insertChoices(0..2, stops, nextIndex = 0).map { it.title })
        // At the shop: next is before Home. On the bus to the shop: nothing is "next".
        assertEquals(listOf("Next, before Home", "After Home"), insertChoices(1..2, stops, nextIndex = 1).map { it.title })
        assertEquals(listOf("After Shop", "After Home"), insertChoices(1..2, stops, nextIndex = -1).map { it.title })
        assertEquals(listOf("no extra time", "+4 min"), listOf((-30).minutes / 60, 4.minutes).map(::extraTime))
    }

    @Test
    fun aPlaceFoundDuringATripWaitsForYourAnswerAndLeavesThePlannerAlone() {
        val vm = BuilderViewModel(app)
        vm.addStopAt(place("Shop"))
        vm.pickTarget = PickTarget.DuringTrip
        vm.pick(place("Petrol"))
        assertEquals("Petrol", vm.adding.value?.place?.label)
        assertEquals(1, vm.trip.value.stops.size)
        // Once added, the planner's copy of that trip follows; another trip's doesn't.
        val running = vm.trip.value.copy(stops = listOf(Stop("p", place("Petrol"))) + vm.trip.value.stops)
        vm.followRunning(running.copy(id = "other"))
        assertEquals(1, vm.trip.value.stops.size)
        vm.followRunning(running)
        assertEquals(listOf("Petrol", "Shop"), vm.trip.value.stops.map { it.place.label })
    }
}
