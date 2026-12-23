package app.waypoint.trip

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The best order for a trip's stops: every stop once. Exact for the ten stops a trip can have
 * (Held–Karp), for whatever going from each place to each other costs: drive times
 * ([ShortestTrip]) or straight-line distance ([suggest]).
 */
object StopOrder {
    const val MIN_SAVING = 0.10

    data class Suggestion(val stops: List<Stop>, /** Share of the distance saved, 0–1. */ val saving: Double)

    /**
     * A shorter order by straight-line distance, the last stop staying last. Only a guide to real
     * travel time, so it's offered, never applied by itself, and only for a clear gain
     * ([MIN_SAVING]). Null when there's nothing to reorder or little to gain.
     */
    fun suggest(start: LatLng, stops: List<Stop>): Suggestion? {
        if (stops.size < 3) return null
        // Parking, or picking the vehicle up again, ties stops to their order.
        if (stops.any { it.leaveVehicle }) return null
        val cost = straightLines(listOf(start) + stops.map { it.place.latLng })
        val now = total(cost, stops.indices.toList())
        if (now <= 0.0) return null
        val best = best(cost, end = stops.lastIndex)
        val saving = 1 - total(cost, best) / now
        return if (saving >= MIN_SAVING) Suggestion(best.map { stops[it] }, saving) else null
    }

    internal fun straightLines(points: List<LatLng>) = Array(points.size) { i -> DoubleArray(points.size) { j -> Geo.distanceMeters(points[i], points[j]) } }

    /** What visiting the stops in [order] costs. [cost] row and column 0 are the start, then the stops. */
    fun total(cost: Array<DoubleArray>, order: List<Int>): Double = (listOf(-1) + order).zipWithNext().sumOf { (a, b) -> cost[a + 1][b + 1] }

    /** The cheapest order of the stops (0-based), finishing at [end], or anywhere when null. */
    fun best(cost: Array<DoubleArray>, end: Int?): List<Int> {
        val stops = cost.size - 1
        if (stops <= 0) return emptyList()
        val movable = (0 until stops).filter { it != end }
        val n = movable.size
        if (n == 0) return listOf(end!!)
        fun c(from: Int, to: Int) = cost[from + 1][to + 1]
        val full = (1 shl n) - 1
        // way[mask][i]: cheapest way from the start through the stops in mask, ending at i.
        val way = Array(full + 1) { DoubleArray(n) { Double.POSITIVE_INFINITY } }
        val from = Array(full + 1) { IntArray(n) { -1 } }
        for (i in 0 until n) way[1 shl i][i] = c(-1, movable[i])
        for (mask in 1..full) for (i in 0 until n) {
            if (way[mask][i].isInfinite()) continue
            for (j in 0 until n) {
                if (mask and (1 shl j) != 0) continue
                val next = mask or (1 shl j)
                val total = way[mask][i] + c(movable[i], movable[j])
                if (total < way[next][j]) {
                    way[next][j] = total
                    from[next][j] = i
                }
            }
        }
        var i = (0 until n).minBy { way[full][it] + if (end == null) 0.0 else c(movable[it], end) }
        var mask = full
        val order = ArrayDeque<Int>()
        while (i >= 0) {
            order.addFirst(movable[i])
            val previous = from[mask][i]
            mask = mask and (1 shl i).inv()
            i = previous
        }
        return order + listOfNotNull(end)
    }
}

/**
 * "Shortest trip" (an option when every leg is a drive): the stops in the order that takes the
 * least driving, by real drive times, finishing at the stop you chose or anywhere.
 */
object ShortestTrip {
    /** [saves]: driving saved against the order you entered. [byRoad]: false when some drive times it rests on had to be guessed from the distance. */
    data class Result(val trip: Trip, val saves: Duration, val byRoad: Boolean)

    /** Every leg driven, and no parking in between that ties stops to their order. */
    fun possible(trip: Trip): Boolean = trip.stops.size >= 2 &&
        trip.stops.all { (trip.modeTo(it) as? ModeChoice.Fixed)?.mode == TravelMode.DRIVE && !it.leaveVehicle }

    fun turnOn(trip: Trip): Trip = trip.copy(shortest = true, endAt = trip.stops.lastOrNull()?.id, entered = trip.stops.map { it.id })

    /** Back to the order you entered; stops added since go at the end. */
    fun turnOff(trip: Trip): Trip = trip.copy(shortest = false, endAt = null, entered = emptyList(), stops = inEnteredOrder(trip))

    fun inEnteredOrder(trip: Trip): List<Stop> =
        trip.stops.sortedBy { s -> trip.entered.indexOf(s.id).let { if (it < 0) Int.MAX_VALUE else it } }

    suspend fun order(trip: Trip, start: LatLng, times: DriveTimes): Result {
        val entered = inEnteredOrder(trip)
        val points = listOf(start) + entered.map { it.arrivalPoint ?: it.place.latLng }
        val lines = StopOrder.straightLines(points)
        val table = try {
            times.between(points)
        } catch (e: ProviderException) {
            null
        }
        // No road found between two places (or no answer at all): a slow guess from the distance.
        val cost = Array(points.size) { i -> DoubleArray(points.size) { j -> table?.getOrNull(i)?.getOrNull(j) ?: (lines[i][j] * 1.4 / GUESS_MPS) } }
        val end = entered.indexOfFirst { it.id == trip.endAt }.takeIf { it >= 0 }
        val best = StopOrder.best(cost, end)
        val saves = StopOrder.total(cost, entered.indices.toList()) - StopOrder.total(cost, best)
        val known = listOf(entered.indices.toList(), best).all { order ->
            (listOf(-1) + order).zipWithNext().all { (a, b) -> table?.getOrNull(a + 1)?.getOrNull(b + 1) != null }
        }
        return Result(trip.copy(stops = best.map { entered[it] }), saves.toLong().coerceAtLeast(0).seconds, byRoad = known)
    }

    private const val GUESS_MPS = 11.0
}
