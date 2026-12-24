package app.waypoint.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.waypoint.data.Colours

/**
 * One colour setting: its name and current choice, the ready-made colours, and a last one to mix
 * your own. [match]: also offers "same as the accent". [chosen] null: none of these is in use.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColourSetting(title: String, chosen: Long?, match: Boolean, detail: String? = null, onPick: (Long) -> Unit) {
    var mixing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (chosen != null) Text(Colours.name(chosen), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (match) Swatch("Same as accent", MaterialTheme.colorScheme.primary, chosen == Colours.MATCH, Icons.Filled.Link) { onPick(Colours.MATCH) }
            Colours.all.forEach { (argb, name) -> Swatch(name, Color(argb), chosen == argb) { onPick(argb) } }
            val own = chosen?.takeIf { it != Colours.MATCH && it !in Colours.all }
            Swatch("Your own colour", own?.let { Color(it) }, own != null, Icons.Filled.Edit) { mixing = true }
        }
    }
    if (mixing) ColourDialog(title, chosen?.takeIf { it != Colours.MATCH } ?: Colours.BLUE, onPick = { mixing = false; onPick(it) }, onDismiss = { mixing = false })
}

private val Rainbow = (0..6).map { Color.hsv((it * 60f) % 360f, 0.85f, 0.95f) }

/** A round sample, ringed and ticked when chosen; every colour when [colour] is null. */
@Composable
private fun Swatch(name: String, colour: Color?, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector? = null, onPick: () -> Unit) {
    val ring = MaterialTheme.colorScheme.onSurface
    Box(
        Modifier.size(48.dp).clip(CircleShape).selectable(selected, role = Role.RadioButton, onClick = onPick).semantics { contentDescription = name }
            .then(if (selected) Modifier.border(2.5.dp, ring, CircleShape) else Modifier).padding(5.dp)
            .then(if (colour != null) Modifier.background(colour, CircleShape) else Modifier.background(Brush.sweepGradient(Rainbow), CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        val shown = if (selected) Icons.Filled.Check else icon
        if (shown != null) Icon(shown, null, Modifier.size(20.dp), tint = if (colour != null) readableOn(colour) else Color.White)
    }
}

@Composable
internal fun ColourDialog(title: String, start: Long, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    var colour by remember { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { ColourMixer(colour) { colour = it } },
        confirmButton = { TextButton(onClick = { onPick(colour) }) { Text("Use this colour") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Hue, strength and brightness, or the colour's code. */
@Composable
internal fun ColourMixer(colour: Long, onChange: (Long) -> Unit) {
    // Kept apart from the colour, which forgets its hue when it's grey or black.
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(colour.toInt(), it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var strength by remember { mutableFloatStateOf(start[1]) }
    var brightness by remember { mutableFloatStateOf(start[2]) }
    fun code(argb: Long) = "#%06X".format(argb and 0xFFFFFF)
    var text by remember { mutableStateOf(code(colour)) }
    fun mixed() {
        val argb = Color.hsv(hue, strength, brightness).toArgb().toLong() and 0xFFFFFFFF
        text = code(argb)
        onChange(argb)
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(64.dp).background(Color(colour), RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            Text("Sample", color = readableOn(Color(colour)), style = MaterialTheme.typography.titleLarge)
        }
        ColourSlider("Colour", hue, 360f, (0..12).map { Color.hsv((it * 30f) % 360f, 1f, 1f) }) { hue = it.coerceAtMost(359.9f); mixed() }
        ColourSlider("Strength", strength, 1f, listOf(Color.hsv(hue, 0f, brightness), Color.hsv(hue, 1f, brightness))) { strength = it; mixed() }
        ColourSlider("Brightness", brightness, 1f, listOf(Color.Black, Color.hsv(hue, strength, 1f))) { brightness = it; mixed() }
        OutlinedTextField(
            text,
            { typed ->
                text = typed
                Colours.parse(typed)?.let { argb ->
                    val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(argb.toInt(), it) }
                    hue = hsv[0]; strength = hsv[1]; brightness = hsv[2]
                    onChange(argb)
                }
            },
            label = { Text("Colour code") }, singleLine = true, isError = Colours.parse(text) == null,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ColourSlider(name: String, value: Float, max: Float, track: List<Color>, onChange: (Float) -> Unit) {
    Column {
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().height(16.dp).background(Brush.horizontalGradient(track), RoundedCornerShape(8.dp)))
            Slider(
                value, onChange, valueRange = 0f..max, modifier = Modifier.semantics { contentDescription = name },
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.onSurface, activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent,
                    activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
                ),
            )
        }
    }
}
