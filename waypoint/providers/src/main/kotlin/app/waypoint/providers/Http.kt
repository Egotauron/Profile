package app.waypoint.providers

import app.waypoint.trip.ProviderException
import app.waypoint.trip.ServiceUnreachableException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * Identifies the app to the public services: its name, version and where to reach its maintainer
 * (Transitous and the OSM-based services ask for a contact). Nothing about the user is sent.
 */
const val USER_AGENT = "Waypoint/0.2 (Android; +https://github.com/Egotauron/Profile/tree/main/waypoint)"

fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .addInterceptor(Interceptor { chain ->
        chain.proceed(chain.request().newBuilder().header("User-Agent", USER_AGENT).build())
    })
    .build()

internal val lenientJson = Json { ignoreUnknownKeys = true; isLenient = true }

/** Executes the call without blocking a thread; cancels the HTTP call if the coroutine is cancelled. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, _, _ -> response.close() }
        }
    })
    cont.invokeOnCancellation { runCatching { cancel() } }
}

/** Statuses that mean "busy or briefly down, try again shortly": rate limited, bad gateway, unavailable, timeout. */
internal val RETRYABLE_STATUSES = setOf(429, 502, 503, 504)

/** Extra attempts after the first when a server is busy or the connection drops. */
internal const val MAX_RETRIES = 2

/**
 * How long to wait before retry [attempt] (1, 2, ...): the server's Retry-After in seconds if it
 * sent one (at most 5 s, so the app never looks stuck), else 0.5 s, 1.5 s, ...
 */
internal fun retryDelayMs(attempt: Int, retryAfter: String?): Long {
    retryAfter?.trim()?.toLongOrNull()?.let { return (it * 1_000).coerceIn(0, 5_000) }
    var ms = 500L
    repeat(attempt - 1) { ms *= 3 }
    return ms
}

/**
 * GET/POST returning (status, body); network failures become [ProviderException]. A busy server
 * (429, 502–504) or a dropped connection is retried up to [MAX_RETRIES] times with backoff, so a
 * moment of rate limiting shows as a short wait instead of an error.
 */
internal suspend fun OkHttpClient.fetch(
    request: Request,
    what: String,
    memo: ResponseMemo? = null,
    memoKey: String? = null,
): Pair<Int, String> {
    if (memo != null && memoKey != null) memo.get(memoKey)?.let { return 200 to it }
    var attempt = 0
    while (true) {
        val response = try {
            newCall(request).await()
        } catch (e: IOException) {
            // A timeout already waited long enough; only quick failures (connection refused or reset) retry.
            if (e !is InterruptedIOException && attempt < MAX_RETRIES) {
                attempt++
                delay(retryDelayMs(attempt, null))
                continue
            }
            throw ServiceUnreachableException("$what: no connection (${e.message})", e)
        }
        val noStore = response.header("Cache-Control")?.contains("no-store", ignoreCase = true) == true
        val result = response.use { Triple(it.code, it.body?.string() ?: "", it.header("Retry-After")) }
        if (result.first in RETRYABLE_STATUSES && attempt < MAX_RETRIES) {
            attempt++
            delay(retryDelayMs(attempt, result.third))
            continue
        }
        if (memo != null && memoKey != null && result.first in 200..299 && !noStore) memo.put(memoKey, result.second)
        return result.first to result.second
    }
}

internal suspend fun OkHttpClient.getJson(url: String, what: String): JsonElement {
    val (code, body) = fetch(Request.Builder().url(url).get().build(), what)
    if (code in RETRYABLE_STATUSES || code == 500) throw ServiceUnreachableException("$what: HTTP $code")
    if (code !in 200..299) throw ProviderException("$what: HTTP $code")
    return try {
        lenientJson.parseToJsonElement(body)
    } catch (e: Exception) {
        throw ProviderException("$what: unreadable response", e)
    }
}

// Small helpers for reading loosely-typed JSON.
internal val JsonElement?.obj: JsonObject? get() = this as? JsonObject
internal val JsonElement?.arr: JsonArray get() = this as? JsonArray ?: JsonArray(emptyList())
internal val JsonElement?.str: String? get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
internal val JsonElement?.num: Double? get() = (this as? JsonPrimitive)?.let { it.doubleOrNull ?: it.content.toDoubleOrNull() }
internal val JsonElement?.int: Int? get() = (this as? JsonPrimitive)?.let { it.intOrNull ?: it.content.toIntOrNull() }
internal val JsonElement?.bool: Boolean? get() = (this as? JsonPrimitive)?.let { it.booleanOrNull ?: it.content.toBooleanStrictOrNull() }
