package app.waypoint.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.waypoint.trip.LatLng
import app.waypoint.trip.Place
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** A place found while a trip is running, waiting for you to say when to go there. */
data class AddingStop(val place: Place, val arrivalPoint: LatLng? = null)

/** Where the new stop goes: [at] in the stop list, said as [title]. */
data class InsertChoice(val at: Int, val title: String, val next: Boolean)

/** "Next, before Home", "After Home"…: every place in [points] among [stops] (names). */
internal fun insertChoices(points: IntRange, stops: List<String>, nextIndex: Int): List<InsertChoice> = points.map { at ->
    val next = at == nextIndex
    InsertChoice(
        at,
        when {
            next && at < stops.size -> "Next, before ${stops[at]}"
            at == 0 -> "Next"
            else -> "After ${stops[at - 1]}"
        },
        next,
    )
}

/** What a detour adds, rounded to something worth saying. */
internal fun extraTime(d: Duration): String = when {
    d < 1.minutes -> "no extra time"
    else -> "+${Format.duration(d)}"
}

/** Asks when to go to the place just found, with what each choice adds to the trip. */
@Composable
fun AddStopSheet(adding: AddingStop, choices: List<InsertChoice>, extra: suspend (InsertChoice) -> Duration?, onPick: (InsertChoice) -> Unit, onDismiss: () -> Unit) {
    // Null once worked out: couldn't be told (offline); missing: still working on it.
    val times = remember(adding) { mutableStateMapOf<Int, Duration?>() }
    LaunchedEffect(adding, choices.map { it.at }) {
        // The likeliest few, one after another; the rest are still there to pick.
        for (c in choices.take(MAX_TIMED)) times[c.at] = extra(c)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        AddStopChoices(adding, choices, times, onPick)
    }
}

@Composable
internal fun AddStopChoices(adding: AddingStop, choices: List<InsertChoice>, times: Map<Int, Duration?>, onPick: (InsertChoice) -> Unit) {
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.padding(horizontal = 4.dp)) {
            Text(adding.place.label, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            adding.place.address?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        choices.forEach { c ->
            Surface(
                onClick = { onPick(c) },
                shape = RoundedCornerShape(16.dp),
                color = if (c.next) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
            ) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(if (c.next) Icons.Filled.NearMe else Icons.Filled.Place, null)
                    Text(c.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    when {
                        c.at in times -> times[c.at]?.let { Text(extraTime(it), style = MaterialTheme.typography.titleSmall.merge(Numbers)) }
                        choices.indexOf(c) < MAX_TIMED -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}

private const val MAX_TIMED = 3
