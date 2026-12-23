package app.waypoint.trip

/**
 * A shorter order for the stops, by straight-line distance: every stop once, the last one staying
 * last (it's where you want to end up). Exact for the ten stops a trip can have (Held–Karp).
 * Straight lines are only a guide to real travel time, so it's offered, never applied by itself,
 * and only when it saves a clear amount ([MIN_SAVING]).
 */
object StopOrder {
    const val MIN_SAVING = 0.10

    data class Suggestion(val stops: List<Stop>, /** Share of the distance saved, 0–1. */ val saving: Double)

    /** Null when there's nothing to reorder or little to gain. */
    fun suggest(start: LatLng, stops: List<Stop>): Suggestion? {
        if (stops.size < 3) return null
        // Parking, or picking the vehicle up again, ties stops to their order.
        if (stops.any { it.leaveVehicle }) return null
        val now = length(start, stops)
        if (now <= 0.0) return null
        val best = shortest(start, stops)
        val saving = 1 - length(start, best) / now
        return if (saving >= MIN_SAVING) Suggestion(best, saving) else null
    }

    private fun length(start: LatLng, stops: List<Stop>): Double =
        Geo.lengthMeters(listOf(start) + stops.map { it.place.latLng })

    private fun shortest(start: LatLng, stops: List<Stop>): List<Stop> {
        val n = stops.size - 1 // the ones that can move
        val at = stops.map { it.place.latLng }
        val d = Array(at.size) { i -> DoubleArray(at.size) { j -> Geo.distanceMeters(at[i], at[j]) } }
        val full = (1 shl n) - 1
        // cost[mask][i]: shortest way from the start through the stops in mask, ending at i.
        val cost = Array(full + 1) { DoubleArray(n) { Double.POSITIVE_INFINITY } }
        val from = Array(full + 1) { IntArray(n) { -1 } }
        for (i in 0 until n) cost[1 shl i][i] = Geo.distanceMeters(start, at[i])
        for (mask in 1..full) for (i in 0 until n) {
            if (cost[mask][i].isInfinite()) continue
            for (j in 0 until n) {
                if (mask and (1 shl j) != 0) continue
                val next = mask or (1 shl j)
                val c = cost[mask][i] + d[i][j]
                if (c < cost[next][j]) {
                    cost[next][j] = c
                    from[next][j] = i
                }
            }
        }
        var i = (0 until n).minBy { cost[full][it] + d[it][n] }
        var mask = full
        val order = ArrayDeque<Int>()
        while (i >= 0) {
            order.addFirst(i)
            val previous = from[mask][i]
            mask = mask and (1 shl i).inv()
            i = previous
        }
        return order.map { stops[it] } + stops.last()
    }
}
