package app.waypoint.session

/** Whether the map can be trusted to show where you are, while a trip is guiding you. */
enum class GpsStatus {
    OK,
    /** No position for [LOST_MS]: a tunnel, a car park, indoors. */
    SEARCHING,
    /** Location is switched off on the phone. */
    OFF,
    ;

    companion object {
        const val LOST_MS = 12_000L

        /** [sinceFixMs]: time since the last position (or since guidance started, if none yet). */
        fun of(guiding: Boolean, simulated: Boolean, locationOn: Boolean, sinceFixMs: Long): GpsStatus = when {
            !guiding || simulated -> OK // underground, or at a stop, no position is normal
            !locationOn -> OFF
            sinceFixMs >= LOST_MS -> SEARCHING
            else -> OK
        }
    }
}

/** How long to wait before trying a failed part of a trip again by itself. */
fun legRetryDelayMs(attempt: Int): Long = when (attempt) {
    0 -> 5_000L
    1 -> 15_000L
    else -> 30_000L
}
