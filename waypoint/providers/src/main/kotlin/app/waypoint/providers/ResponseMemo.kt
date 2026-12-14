package app.waypoint.providers

/**
 * Remembers recent successful responses on the phone for a few minutes, so asking the same thing
 * twice costs one request. Re-planning a trip after an edit, probing departure times for Arrive-by
 * and comparing modes for Fastest all repeat requests for legs that didn't change.
 *
 * In memory only, never shared between devices. That's the client-side caching Stadia's terms
 * allow; responses that say `Cache-Control: no-store` are never kept. Bounded by total size, oldest
 * dropped first.
 */
class ResponseMemo(
    private val ttlMs: Long = 10 * 60_000L,
    private val maxChars: Int = 4_000_000,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val body: String, val at: Long)

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var chars = 0

    @Synchronized
    fun get(key: String): String? {
        val e = entries[key] ?: return null
        if (clock() - e.at > ttlMs) {
            remove(key)
            return null
        }
        return e.body
    }

    @Synchronized
    fun put(key: String, body: String) {
        if (body.length > maxChars / 4) return // one huge route shouldn't push everything else out
        remove(key)
        entries[key] = Entry(body, clock())
        chars += body.length
        val it = entries.entries.iterator()
        while (chars > maxChars && it.hasNext()) {
            chars -= it.next().value.body.length
            it.remove()
        }
    }

    @Synchronized
    fun clear() {
        entries.clear()
        chars = 0
    }

    private fun remove(key: String) {
        entries.remove(key)?.let { chars -= it.body.length }
    }

    companion object {
        /** One memo for the whole app: providers are recreated per request, the memo isn't. */
        val shared = ResponseMemo()
    }
}
