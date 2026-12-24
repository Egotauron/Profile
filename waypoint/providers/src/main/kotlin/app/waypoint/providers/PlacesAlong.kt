package app.waypoint.providers

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import app.waypoint.trip.Geo
import app.waypoint.trip.LatLng
import app.waypoint.trip.Place
import app.waypoint.trip.ProviderException
import app.waypoint.trip.ServiceUnreachableException
import java.io.IOException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import okhttp3.Request

/** The one-tap searches, with OpenStreetMap's words for each. */
enum class PlaceKind(val label: String, val one: String, val osm: Set<String>) {
    PETROL("Petrol", "Petrol station", setOf("fuel")),
    CHARGING("Charging", "Charging point", setOf("charging_station")),
    COFFEE("Coffee", "Café", setOf("cafe", "coffee")),
    TOILETS("Toilets", "Toilets", setOf("toilets")),
    PARKING("Parking", "Car park", setOf("parking")),
}

/** A place found: [ahead] metres on along your route (null: just near you), [off] metres from it. */
data class FoundPlace(val place: Place, val kind: PlaceKind, val ahead: Double?, val off: Double)

/**
 * Petrol, coffee, toilets… along the way ahead or around a point, read from the same OpenFreeMap
 * tiles the map is drawn from: no other service learns your route, and it isn't rate-limited.
 * Tiles are fetched in order along the way, a few at a time, stopping once enough is found.
 */
class PlacesAlong(private val client: OkHttpClient, private val source: String = "https://tiles.openfreemap.org/planet") {
    private val kinds = PlaceKind.entries.flatMap { it.osm }.toSet()

    @Volatile private var template: Pair<String, Long>? = null
    private val tiles = object : LinkedHashMap<Tile, List<Poi>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Tile, List<Poi>>) = size > 300
    }

    /**
     * Along [way] (your route from where you are). [width]: how far to the side still counts.
     * [skip]: too close ahead to stop for. In the order you'd pass them, nearest to the route first
     * when there's a choice.
     */
    suspend fun ahead(kind: PlaceKind, way: List<LatLng>, width: Double, skip: Double, wanted: Int = WANTED): List<FoundPlace> = withContext(Dispatchers.Default) {
        val line = Geo.first(way, MAX_AHEAD_M)
        if (line.isEmpty()) return@withContext emptyList()
        val order = tilesAlong(line, width)
        collect(order, enough = { choose(it).size >= wanted * 2 }) { poi ->
            if (poi.kind !in kind.osm) return@collect null
            val b = Geo.beside(line, poi.at) ?: return@collect null
            if (b.off > width || b.along < skip) null else found(poi, kind, b.along, b.off)
        }.let(::choose).sortedBy { rank(it) }.take(wanted).sortedBy { it.ahead }
    }

    /** Around [point], nearest first. */
    suspend fun near(kind: PlaceKind, point: LatLng, wanted: Int = WANTED): List<FoundPlace> = withContext(Dispatchers.Default) {
        val home = Tile.of(point, ZOOM)
        val rings = (0..RINGS).flatMap { r ->
            (-r..r).flatMap { dx -> (-r..r).filter { dy -> maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) == r }.map { dy -> home.copy(x = home.x + dx, y = home.y + dy) } }
        }
        // The first ring is always read: the nearest one may be just over the edge of your tile.
        collect(rings, first = 9, enough = { choose(it).size >= wanted }) { poi ->
            if (poi.kind in kind.osm) found(poi, kind, null, Geo.distanceMeters(point, poi.at)) else null
        }.let(::choose).sortedBy { it.off }.take(wanted)
    }

    private fun found(poi: Poi, kind: PlaceKind, ahead: Double?, off: Double) = FoundPlace(
        // Named after what it is when it has no name; else that's its second line.
        Place(null, poi.at, poi.name ?: kind.one, kind.one.takeIf { poi.name != null && !poi.name.equals(kind.one, ignoreCase = true) }),
        kind, ahead, off,
    )

    /** A hundred metres off the route costs about as much as half a kilometre further on. */
    private fun rank(f: FoundPlace) = (f.ahead ?: 0.0) + 5 * f.off

    /**
     * One entry per place (a station's pumps, or a car park's entrances, can be several), and
     * places with a name when there are enough: unnamed car parks are mostly private ones.
     */
    private fun choose(all: List<FoundPlace>): List<FoundPlace> {
        val distinct = mutableListOf<FoundPlace>()
        for (f in all.filterNot { notForYou(it) }.sortedBy { rank(it) }) {
            if (distinct.none { it.place.label == f.place.label && Geo.distanceMeters(it.place.latLng, f.place.latLng) < SAME_PLACE_M }) distinct += f
        }
        val named = distinct.filter { it.place.address != null }
        return if (named.size >= 3 && named.firstOrNull()?.kind == PlaceKind.PARKING) named else distinct
    }

    /** Car parks whose names say you can't use them. */
    private fun notForYou(f: FoundPlace) = f.kind == PlaceKind.PARKING && NOT_PUBLIC.containsMatchIn(f.place.label)

    private suspend fun collect(
        order: List<Tile>, first: Int = BATCH, enough: (List<FoundPlace>) -> Boolean, pick: (Poi) -> FoundPlace?,
    ): List<FoundPlace> = coroutineScope {
        template() // once, before several tiles ask for it at the same time
        val out = mutableListOf<FoundPlace>()
        var at = 0
        while (at < order.size) {
            val batch = order.subList(at, minOf(order.size, at + if (at == 0) first else BATCH))
            out += batch.map { async { tile(it) } }.awaitAll().flatten().mapNotNull(pick)
            at += batch.size
            if (enough(out)) break
        }
        out
    }

    private suspend fun tile(t: Tile): List<Poi> {
        synchronized(tiles) { tiles[t] }?.let { return it }
        val url = template().replace("{z}", "${t.z}").replace("{x}", "${t.x}").replace("{y}", "${t.y}")
        val pois = bytes(url)?.let {
            try {
                PoiTile.read(it, t, kinds)
            } catch (e: IllegalArgumentException) {
                throw ProviderException("Map tile: unreadable", e)
            }
        }.orEmpty()
        synchronized(tiles) { tiles[t] = pois }
        return pois
    }

    /** The tiles' address changes with each week's map. */
    private suspend fun template(): String {
        template?.takeIf { System.currentTimeMillis() - it.second < TEMPLATE_MS }?.let { return it.first }
        val url = client.getJson(source, "Map tiles").obj?.get("tiles").arr.firstOrNull().str ?: throw ProviderException("Map tiles: unreadable response")
        template = url to System.currentTimeMillis()
        return url
    }

    /** Null for a tile with nothing in it (open sea). */
    private suspend fun bytes(url: String, again: Boolean = true): ByteArray? = try {
        client.newCall(Request.Builder().url(url).build()).await().use { r ->
            when (r.code) {
                200 -> r.body?.bytes()
                204, 404 -> null
                in RETRYABLE_STATUSES, 500 -> throw ServiceUnreachableException("Map tiles: HTTP ${r.code}")
                else -> throw ProviderException("Map tiles: HTTP ${r.code}")
            }
        }
    } catch (e: IOException) {
        if (again) bytes(url, again = false) else throw ServiceUnreachableException("Map tiles: no connection (${e.message})", e)
    }

    companion object {
        const val ZOOM = 14
        const val WANTED = 8
        private val NOT_PUBLIC = Regex("\\b(staff|private|residents?|permit|pound|compound|coach(es)?|lorr(y|ies)|hgvs?|trucks?|deliver(y|ies))\\b", RegexOption.IGNORE_CASE)
        private const val SAME_PLACE_M = 200.0
        const val MAX_AHEAD_M = 60_000.0
        private const val RINGS = 3
        private const val BATCH = 6
        private const val TEMPLATE_MS = 6 * 3_600_000L

        /** Every tile within [width] of [line], in the order you'd reach them. */
        internal fun tilesAlong(line: List<LatLng>, width: Double): List<Tile> {
            val out = LinkedHashSet<Tile>()
            for (p in Geo.resample(line, 400.0)) {
                val dLat = width / 111_200
                val dLng = dLat / kotlin.math.cos(Math.toRadians(p.lat)).coerceAtLeast(0.05)
                out += Tile.of(p, ZOOM)
                for (sy in listOf(-1, 1)) for (sx in listOf(-1, 1)) out += Tile.of(LatLng(p.lat + sy * dLat, p.lng + sx * dLng), ZOOM)
            }
            return out.toList()
        }
    }
}
