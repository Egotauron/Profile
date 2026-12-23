package app.waypoint.trip

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** Stops added to and dropped from a trip that's under way. */
class ChangeStopsTest {
    private val home = LatLng(51.7520, -1.2577)
    private val a = stop("a", place("A", 51.7600, -1.2500)) { copy(stay = 10.minutes) }
    private val b = stop("b", place("B", 51.7700, -1.2400))
    private val fuel = stop("fuel", place("Fuel", 51.7560, -1.2540))
    private val here = LatLng(51.7540, -1.2560)
    private val t0 = Instant.parse("2026-12-23T09:00:00Z")
    private val routes = FakeRoutes()
    private val planner = TripPlanner(routes, FakeTransit())

    private suspend fun plan() = planner.plan(Trip("t", stops = listOf(a, b), defaultMode = ModeChoice.Fixed(TravelMode.DRIVE)), home, t0)
    private fun ids(p: Plan) = p.trip.stops.map { it.id }

    @Test
    fun aStopNextIsRoutedFromHereTheWayYoureFacing() = runTest {
        val plan = plan()
        routes.requests.clear()
        val now = t0 + 2.minutes
        val new = planner.replanRest(plan, 0, listOf(fuel, a, b), now, Here(here, 90, plan.vehiclesOnLeg(0, here)))
        assertEquals(listOf("fuel", "a", "b"), ids(new))
        assertEquals(listOf("fuel", "a", "b"), new.legs.map { it.toStopId })
        assertEquals(now, new.legs[0].departAt)
        assertEquals(here to 90, routes.requests.first().let { it.points.first() to it.heading })
        assertEquals(new.legs[1].arriveAt + 10.minutes, new.legs[2].departAt)
        assertTrue(Warning.VEHICLE_LEFT_BEHIND !in new.allWarnings)
    }

    @Test
    fun aStopFurtherAheadLeavesWhatsBeforeItAlone() = runTest {
        val plan = plan()
        val between = planner.replanRest(plan, 1, listOf(fuel, b), t0 + 2.minutes)
        assertEquals(listOf("a", "fuel", "b"), ids(between))
        assertSame(plan.legs[0], between.legs[0])
        assertEquals(plan.legs[0].arriveAt + 10.minutes, between.legs[1].departAt)
        assertEquals("a", between.legs[1].fromStopId)
        val last = planner.replanRest(plan, 2, listOf(fuel), t0 + 2.minutes)
        assertEquals(plan.legs, last.legs.take(2))
        assertEquals("fuel", last.legs[2].toStopId)
        assertEquals(null, routes.requests.last().heading)
    }

    @Test
    fun onTheWayOnlyAChangeToThisLegRestartsIt() = runTest {
        val plan = plan()
        val rt = TripRuntime(plan)
        rt.start(t0)
        assertEquals(0..2, rt.phase.insertPoints(2, onBoard = false))
        assertEquals(1..2, rt.phase.insertPoints(2, onBoard = true))
        val now = t0 + 2.minutes
        assertTrue(rt.changeStops(planner.replanRest(plan, 2, listOf(fuel), now), restartLeg = false, now).isEmpty())
        assertEquals(TripPhase.OnLeg(0, t0), rt.phase)
        val next = planner.replanRest(rt.plan, 0, listOf(fuel) + rt.plan.trip.stops, now, Here(here))
        assertEquals(listOf<RuntimeEffect>(RuntimeEffect.StartLeg(0)), rt.changeStops(next, restartLeg = true, now))
        assertEquals(TripPhase.OnLeg(0, now), rt.phase)
        // It was the last stop and isn't any more: arriving there no longer ends the trip.
        val one = TripRuntime(planner.plan(Trip("o", stops = listOf(b)), home, t0))
        one.start(t0)
        one.changeStops(planner.replanRest(one.plan, 1, listOf(fuel), now), restartLeg = false, now)
        one.onArrived(now)
        assertTrue(one.phase !is TripPhase.Finished)
    }

    @Test
    fun atAStopDroppingTheOnlyOneLeftEndsTheTrip() = runTest {
        val plan = plan()
        val rt = TripRuntime(plan)
        rt.start(t0)
        rt.onArrived(plan.legs[0].arriveAt)
        assertEquals(1..2, rt.phase.insertPoints(2, false))
        val now = plan.legs[0].arriveAt + 1.minutes
        assertEquals(listOf<RuntimeEffect>(RuntimeEffect.Finished), rt.changeStops(planner.replanRest(plan, 1, emptyList(), now), false, now))
        assertIs<TripPhase.Finished>(rt.phase)
    }

    @Test
    fun yourCarIsWhereYouLeftIt() = runTest {
        val parked = a.copy(leaveVehicle = true)
        val trip = Trip("t", stops = listOf(parked, b.copy(modeToHere = ModeChoice.Fixed(TravelMode.WALK))), defaultMode = ModeChoice.Fixed(TravelMode.DRIVE))
        val plan = planner.plan(trip, home, t0)
        assertEquals(VehicleState(a.place.latLng, false, home, false), plan.vehiclesOnLeg(1, here))
        assertEquals(VehicleState(here, true, home, false), plan.vehiclesOnLeg(0, here))
    }
}
