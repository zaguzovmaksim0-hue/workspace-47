package dev.junta.firmamobile.browser.download

internal enum class ObservedMethod { GET, POST, OTHER }

/** Recent request metadata from every frame. Distinguishes a directly observed
 * method from an unobserved redirect target or an expired record so that a slow
 * POST or a 307/308 redirect is never silently replayed as a GET. */
internal class DownloadRequestEvidence(private val nowNanos: () -> Long = System::nanoTime) {
    private class Entry(val method: ObservedMethod, val born: Long)
    private val entries = LinkedHashMap<String, Entry>()

    @Synchronized fun record(url: String, method: String) {
        val key = key(url) ?: return
        val time = runCatching(nowNanos).getOrNull() ?: return
        val observed = when (method.uppercase(java.util.Locale.ROOT)) {
            "GET" -> ObservedMethod.GET
            "POST" -> ObservedMethod.POST
            else -> ObservedMethod.OTHER
        }
        val previous = entries[key]?.takeIf { isFresh(it, time) }
        val resolved = when {
            previous == null || previous.method == observed -> observed
            // JSF pages routinely load with GET and post back to the same URL.
            previous.method == ObservedMethod.GET && observed == ObservedMethod.POST -> ObservedMethod.POST
            // Never silently downgrade a fresh non-GET (e.g. POST/OTHER) to GET.
            else -> ObservedMethod.OTHER
        }
        // Re-insert so that the most recent observation keeps its freshness position.
        entries.remove(key); entries[key] = Entry(resolved, time)
        // A server may take seconds to generate a document while the page keeps
        // loading resources; evict ordinary GET requests before non-GET evidence.
        if (entries.size > MAX_ENTRIES) {
            val victim = entries.entries.firstOrNull { it.value.method == ObservedMethod.GET }
                ?: entries.entries.first()
            entries.remove(victim.key)
        }
    }

    @Synchronized fun methodOf(url: String): ObservedMethod? {
        val key = key(url) ?: return null
        val value = entries[key] ?: return null
        val now = runCatching(nowNanos).getOrNull()
        if (now == null || !isFresh(value, now)) {
            entries.remove(key)
            return null
        }
        return value.method
    }

    @Synchronized fun clear() = entries.clear()

    private fun isFresh(entry: Entry, now: Long): Boolean {
        val elapsed = now - entry.born
        return elapsed in 0 until MAX_AGE_NANOS
    }

    companion object {
        private const val MAX_ENTRIES = 64
        internal const val MAX_AGE_NANOS = 120_000_000_000L
        /** A fragment never reaches the server, so it does not distinguish requests. */
        private const val MAX_KEY_LENGTH = 8192
        fun key(url: String): String? {
            // Search at most the key budget; never copy an unbounded URL or count its fragment.
            val head = url.take(MAX_KEY_LENGTH + 1).substringBefore('#')
            return head.takeIf { it.isNotBlank() && it.length <= MAX_KEY_LENGTH }
        }

        fun sameRequest(first: String, second: String): Boolean =
            key(first)?.let { it == key(second) } == true
    }
}
