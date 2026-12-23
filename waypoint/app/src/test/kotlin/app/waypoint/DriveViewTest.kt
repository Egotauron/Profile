package app.waypoint

import app.waypoint.ui.BuilderViewModel.Companion.travelHeading
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test

/** Drive view turns the map with your direction of travel, and holds still when you do. */
class DriveViewTest {
    @Test
    fun movingTheDirectionFollowsYourCourse() {
        assertEquals(90.0, travelHeading(null, hasBearing = true, bearing = 90.0, speedMps = 8.0))
        assertEquals(185.0, travelHeading(90.0, hasBearing = true, bearing = 185.0, speedMps = 1.2))
    }

    @Test
    fun standingStillOrWithoutADirectionTheLastOneStays() {
        // GPS directions wander when you stop: the map doesn't spin.
        assertEquals(90.0, travelHeading(90.0, hasBearing = true, bearing = 250.0, speedMps = 0.3))
        assertEquals(90.0, travelHeading(90.0, hasBearing = false, bearing = 0.0, speedMps = 12.0))
        assertNull(travelHeading(null, hasBearing = false, bearing = 0.0, speedMps = 0.0))
    }
}
