package app.waypoint.providers

import app.waypoint.trip.LatLng
import app.waypoint.trip.Place
import app.waypoint.trip.PlaceProvider
import app.waypoint.trip.ProviderException
import java.net.URLEncoder
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient

/**
 * Place search with Stadia Maps' geocoder (v2): Autocomplete Search as you type (1 credit a
 * request) and Reverse Geocoding for dropped pins. Used whenever the app has a Stadia key, so
 * search scales with the paid plan instead of leaning on Photon's public demo server.
 */
class StadiaPlaceProvider(
    private val apiKey: String,
    private val language: String = "en",
    private val baseUrl: String = "https://api.stadiamaps.com",
    private val client: OkHttpClient = defaultHttpClient(),
) : PlaceProvider {

    override suspend fun search(query: String, near: LatLng?, limit: Int): List<Place> {
        if (query.isBlank()) return emptyList()
        val url = buildString {
            append(baseUrl).append("/geocoding/v2/autocomplete?text=").append(URLEncoder.encode(query.trim(), "UTF-8"))
            append("&size=").append(limit)
            append("&lang=").append(language)
            if (near != null) append("&focus.point.lat=").append(near.lat).append("&focus.point.lon=").append(near.lng)
            append("&api_key=").append(URLEncoder.encode(apiKey, "UTF-8"))
        }
        return parse(client.getJson(url, "Stadia search"))
    }

    override suspend fun reverse(point: LatLng): Place? {
        val url = "$baseUrl/geocoding/v2/reverse?point.lat=${point.lat}&point.lon=${point.lng}&size=1&lang=$language" +
            "&api_key=${URLEncoder.encode(apiKey, "UTF-8")}"
        return parse(client.getJson(url, "Stadia reverse")).firstOrNull()?.copy(latLng = point)
    }

    companion object {
        /** Stadia's v2 GeoJSON: `features[].geometry.coordinates` (lon, lat) and `properties`. */
        fun parse(root: JsonElement): List<Place> = root.obj?.get("features").arr.mapNotNull { f ->
            val props = f.obj?.get("properties").obj ?: return@mapNotNull null
            val coords = f.obj?.get("geometry").obj?.get("coordinates").arr
            val lng = coords.getOrNull(0).num ?: return@mapNotNull null
            val lat = coords.getOrNull(1).num ?: return@mapNotNull null
            val name = props["name"].str
            val line = props["formatted_address_line"].str
            val coarse = props["coarse_location"].str
            val label = name ?: line ?: coarse ?: return@mapNotNull null
            val address = listOfNotNull(line?.takeIf { it != label && !label.contains(it) }, coarse?.takeIf { it != label })
                .distinct().joinToString(", ").ifBlank { null }
            Place(osmId = osmId(props), latLng = LatLng(lat, lng), label = label, address = address)
        }

        /**
         * The same id Photon gives ("N123", "W45", "R6"), so favourites and dedupe match across
         * providers. From `sources[]` (v2) or the `gid` ("openstreetmap:venue:node/123").
         */
        internal fun osmId(props: kotlinx.serialization.json.JsonObject): String? {
            val fromSources = props["sources"].arr.firstNotNullOfOrNull { s ->
                s.obj?.takeIf { it["source"].str == "openstreetmap" }?.get("source_id").str
            }
            val raw = fromSources ?: props["gid"].str?.takeIf { it.startsWith("openstreetmap:") }?.substringAfterLast(':')
                ?: return null
            val type = raw.substringBefore('/', "")
            val id = raw.substringAfter('/').takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return null
            val letter = when (type) { "node" -> "N"; "way" -> "W"; "relation" -> "R"; else -> return null }
            return letter + id
        }
    }
}

/** Tries [primary]; if it fails (no connection, server error), asks [backup] instead. */
class FallbackPlaceProvider(
    private val primary: PlaceProvider,
    private val backup: PlaceProvider,
) : PlaceProvider {
    override suspend fun search(query: String, near: LatLng?, limit: Int): List<Place> = try {
        primary.search(query, near, limit)
    } catch (e: ProviderException) {
        backup.search(query, near, limit)
    }

    override suspend fun reverse(point: LatLng): Place? = try {
        primary.reverse(point)
    } catch (e: ProviderException) {
        backup.reverse(point)
    }
}
