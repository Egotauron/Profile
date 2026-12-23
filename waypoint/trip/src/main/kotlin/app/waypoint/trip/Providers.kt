package app.waypoint.trip

import kotlin.time.Duration
import kotlin.time.Instant

// Providers sit behind interfaces (spec §2.2) so Stadia → on-device Valhalla, Photon public →
// self-hosted, etc. are configuration changes.

open class ProviderException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The service couldn't be reached or is down: trying again later may well work. */
class ServiceUnreachableException(message: String, cause: Throwable? = null) : ProviderException(message, cause)

/** True when this failure (or what caused it) is a service that couldn't be reached. */
fun Throwable.isServiceUnreachable(): Boolean = generateSequence(this) { it.cause }.take(8).any { it is ServiceUnreachableException }

/**
 * [runCatching] for suspending work: being cancelled isn't a failure, so it isn't caught. With
 * plain runCatching, replacing a request with a newer one reports the old one as an error.
 */
inline fun <T> runCatchingUnlessCancelled(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/** Options shared by every Valhalla request in a trip. */
data class RouteOptions(
    val avoidTolls: Boolean = false,
    val avoidMotorways: Boolean = false,
    val avoidFerries: Boolean = false,
    /** Areas the route must not enter (Valhalla `exclude_polygons`). */
    val excludePolygons: List<List<LatLng>> = emptyList(),
    /** Voice and banner language. */
    val language: String = "en-GB",
    val distanceUnits: DistanceUnits = DistanceUnits.MILES,
)

enum class DistanceUnits { MILES, KILOMETERS }

data class RouteRequest(
    /** DRIVE, WALK or CYCLE. */
    val mode: TravelMode,
    /** Start followed by the ordered stops; every stop is a `break` location. */
    val points: List<LatLng>,
    val options: RouteOptions = RouteOptions(),
    /** The way you're facing at the start (degrees from north), when already moving: no U-turn first. */
    val heading: Int? = null,
) {
    init {
        require(mode == TravelMode.DRIVE || mode == TravelMode.WALK || mode == TravelMode.CYCLE)
        require(points.size >= 2)
    }
}

data class RouteResult(
    /** One route per leg, in order (points.size - 1 entries). */
    val legs: List<NavRoute>,
    /** The server refused `exclude_polygons` (e.g. perimeter limit); the route ignores them. */
    val exclusionsIgnored: Boolean = false,
)

interface RouteProvider {
    suspend fun route(request: RouteRequest): RouteResult
}

/** Driving times between places. */
interface DriveTimes {
    /** Seconds from each of [points] (rows) to each (columns); null where there's no way by road. */
    suspend fun between(points: List<LatLng>): List<List<Double?>>
}

interface PlaceProvider {
    suspend fun search(query: String, near: LatLng?, limit: Int = 8): List<Place>
    suspend fun reverse(point: LatLng): Place?
}

/** A transit journey from a planner (TfL, Transitous), already mapped to our segments. */
data class TransitItinerary(
    val departAt: Instant,
    val arriveAt: Instant,
    /** Walk and TransitRide segments in order. */
    val segments: List<Segment>,
) {
    val vehicles: Set<TransitVehicle>
        get() = segments.filterIsInstance<Segment.TransitRide>().map { it.vehicle }.toSet()
    val duration: Duration get() = arriveAt - departAt
}

interface TransitProvider {
    /** One request with alternatives (spec §4.3); filtering by vehicle is done by the planner. */
    suspend fun plan(from: LatLng, to: LatLng, departAt: Instant): List<TransitItinerary>

    /** Whether this provider covers the journey (TfL: both ends in Greater London). */
    fun covers(from: LatLng, to: LatLng): Boolean = true
}
