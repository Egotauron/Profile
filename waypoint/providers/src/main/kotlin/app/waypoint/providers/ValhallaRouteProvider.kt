package app.waypoint.providers

import app.waypoint.trip.LatLng
import app.waypoint.trip.DriveTimes
import app.waypoint.trip.DistanceUnits
import app.waypoint.trip.NavRoute
import app.waypoint.trip.OsrmSplitter
import app.waypoint.trip.ProviderException
import app.waypoint.trip.ServiceUnreachableException
import app.waypoint.trip.RouteOptions
import app.waypoint.trip.RouteProvider
import app.waypoint.trip.RouteRequest
import app.waypoint.trip.RouteResult
import app.waypoint.trip.TravelMode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Valhalla routing (spec §2.1): Stadia Maps' hosted Valhalla with your free API key, or the public
 * FOSSGIS server (valhalla1.openstreetmap.de) when no key is set.
 *
 * The request body matches what Ferrostar's own Valhalla adapter sends (OSRM format, banner and
 * voice instructions, the same shape attributes), so the response is exactly what Ferrostar expects.
 * A trip longer than the server's location limit is split into consecutive chunks.
 */
class ValhallaRouteProvider(
    val endpoint: Endpoint,
    private val client: OkHttpClient = defaultHttpClient(),
    /** Recent responses, so unchanged legs aren't requested again ([ResponseMemo]). Null: always ask. */
    private val memo: ResponseMemo? = ResponseMemo.shared,
) : RouteProvider {

    /** [locateUrl]: Valhalla's locate (Stadia calls it "nearest roads"), to name pavements. */
    data class Endpoint(val url: String, val maxLocations: Int, val name: String, val locateUrl: String? = null, val matrixUrl: String? = null) {
        companion object {
            fun stadia(apiKey: String) = Endpoint(
                "https://api.stadiamaps.com/route/v1?api_key=$apiKey", 10, "Stadia Maps",
                locateUrl = "https://api.stadiamaps.com/nearest_roads/v1?api_key=$apiKey",
                matrixUrl = "https://api.stadiamaps.com/matrix/v1?api_key=$apiKey",
            )
            val FOSSGIS = Endpoint(
                "https://valhalla1.openstreetmap.de/route", 10, "FOSSGIS public Valhalla",
                locateUrl = "https://valhalla1.openstreetmap.de/locate",
                matrixUrl = "https://valhalla1.openstreetmap.de/sources_to_targets",
            )
        }
    }

    /**
     * A walking route's OSRM response with unnamed pavements named after the street they run
     * along ([WalkwayNames]); as it was if the lookup fails. Also used for re-routes on foot.
     */
    suspend fun nameWalkways(osrmJson: String): String {
        val url = endpoint.locateUrl ?: return osrmJson
        return try {
            WalkwayNames.name(osrmJson) { points ->
                val body = buildJsonObject {
                    putJsonArray("locations") { points.forEach { add(buildJsonObject { put("lat", it.lat); put("lon", it.lng) }) } }
                    put("costing", "auto")
                    put("verbose", true)
                }.toString()
                val (code, text) = client.fetch(
                    Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType())).build(),
                    "${endpoint.name} locate",
                    memo, "$url\n$body",
                )
                if (code !in 200..299) throw ProviderException("${endpoint.name} locate: HTTP $code")
                WalkwayNames.parseLocate(lenientJson.parseToJsonElement(text))
            }
        } catch (e: ProviderException) {
            osrmJson
        } catch (e: kotlinx.serialization.SerializationException) {
            osrmJson
        } catch (e: IllegalArgumentException) {
            osrmJson
        }
    }

    /**
     * Drive times between every pair of places (Valhalla's matrix), with your avoid settings. The
     * public server's matrix gives up on longer pairs (London to Oxford comes back empty), so
     * those are asked for as ordinary routes, many to a request.
     */
    fun driveTimes(options: RouteOptions) = object : DriveTimes {
        override suspend fun between(points: List<LatLng>): List<List<Double?>> {
            val url = endpoint.matrixUrl ?: throw ProviderException("${endpoint.name}: no drive-time table")
            val places = JsonArray(points.map { buildJsonObject { put("lat", it.lat); put("lon", it.lng) } })
            val body = buildJsonObject {
                put("sources", places)
                put("targets", places)
                put("costing", "auto")
                put("costing_options", requestOptions("auto", options, withExclusions = false)["costing_options"]!!)
            }.toString()
            val (code, text) = client.fetch(
                Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType())).build(), "${endpoint.name} drive times", memo, "$url\n$body",
            )
            if (code !in 200..299) throw failure(code, text)
            val table = try {
                parseTimes(text, points.size)
            } catch (e: IllegalArgumentException) {
                throw ProviderException("${endpoint.name}: unreadable drive times", e)
            }
            val times = table.map { it.toMutableList() }
            for (walk in walks(missing(times), endpoint.maxLocations)) {
                val legs = try {
                    legTimes(walk.map { points[it] }, options)
                } catch (e: ProviderException) {
                    continue // left unknown: there may be no road at all
                }
                walk.zipWithNext().zip(legs) { (a, b), seconds -> if (times[a][b] == null) times[a][b] = seconds }
            }
            // Over such distances the way back takes about as long.
            return times.mapIndexed { i, row -> row.mapIndexed { j, t -> t ?: times[j][i] } }
        }
    }

    /** Seconds for each part of a drive through [points], without the directions. */
    private suspend fun legTimes(points: List<LatLng>, options: RouteOptions): List<Double> {
        val body = buildJsonObject {
            put("locations", JsonArray(points.map { buildJsonObject { put("lat", it.lat); put("lon", it.lng) } }))
            put("costing", "auto")
            put("directions_type", "none")
            put("costing_options", requestOptions("auto", options, withExclusions = false)["costing_options"]!!)
        }.toString()
        val (code, text) = post(body)
        if (code !in 200..299) throw failure(code, text)
        return lenientJson.parseToJsonElement(text).obj?.get("trip").obj?.get("legs").arr.mapNotNull { it.obj?.get("summary").obj?.get("time").num }
            .also { if (it.size != points.size - 1) throw ProviderException("${endpoint.name}: unreadable drive times") }
    }

    override suspend fun route(request: RouteRequest): RouteResult = coroutineScope {
        val chunks = chunk(request.points, endpoint.maxLocations)
        val results = chunks.mapIndexed { i, pts -> async { routeChunk(request.mode, pts, request.options, request.heading.takeIf { i == 0 }) } }.awaitAll()
        RouteResult(
            legs = results.flatMap { it.legs },
            exclusionsIgnored = results.any { it.exclusionsIgnored },
        )
    }

    private suspend fun routeChunk(mode: TravelMode, points: List<app.waypoint.trip.LatLng>, options: RouteOptions, heading: Int?): RouteResult {
        val costing = costingFor(mode)
        val opts = requestOptions(costing, options, withExclusions = true)
        val (code, body) = post(requestBody(costing, points, opts, heading))
        if (code in 200..299) {
            val named = if (costing == "pedestrian") nameWalkways(body) else body
            return RouteResult(parse(costing, opts, named))
        }

        // The public server limits the avoid-polygon perimeter (the charge zone is ~20 km round):
        // route without the exclusion and let the planner warn about it.
        if (options.excludePolygons.isNotEmpty() && "PerimeterExceeded" in body) {
            val plain = requestOptions(costing, options, withExclusions = false)
            val (code2, body2) = post(requestBody(costing, points, plain, heading))
            if (code2 in 200..299) return RouteResult(parse(costing, plain, body2), exclusionsIgnored = true)
            throw failure(code2, body2)
        }
        throw failure(code, body)
    }

    private suspend fun post(body: String): Pair<Int, String> = client.fetch(
        Request.Builder().url(endpoint.url).post(body.toRequestBody("application/json".toMediaType())).build(),
        endpoint.name,
        memo, "${endpoint.url}\n$body",
    )

    private fun parse(costing: String, options: JsonObject, body: String): List<NavRoute> = try {
        OsrmSplitter.split(body).map { leg ->
            NavRoute(
                costing = costing,
                optionsJson = options.toString(),
                osrmRouteJson = leg.routeJson,
                osrmWaypointsJson = leg.waypointsJson,
                geometry = leg.geometry,
                distanceMeters = leg.distanceMeters,
                durationSeconds = leg.durationSeconds,
            )
        }
    } catch (e: OsrmSplitter.OsrmException) {
        throw ProviderException("${endpoint.name}: ${e.message}", e)
    } catch (e: Exception) {
        throw ProviderException("${endpoint.name}: unreadable route", e)
    }

    private fun failure(code: Int, body: String): ProviderException =
        if (code in RETRYABLE_STATUSES) ServiceUnreachableException(errorMessage(code, body)) else ProviderException(errorMessage(code, body))

    private fun errorMessage(code: Int, body: String): String {
        val msg = runCatching { lenientJson.parseToJsonElement(body).obj?.get("message").str }.getOrNull()
        return "${endpoint.name}: ${msg ?: "HTTP $code"}"
    }

    companion object {
        /** Valhalla's 0–1 preference for roads over cycleways; low = bike paths first. */
        const val BICYCLE_USE_ROADS = 0.1

        /** Cost factor for footpaths and walkways (no vehicles): below 1, they're preferred. */
        const val WALKWAY_FACTOR = 0.6
        /** Cost factor for roads with a pavement: a little better than one without. */
        const val SIDEWALK_FACTOR = 0.9
        /** 0–1 liking for pedestrian / living streets (Valhalla's default is 0.6). */
        const val USE_LIVING_STREETS = 0.9

        /** The pairs with no time in either direction, once each. */
        internal fun missing(times: List<List<Double?>>): Set<Pair<Int, Int>> =
            times.indices.flatMap { i -> (i + 1 until times.size).filter { j -> times[i][j] == null && times[j][i] == null }.map { j -> i to j } }.toSet()

        /** As few walks as it easily takes to cover all of [pairs], each at most [size] places long. */
        internal fun walks(pairs: Set<Pair<Int, Int>>, size: Int): List<List<Int>> {
            val left = pairs.toMutableSet()
            val out = mutableListOf<List<Int>>()
            while (left.isNotEmpty()) {
                val walk = mutableListOf(left.first().first)
                while (walk.size < size) {
                    val at = walk.last()
                    val next = left.firstOrNull { it.first == at || it.second == at }
                    if (next == null) break
                    left -= next
                    walk += if (next.first == at) next.second else next.first
                }
                out += walk
            }
            return out
        }

        /** Valhalla's `sources_to_targets`: a row per start, each cell naming its `to_index`. */
        internal fun parseTimes(text: String, size: Int): List<List<Double?>> {
            val rows = lenientJson.parseToJsonElement(text).obj?.get("sources_to_targets").arr
            require(rows.size == size) { "rows" }
            return rows.map { row -> List(size) { j -> row.arr.getOrNull(j).obj?.get("time").num } }
        }

        fun costingFor(mode: TravelMode): String = when (mode) {
            TravelMode.DRIVE -> "auto"
            TravelMode.WALK -> "pedestrian"
            TravelMode.CYCLE -> "bicycle"
            TravelMode.TRANSIT -> throw IllegalArgumentException("Valhalla doesn't route $mode")
        }

        /** Consecutive windows sharing their end points: 1..10, 10..19, ... */
        fun <T> chunk(points: List<T>, maxLocations: Int): List<List<T>> {
            require(maxLocations >= 2)
            if (points.size <= maxLocations) return listOf(points)
            val out = mutableListOf<List<T>>()
            var start = 0
            while (start < points.lastIndex) {
                val end = minOf(start + maxLocations - 1, points.lastIndex)
                out += points.subList(start, end + 1)
                start = end
            }
            return out
        }

        /**
         * Everything except the locations: costing options, exclusions, units and language. These are
         * also handed to Ferrostar so off-route recalculation uses the same settings.
         */
        fun requestOptions(costing: String, options: RouteOptions, withExclusions: Boolean): JsonObject = buildJsonObject {
            put("units", if (options.distanceUnits == DistanceUnits.MILES) "miles" else "kilometers")
            put("language", options.language)
            putJsonObject("costing_options") {
                putJsonObject(costing) {
                    if (options.avoidFerries) put("use_ferry", 0.0)
                    // Cycling sticks to bike paths and quiet streets where it can.
                    if (costing == "bicycle") put("use_roads", BICYCLE_USE_ROADS)
                    // On foot: footpaths, walkways and pedestrian streets first (below 1 = preferred).
                    if (costing == "pedestrian") {
                        put("walkway_factor", WALKWAY_FACTOR)
                        put("sidewalk_factor", SIDEWALK_FACTOR)
                        put("use_living_streets", USE_LIVING_STREETS)
                    }
                    if (costing == "auto") {
                        if (options.avoidTolls) put("use_tolls", 0.0)
                        if (options.avoidMotorways) put("use_highways", 0.0)
                    }
                }
            }
            if (withExclusions && options.excludePolygons.isNotEmpty()) {
                putJsonArray("exclude_polygons") {
                    for (poly in options.excludePolygons) {
                        val ring = if (poly.first() == poly.last()) poly else poly + poly.first()
                        add(buildJsonArray { for (p in ring) add(buildJsonArray { add(JsonPrimitive(p.lng)); add(JsonPrimitive(p.lat)) }) })
                    }
                }
            }
        }

        /** Same shape as Ferrostar's ValhallaHttpRequestGenerator, plus [options]. */
        fun requestBody(costing: String, points: List<app.waypoint.trip.LatLng>, options: JsonObject, heading: Int? = null): String = buildJsonObject {
            put("format", "osrm")
            putJsonObject("filters") {
                put("action", "include")
                putJsonArray("attributes") {
                    add(JsonPrimitive("shape_attributes.speed"))
                    add(JsonPrimitive("shape_attributes.speed_limit"))
                    add(JsonPrimitive("shape_attributes.time"))
                    add(JsonPrimitive("shape_attributes.length"))
                }
            }
            put("banner_instructions", true)
            put("voice_instructions", true)
            put("costing", costing)
            put("locations", JsonArray(points.mapIndexed { i, p ->
                buildJsonObject {
                    put("lat", p.lat)
                    put("lon", p.lng)
                    if (i == 0) put("street_side_tolerance", 5) else put("type", "break")
                    if (i == 0 && heading != null) put("heading", heading.mod(360))
                }
            }))
            for ((k, v) in options) put(k, v)
        }.toString()
    }
}
