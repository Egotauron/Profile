package app.waypoint.trip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

/** Interrupted, offline and restarted trips. */
class ReliabilityTest {
    private val home = LatLng(51.7520, -1.2577)
    private val a = place("A", 51.7524, -1.2566)
    private val b = place("B", 51.7600, -1.2500)
    private val c = place("C", 51.7600, -1.2100)
    private val t0 = Instant.parse("2026-11-29T15:00:00Z")

    private fun trip(vararg stops: Stop, mode: ModeChoice = ModeChoice.Fixed(TravelMode.WALK)) =
        Trip(id = "t", stops = stops.toList(), defaultMode = mode)

    private class Failing(private val e: ProviderException) : TransitProvider {
        override suspend fun plan(from: LatLng, to: LatLng, departAt: Instant): List<TransitItinerary> = throw e
    }

    @Test
    fun anUnreachableTimetableIsNotCalledNoTransit() = runTest {
        val transit = trip(stop("1", c), mode = ModeChoice.Fixed(TravelMode.TRANSIT))
        val offline = TripPlanner(FakeRoutes(), Failing(ServiceUnreachableException("TfL: no connection"))).plan(transit, home, t0)
        assertTrue(Warning.TRANSIT_UNREACHABLE in offline.allWarnings)
        assertFalse(Warning.NO_TRANSIT_MATCH in offline.allWarnings)
        val none = TripPlanner(FakeRoutes(), Failing(ProviderException("TfL: HTTP 404"))).plan(transit, home, t0)
        assertTrue(Warning.NO_TRANSIT_MATCH in none.allWarnings)

        val fastest = trip(stop("1", c), mode = ModeChoice.Fastest())
        val f = TripPlanner(FakeRoutes(), Failing(ServiceUnreachableException("down"))).plan(fastest, home, t0)
        assertEquals(TravelMode.WALK, f.legs.single().mode)
        assertTrue(Warning.TRANSIT_UNREACHABLE in f.allWarnings)
    }

    @Test
    fun aCancelledPlanIsCancelledNotFailed() = runTest {
        var caught: Throwable? = null
        val hanging = object : TransitProvider {
            override suspend fun plan(from: LatLng, to: LatLng, departAt: Instant): List<TransitItinerary> = awaitCancellation()
        }
        val job = launch {
            try {
                TripPlanner(FakeRoutes(), hanging).plan(trip(stop("1", c), mode = ModeChoice.Fastest()), home, t0)
            } catch (e: Throwable) {
                caught = e
                throw e
            }
        }
        runCurrent()
        job.cancel()
        job.join()
        assertIs<CancellationException>(caught)
        assertFailsWith<CancellationException> { runCatchingUnlessCancelled { throw CancellationException("x") } }
    }

    @Test
    fun aMissedRideIsReplannedFromWhereYouAre() = runTest {
        val asked = mutableListOf<LatLng>()
        val fake = FakeTransit()
        val transit = object : TransitProvider {
            override suspend fun plan(from: LatLng, to: LatLng, departAt: Instant): List<TransitItinerary> {
                asked += from
                return fake.plan(from, to, departAt)
            }
        }
        val planner = TripPlanner(FakeRoutes(), transit)
        val plan = planner.plan(trip(stop("1", c), mode = ModeChoice.Fixed(TravelMode.TRANSIT)), home, t0)
        val here = b.latLng
        planner.retime(plan, 0, t0 + 20.minutes, t0 + 20.minutes, position = here)
        planner.retime(plan, 0, t0 + 20.minutes, t0 + 20.minutes)
        assertEquals(listOf(home, here, home), asked)
    }

    @Test
    fun aRunningTripSurvivesBeingSavedAndCarriesOn() = runTest {
        val plan = TripPlanner(FakeRoutes(), FakeTransit()).plan(trip(stop("1", a) { copy(stay = 10.minutes) }, stop("2", b), stop("3", c)), home, t0)
        val rt = TripRuntime(plan)
        rt.start(t0)
        val arrived = plan.legs[0].arriveAt
        rt.onArrived(arrived)
        val saved = Json.decodeFromString(TripSnapshot.serializer(), Json.encodeToString(TripSnapshot.serializer(), TripSnapshot(plan, rt.phase, 0, arrived)))
        assertEquals(plan, saved.plan)
        assertTrue(saved.resumable(arrived + 1.hours))
        assertFalse(saved.resumable(arrived + 13.hours))

        // Back within the countdown: it carries on. Later: it waits for you, not setting off by itself.
        assertIs<StopWait.Countdown>((TripRuntime.restore(saved, arrived + 2.minutes).phase as TripPhase.AtStop).wait)
        val late = TripRuntime.restore(saved, arrived + 30.minutes)
        assertEquals(StopWait.ForYou, (late.phase as TripPhase.AtStop).wait)
        assertTrue(late.onTick(arrived + 31.minutes).isEmpty())
        assertTrue(RuntimeEffect.StartLeg(1) in late.startNextLeg(arrived + 31.minutes))

        assertFalse(TripSnapshot(plan, TripPhase.Finished(arrived), 0, arrived).resumable(arrived))
        assertFalse(TripSnapshot(plan, TripPhase.OnLeg(9, arrived), 0, arrived).resumable(arrived))
    }

    @Test
    fun aShorterOrderKeepsTheLastStopLast() {
        // Along a line from home: 1, 2, 3 km; entered as 3, 1, 2 then back home.
        fun at(km: Double) = place("$km", 51.7520 + km / 111.2, -1.2577)
        val stops = listOf(stop("3", at(3.0)), stop("1", at(1.0)), stop("2", at(2.0)), stop("home", at(0.1)))
        val s = assertNotNull(StopOrder.suggest(home, stops))
        assertEquals("home", s.stops.last().id)
        assertEquals(stops.map { it.id }.toSet(), s.stops.map { it.id }.toSet())
        assertTrue(s.saving > 0.2, "${s.saving}")
        // Already short, too few stops, or a parked car: nothing offered.
        assertNull(StopOrder.suggest(home, s.stops))
        assertNull(StopOrder.suggest(home, stops.take(2)))
        assertNull(StopOrder.suggest(home, stops.map { it.copy(leaveVehicle = true) }))
    }

    /** Drive times as given; straight lines would say something else. */
    private class Times(private val table: List<List<Double?>>?) : DriveTimes {
        override suspend fun between(points: List<LatLng>) = table ?: throw ServiceUnreachableException("down")
    }

    @Test
    fun theShortestTripGoesByDriveTimesAndEndsWhereYouSay() = runTest {
        val drive = trip(stop("a", a), stop("b", b), stop("c", c), mode = ModeChoice.Fixed(TravelMode.DRIVE))
        assertTrue(ShortestTrip.possible(drive))
        // start, a, b, c. a is close but across a mountain from b; b then c then a is quickest.
        val times = Times(listOf(
            listOf(0.0, 900.0, 600.0, 2000.0),
            listOf(900.0, 0.0, 5000.0, 600.0),
            listOf(600.0, 5000.0, 0.0, 600.0),
            listOf(2000.0, 600.0, 600.0, 0.0),
        ))
        val on = ShortestTrip.turnOn(drive)
        assertEquals("c", on.endAt)
        // Ending at c: b first costs 600+5000+600; a first 900+5000+600. Anywhere: b, c, a at 1800.
        val fixed = ShortestTrip.order(on, home, times)
        assertEquals(listOf("b", "a", "c"), fixed.trip.stops.map { it.id })
        assertEquals(300, fixed.saves.inWholeSeconds)
        val anywhere = ShortestTrip.order(on.copy(endAt = null), home, times)
        assertEquals(listOf("b", "c", "a"), anywhere.trip.stops.map { it.id })
        assertEquals(4700, anywhere.saves.inWholeSeconds)
        assertTrue(anywhere.byRoad)
        // Doing it again changes nothing, and turning it off brings your order back, additions last.
        assertEquals(anywhere, ShortestTrip.order(anywhere.trip, home, times))
        val more = anywhere.trip.copy(stops = anywhere.trip.stops + stop("d", a))
        assertEquals(listOf("a", "b", "c", "d"), ShortestTrip.turnOff(more).stops.map { it.id })
    }

    @Test
    fun theShortestTripStillWorksWithoutDriveTimes() = runTest {
        val drive = ShortestTrip.turnOn(trip(stop("c", c), stop("a", a), stop("b", b), mode = ModeChoice.Fixed(TravelMode.DRIVE)))
        val r = ShortestTrip.order(drive.copy(endAt = null), home, Times(null))
        assertEquals(listOf("a", "b", "c"), r.trip.stops.map { it.id })
        assertFalse(r.byRoad)
        // No way by road between two of them (null): not fatal, just unattractive.
        val gaps = Times(List(4) { i -> List(4) { j -> if (i == 1 && j == 2) null else 60.0 } })
        assertEquals(3, ShortestTrip.order(drive, home, gaps).trip.stops.toSet().size)
        // …and it doesn't claim real drive times when the order you entered has a guessed one in it.
        assertFalse(ShortestTrip.order(trip(stop("a", a), stop("b", b), mode = ModeChoice.Fixed(TravelMode.DRIVE)).let(ShortestTrip::turnOn), home, gaps).byRoad)
        // Two stops can swap when you can finish anywhere.
        val two = ShortestTrip.turnOn(trip(stop("c", c), stop("a", a), mode = ModeChoice.Fixed(TravelMode.DRIVE)))
        assertEquals(listOf("a", "c"), ShortestTrip.order(two.copy(endAt = null), home, Times(null)).trip.stops.map { it.id })
        assertEquals(listOf("c", "a"), ShortestTrip.order(two, home, Times(null)).trip.stops.map { it.id })
        // Only when it's all driving, with the car always along.
        assertFalse(ShortestTrip.possible(trip(stop("a", a), stop("b", b))))
        assertFalse(ShortestTrip.possible(two.copy(stops = two.stops.map { it.copy(leaveVehicle = true) })))
        assertFalse(ShortestTrip.possible(two.copy(stops = two.stops.take(1))))
    }
}
