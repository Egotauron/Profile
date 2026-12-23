package app.waypoint.providers

import app.waypoint.trip.DriveTimeCalibration
import app.waypoint.trip.LatLng
import app.waypoint.trip.ModeChoice
import app.waypoint.trip.FastestOptions
import app.waypoint.trip.Place
import app.waypoint.trip.PlannerSettings
import app.waypoint.trip.RouteOptions
import app.waypoint.trip.RouteRequest
import app.waypoint.trip.Stop
import app.waypoint.trip.TravelMode
import app.waypoint.trip.Trip
import app.waypoint.trip.TripPlanner
import app.waypoint.trip.Warning
import app.waypoint.trip.London
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.runBlocking
import app.waypoint.trip.Geo
import org.junit.Assume.assumeTrue

/**
 * Calls the real public services. Run with: ./gradlew :providers:test -Pwaypoint.live=true
 */
class LiveServicesTest {
    private fun live() = assumeTrue(System.getProperty("waypoint.live") == "true")

    private val chelsea = LatLng(51.4869, -0.1696)
    private val westminster = LatLng(51.4994, -0.1245)
    private val museum = LatLng(51.5194, -0.1270)

    @Test
    fun valhallaMultiStopOnThePublicServer() = runBlocking {
        live()
        val result = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint.FOSSGIS)
            .route(RouteRequest(TravelMode.DRIVE, listOf(chelsea, westminster, museum)))
        assertEquals(2, result.legs.size)
        assertTrue(result.legs.all { it.durationSeconds > 60 })
    }

    @Test
    fun chargeZoneAvoidanceFallsBackOnThePublicServer() = runBlocking {
        live()
        val result = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint.FOSSGIS).route(
            RouteRequest(TravelMode.DRIVE, listOf(chelsea, LatLng(51.5265, -0.0780)), RouteOptions(excludePolygons = listOf(London.congestionChargeZone))),
        )
        assertTrue(result.exclusionsIgnored)
    }

    @Test
    fun photonPutsANumberedAddressAtItsNumber() = runBlocking {
        live()
        val top = PhotonPlaceProvider().search("406A Kings Road", chelsea, 5).first()
        println("406A Kings Road -> ${top.label} (${top.address}) at ${top.latLng}")
        assertEquals("406A King's Road", top.label)
        assertTrue(Geo.distanceMeters(top.latLng, LatLng(51.4836, -0.1772)) < 60, "at no. 406 King's Road")
    }

    @Test
    fun walkingDirectionsNameThePavementsStreet() = runBlocking {
        live()
        val walk = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint.FOSSGIS).route(
            app.waypoint.trip.RouteRequest(
                app.waypoint.trip.TravelMode.WALK,
                listOf(LatLng(51.4868, -0.1790), LatLng(51.4836, -0.1772)),
                app.waypoint.trip.RouteOptions(language = "en-GB"),
            ),
        ).legs.single()
        val json = walk.osrmRouteJson
        val said = Regex("\"announcement\":\"([^\"]+)\"").findAll(json).map { it.groupValues[1] }.toList()
        println("Voice: " + said.joinToString(" | "))
        assertTrue(said.any { "Park Walk" in it && "the walkway" !in it.substringAfter("Then", "") }, "the pavement is called Park Walk")
    }

    @Test
    fun photonFindsTheBritishMuseum() = runBlocking {
        live()
        val places = PhotonPlaceProvider().search("british museum", chelsea, 3)
        assertTrue(places.any { it.label == "British Museum" })
    }

    @Test
    fun tflAnswers() = runBlocking {
        live()
        val tfl = TflClient()
        val its = tfl.journey(chelsea, museum, Clock.System.now() + 1.hours)
        assertTrue(its.isNotEmpty())
    }

    @Test
    fun transitousAnswersOutsideLondon() = runBlocking {
        live()
        // Oxford station to Headington.
        val its = TransitousTransitProvider().plan(LatLng(51.7535, -1.2700), LatLng(51.7600, -1.2100), Clock.System.now() + 1.hours)
        assertTrue(its.isNotEmpty())
    }

    @Test
    fun fullFastestPlanAcrossLondon() = runBlocking {
        live()
        val tfl = TflClient()
        val planner = TripPlanner(
            routes = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint.FOSSGIS),
            transit = CompositeTransitProvider(TflTransitProvider(tfl), TransitousTransitProvider()),
            calibration = { DriveTimeCalibration() },
            settings = { PlannerSettings() },
        )
        val trip = Trip(
            id = "live",
            stops = listOf(
                Stop("1", Place(null, westminster, "Westminster")),
                Stop("2", Place(null, museum, "British Museum")),
            ),
            defaultMode = ModeChoice.Fastest(FastestOptions(cycle = true)),
        )
        val plan = planner.plan(trip, chelsea, Clock.System.now() + 1.hours)
        println(plan.legs.joinToString("\n") { "${it.mode} ${it.duration} runner-up=${it.runnerUp?.mode} ${it.warnings}" })
        assertEquals(2, plan.legs.size)
        assertTrue(plan.legs.none { Warning.NO_TRANSIT_MATCH in it.warnings })
    }

    /** The one-tap searches along a real drive, London to Oxford, from the live map tiles. */
    @Test
    fun petrolAndCoffeeAlongARealDrive() = runBlocking {
        live()
        val way = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint.FOSSGIS)
            .route(RouteRequest(TravelMode.DRIVE, listOf(LatLng(51.4873, -0.1690), LatLng(51.7520, -1.2577)))).legs.single().geometry
        val finder = PlacesAlong(defaultHttpClient())
        for (kind in PlaceKind.entries) {
            val at = System.currentTimeMillis()
            val found = finder.ahead(kind, way, 500.0, 300.0)
            println("$kind ${System.currentTimeMillis() - at} ms: " + found.joinToString { "${it.place.label} (${it.ahead!!.toInt()} m, ${it.off.toInt()} off)" })
            assertTrue(found.isNotEmpty(), "$kind")
            assertTrue(found.all { it.off <= 500 && it.ahead!! >= 300 })
        }
    }

    @Test
    fun driveTimesBetweenPlaces() = runBlocking {
        live()
        val points = listOf(LatLng(51.4873, -0.1690), LatLng(51.7520, -1.2577), LatLng(51.4527, -0.1470))
        val t = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint.FOSSGIS).driveTimes(app.waypoint.trip.RouteOptions(avoidTolls = true)).between(points)
        println("drive times $t")
        // London to Oxford is beyond the public matrix: this one comes from a route.
        assertTrue(t[0][1]!! in 3_000.0..8_000.0 && t[0][2]!! in 300.0..2_000.0, "$t")
    }
}
