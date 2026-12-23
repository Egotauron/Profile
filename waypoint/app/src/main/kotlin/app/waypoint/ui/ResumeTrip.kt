package app.waypoint.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import app.waypoint.trip.TripPhase
import app.waypoint.trip.TripSnapshot

/** The trip that was running when Android closed the app. */
@Composable
fun ResumeTripDialog(saved: TripSnapshot, onResume: () -> Unit, onEnd: () -> Unit) {
    AlertDialog(
        // Tapping outside isn't an answer: ending a trip should be deliberate.
        onDismissRequest = {},
        icon = { Icon(Icons.Filled.Navigation, null) },
        title = { Text("Carry on with your trip?") },
        text = { Text(resumeText(saved)) },
        confirmButton = { Button(onClick = onResume) { Text("Carry on") } },
        dismissButton = { TextButton(onClick = onEnd) { Text("End trip") } },
    )
}

internal fun resumeText(saved: TripSnapshot): String {
    val stops = saved.plan.trip.stops
    val n = saved.stopNumber
    val name = stops.getOrNull(n - 1)?.place?.label.orEmpty()
    val of = if (stops.size > 1) " (stop $n of ${stops.size})" else ""
    return "Waypoint was closed at ${Format.clock(saved.savedAt)} " +
        if (saved.phase is TripPhase.AtStop) "while you were at $name$of." else "on the way to $name$of."
}
