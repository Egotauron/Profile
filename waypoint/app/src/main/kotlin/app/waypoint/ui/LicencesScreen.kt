package app.waypoint.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** One library in the app, with its licences' names and full texts. */
data class LibraryLicence(val name: String, val version: String?, val website: String?, val licences: List<Pair<String, String>>)

/**
 * Reads the list of libraries and their licences that the AboutLibraries Gradle plugin writes at
 * build time (res/raw/aboutlibraries.json), so the list never needs updating by hand.
 */
object Licences {
    fun parse(json: String): List<LibraryLicence> {
        val root = Json.parseToJsonElement(json).jsonObject
        val texts = (root["licenses"] as? JsonObject).orEmpty()
        return root["libraries"]?.jsonArray.orEmpty().map { it.jsonObject }.map { lib ->
            fun str(o: JsonObject?, key: String) = (o?.get(key) as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
            val ids = lib["licenses"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
            LibraryLicence(
                name = str(lib, "name")?.takeIf { it.isNotBlank() } ?: str(lib, "uniqueId").orEmpty(),
                version = str(lib, "artifactVersion"),
                website = str(lib, "website"),
                licences = ids.map { id ->
                    val l = texts[id] as? JsonObject
                    (str(l, "name") ?: id) to (str(l, "content") ?: str(l, "url") ?: id)
                },
            )
        }.sortedBy { it.name.lowercase() }
    }

    fun load(context: Context): List<LibraryLicence> {
        val id = context.resources.getIdentifier("aboutlibraries", "raw", context.packageName)
        if (id == 0) return emptyList()
        return runCatching { parse(context.resources.openRawResource(id).bufferedReader().use { it.readText() }) }.getOrDefault(emptyList())
    }
}

/** Settings → Open-source licences: the map data and services, then every library and its licence. */
@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val libraries by produceState(emptyList<LibraryLicence>()) { value = withContext(Dispatchers.IO) { Licences.load(context) } }
    var open by remember { mutableStateOf<LibraryLicence?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Open-source licences") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).fillMaxWidth()) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Map data and services", style = MaterialTheme.typography.titleSmall)
                    for (line in DATA_SOURCES) Text(line, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
            items(libraries) { lib ->
                Column(Modifier.fillMaxWidth().clickable { open = lib }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Text(lib.name + (lib.version?.let { " $it" } ?: ""), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        lib.licences.joinToString { it.first }.ifEmpty { "Licence not stated" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    open?.let { lib ->
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(lib.name) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    lib.website?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    for ((name, text) in lib.licences) {
                        Text(name, style = MaterialTheme.typography.titleSmall)
                        Text(text, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { open = null }) { Text("Close") } },
        )
    }
}

private val DATA_SOURCES = listOf(
    "Map data © OpenStreetMap contributors, available under the Open Database License (openstreetmap.org/copyright).",
    "Map tiles by OpenFreeMap, using the OpenMapTiles schema © OpenMapTiles. Natural Earth relief (public domain).",
    "Routing by Valhalla via Stadia Maps or FOSSGIS. Place search by Stadia Maps and Photon (komoot).",
    "Powered by TfL Open Data. Contains OS data © Crown copyright and database rights.",
    "Public transport outside London from Transitous (transitous.org/sources).",
    "Turn-by-turn navigation by Ferrostar (BSD-3-Clause), maps drawn with MapLibre (BSD-2-Clause).",
)
