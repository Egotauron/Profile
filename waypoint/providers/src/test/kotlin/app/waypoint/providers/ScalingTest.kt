package app.waypoint.providers

import app.waypoint.trip.LatLng
import app.waypoint.trip.Place
import app.waypoint.trip.PlaceProvider
import app.waypoint.trip.ProviderException
import app.waypoint.trip.RouteRequest
import app.waypoint.trip.TravelMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** Stadia search, retry on a busy server, and remembering recent routes. */
class ScalingTest {
    private fun fixture(name: String) = javaClass.getResource("/fixtures/$name")!!.readText()

    @Test
    fun stadiaAutocompleteParsesNamesPlacesAndOsmIds() {
        val places = StadiaPlaceProvider.parse(Json.parseToJsonElement(fixture("stadia_autocomplete.json")))
        assertEquals(2, places.size)
        val museum = places[0]
        assertEquals("Natural History Museum", museum.label)
        assertEquals("London, England, United Kingdom", museum.address)
        assertEquals("W23605013", museum.osmId)
        assertEquals(51.4967, museum.latLng.lat, 1e-9)
        assertEquals(-0.1764, museum.latLng.lng, 1e-9)
        assertNull(places[1].osmId) // not from OpenStreetMap
    }

    @Test
    fun stadiaReverseUsesSourcesAndAddressLine() {
        val place = StadiaPlaceProvider.parse(Json.parseToJsonElement(fixture("stadia_reverse.json"))).single()
        assertEquals("N2725836023", place.osmId)
        assertEquals("Trafalgar Square 1", place.label)
        assertEquals("Trafalgar Square 1, London WC2N 5DN, London, England, United Kingdom", place.address)
    }

    @Test
    fun stadiaSearchSendsKeyAndFocusPoint() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(200).body(fixture("stadia_autocomplete.json")).build())
            server.start()
            val provider = StadiaPlaceProvider("k-123", baseUrl = server.url("").toString().trimEnd('/'))
            val places = provider.search("natural history", LatLng(51.5, -0.12), 5)
            assertEquals(2, places.size)
            val url = server.takeRequest().url
            assertEquals("/geocoding/v2/autocomplete", url.encodedPath)
            assertEquals("natural history", url.queryParameter("text"))
            assertEquals("k-123", url.queryParameter("api_key"))
            assertEquals("5", url.queryParameter("size"))
            assertEquals("51.5", url.queryParameter("focus.point.lat"))
        }
    }

    @Test
    fun fallbackAsksTheBackupWhenThePrimaryFails() = runTest {
        val failing = object : PlaceProvider {
            override suspend fun search(query: String, near: LatLng?, limit: Int): List<Place> = throw ProviderException("down")
            override suspend fun reverse(point: LatLng): Place? = throw ProviderException("down")
        }
        val backup = object : PlaceProvider {
            override suspend fun search(query: String, near: LatLng?, limit: Int) = listOf(Place(latLng = LatLng(1.0, 2.0), label = "backup"))
            override suspend fun reverse(point: LatLng) = Place(latLng = point, label = "backup")
        }
        val both = FallbackPlaceProvider(failing, backup)
        assertEquals("backup", both.search("x", null, 3).single().label)
        assertEquals("backup", both.reverse(LatLng(1.0, 2.0))?.label)
    }

    @Test
    fun busyServerIsRetriedThenSucceeds() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "1").build())
            server.enqueue(MockResponse.Builder().code(503).build())
            server.enqueue(MockResponse.Builder().code(200).body(fixture("valhalla_auto_3stops.json")).build())
            server.start()
            val provider = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint(server.url("/route").toString(), 10, "test"), memo = null)
            val result = provider.route(RouteRequest(TravelMode.DRIVE, points))
            assertEquals(3, result.legs.size)
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun retriesGiveUpAfterTwo() = runTest {
        MockWebServer().use { server ->
            repeat(3) { server.enqueue(MockResponse.Builder().code(503).build()) }
            server.start()
            val provider = ValhallaRouteProvider(ValhallaRouteProvider.Endpoint(server.url("/route").toString(), 10, "test"), memo = null)
            assertFailsWith<ProviderException> { provider.route(RouteRequest(TravelMode.DRIVE, points)) }
            assertEquals(3, server.requestCount)
        }
    }

    @Test
    fun retryDelayFollowsRetryAfterWithACap() {
        assertEquals(500, retryDelayMs(1, null))
        assertEquals(1_500, retryDelayMs(2, null))
        assertEquals(2_000, retryDelayMs(1, "2"))
        assertEquals(5_000, retryDelayMs(1, "120"))
        assertEquals(500, retryDelayMs(1, "Wed, 21 Oct 2026 07:28:00 GMT")) // dates: use our own backoff
    }

    @Test
    fun sameRouteTwiceIsOneRequest() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().code(200).body(fixture("valhalla_auto_3stops.json")).build())
            server.enqueue(MockResponse.Builder().code(200).body(fixture("valhalla_auto_3stops.json")).build())
            server.start()
            val memo = ResponseMemo()
            val endpoint = ValhallaRouteProvider.Endpoint(server.url("/route").toString(), 10, "test")
            val first = ValhallaRouteProvider(endpoint, memo = memo).route(RouteRequest(TravelMode.DRIVE, points))
            val again = ValhallaRouteProvider(endpoint, memo = memo).route(RouteRequest(TravelMode.DRIVE, points))
            assertEquals(first.legs.map { it.durationSeconds }, again.legs.map { it.durationSeconds })
            assertEquals(1, server.requestCount)
            // A different request still goes to the server.
            ValhallaRouteProvider(endpoint, memo = memo).route(RouteRequest(TravelMode.DRIVE, points.reversed()))
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun memoForgetsAfterItsLifetimeAndStaysWithinSize() {
        var now = 0L
        val memo = ResponseMemo(ttlMs = 1_000, maxChars = 40, clock = { now })
        memo.put("a", "x".repeat(10))
        now = 999
        assertEquals("x".repeat(10), memo.get("a"))
        now = 1_001
        assertNull(memo.get("a"))

        memo.put("b", "1234567890")
        memo.put("c", "1234567890")
        memo.put("d", "1234567890")
        memo.put("e", "1234567890")
        memo.put("f", "1234567890") // over 40 chars: the oldest goes
        assertNull(memo.get("b"))
        assertTrue(memo.get("f") != null && memo.get("c") != null)
        memo.put("huge", "y".repeat(11)) // more than a quarter of the memo: not kept
        assertNull(memo.get("huge"))
    }

    private val points = listOf(
        LatLng(51.4869, -0.1696), LatLng(51.4994, -0.1245), LatLng(51.5081, -0.0759), LatLng(51.5194, -0.1270),
    )
}
