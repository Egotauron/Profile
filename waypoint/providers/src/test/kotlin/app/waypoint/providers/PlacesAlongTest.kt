package app.waypoint.providers

import app.waypoint.trip.Geo
import app.waypoint.trip.LatLng
import app.waypoint.trip.isServiceUnreachable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/** Petrol, coffee… on the way, against the real map tile of the M40 services at Oxford. */
class PlacesAlongTest {
    private val tile = Tile(14, 8142, 5431)
    private val bytes = javaClass.getResourceAsStream("/fixtures/tile_m40_oxford_14_8142_5431.pbf")!!.readBytes()
    private val asked = mutableListOf<String>()

    private fun client(code: Int = 200) = OkHttpClient.Builder().addInterceptor(
        Interceptor { chain ->
            val url = chain.request().url.toString()
            asked += url
            val (status, body) = when {
                url.endsWith("/planet") -> 200 to """{"tiles":["https://tiles.test/v1/{z}/{x}/{y}.pbf"]}""".encodeToByteArray()
                code != 200 -> code to ByteArray(0)
                url.endsWith("/14/8142/5431.pbf") -> 200 to bytes
                else -> 204 to ByteArray(0)
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("").body(body.toResponseBody("application/x-protobuf".toMediaType())).build()
        },
    ).build()

    /** Past the services, west to east, 100 m or so north of them. */
    private val way = listOf(LatLng(51.7395, -1.1150), LatLng(51.7390, -1.0970), LatLng(51.7385, -1.0850))

    @Test
    fun theTilesPlacesAreReadWhereTheyAre() {
        val all = PoiTile.read(bytes, tile, setOf("fuel", "cafe", "toilets"))
        // The BP is on the edge, really in the next tile: counted there, not twice.
        assertEquals(listOf("cafe", "cafe", "cafe", "toilets"), all.map { it.kind }.sorted())
        val toilets = all.single { it.kind == "toilets" }
        assertNull(toilets.name)
        assertTrue(Geo.distanceMeters(toilets.at, LatLng(51.73783, -1.09729)) < 3, "${toilets.at}")
        assertEquals("Starbucks", all.first { it.kind == "cafe" }.name)
        assertEquals(tile, Tile.of(toilets.at, 14))
        assertFailsWith<IllegalArgumentException> { PoiTile.read(bytes.copyOf(5_000), tile, setOf("cafe")) }
    }

    @Test
    fun placesAheadSayHowFarAndCountOnce() = runBlocking {
        val coffee = PlacesAlong(client()).ahead(PlaceKind.COFFEE, way, width = 500.0, skip = 300.0)
        assertEquals("Starbucks", coffee.first().place.label)
        assertEquals("Café", coffee.first().place.address)
        assertTrue(coffee.first().ahead!! in 1_100.0..1_400.0, "${coffee.first()}")
        // Three points at the same services are one place.
        assertEquals(1, coffee.size)
        val toilets = PlacesAlong(client()).ahead(PlaceKind.TOILETS, way, 500.0, 300.0).single()
        assertEquals("Toilets" to null, toilets.place.label to toilets.place.address)
    }

    @Test
    fun behindYouTooCloseOrTooFarAsideDoesntCount() = runBlocking {
        val p = PlacesAlong(client())
        val past = listOf(LatLng(51.7388, -1.0900), LatLng(51.7385, -1.0850))
        assertEquals(emptyList(), p.ahead(PlaceKind.TOILETS, past, 300.0, 0.0))
        assertEquals(emptyList(), p.ahead(PlaceKind.TOILETS, way, 50.0, 0.0))
        assertEquals(emptyList(), p.ahead(PlaceKind.TOILETS, way, 500.0, 5_000.0))
        assertEquals(emptyList(), p.ahead(PlaceKind.TOILETS, emptyList(), 500.0, 0.0))
    }

    @Test
    fun nearbyIsNearestFirstAndTilesAreRemembered() = runBlocking {
        val p = PlacesAlong(client())
        val here = LatLng(51.7380, -1.0965)
        val parking = p.near(PlaceKind.PARKING, here)
        assertEquals(parking.sortedBy { it.off }, parking)
        assertTrue(parking.first().off < 150 && parking.all { it.ahead == null }, "$parking")
        // The one named "Coaches" isn't for you.
        assertTrue(parking.none { it.place.label == "Coaches" }, "$parking")
        val before = asked.size
        p.near(PlaceKind.COFFEE, here)
        assertEquals(before, asked.size)
    }

    @Test
    fun aServerThatsDownIsSaidToBe() = runBlocking {
        val e = assertFails { PlacesAlong(client(503)).near(PlaceKind.PETROL, way[0]) }
        assertTrue(e.isServiceUnreachable(), "$e")
    }

    @Test
    fun tilesComeInTheOrderYouReachThem() {
        val tiles = PlacesAlong.tilesAlong(listOf(LatLng(51.75, -1.20), LatLng(51.75, -1.00)), 200.0)
        assertEquals(tiles.map { it.x }, tiles.map { it.x }.sorted())
        assertEquals(tiles.size, tiles.toSet().size)
    }
}
