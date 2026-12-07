package dev.junta.firmamobile.browser.download

import dev.junta.firmamobile.browser.PublicBrowserAddress
import java.net.URI

/**
 * Initial Chromium popup navigation only. No method is inferred from a window
 * request, gesture, URL, or previous redirect hop. Resource callbacks can race
 * with the UI-thread handoff/close, so all mutable state is synchronized.
 */
internal class PopupDownloadProvenance<Owner : Any>(
    source: String,
    private val creationEpoch: Long,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val born = nowNanos()
    private var origin = exactOrigin(source)
    private var owner: Owner? = null
    private var observedUrl: String? = null

    @Synchronized fun bind(child: Owner): Boolean {
        if (owner != null || !fresh()) return false
        owner = child
        return true
    }

    @Synchronized fun observe(child: Owner, url: String, method: String, redirect: Boolean) {
        if (owner !== child || !fresh()) return
        val previous = observedUrl
        // Initial empty document is not a network request or GET evidence.
        if (previous == null && url == "about:blank" && method == "GET") return
        val target = publicTarget(url)
        val sameNavigation = previous == null || previous == target || redirect
        if (target == null || method != "GET" || !sameNavigation) {
            invalidate()
        } else {
            observedUrl = target
        }
    }

    /** Consume on the first attempt, even if the request does not match. */
    @Synchronized fun consume(child: Owner, epoch: Long?, target: String): String? {
        val proven = owner === child && epoch == creationEpoch && fresh()
        val key = publicTarget(target)
        val result = origin.takeIf { proven && key != null && key == observedUrl }
        invalidate()
        return result
    }

    @Synchronized fun invalidate() {
        owner = null
        origin = null
        observedUrl = null
    }

    private fun fresh(): Boolean {
        val age = nowNanos() - born
        if (age < 0 || age >= TTL_NANOS) invalidate()
        return origin != null
    }

    companion object {
        internal const val TTL_NANOS = 30_000_000_000L

        private fun publicTarget(url: String): String? =
            PublicBrowserAddress.parseNavigation(url.substringBefore('#'))?.toASCIIString()

        internal fun exactOrigin(url: String): String? {
            val parsed = PublicBrowserAddress.parseNavigation(url.substringBefore('#')) ?: return null
            val port = if (parsed.port == DOWNLOAD_HTTPS_PORT) -1 else parsed.port
            val host = parsed.host.lowercase(java.util.Locale.ROOT)
            return URI("https", null, host, port, null, null, null).toASCIIString()
        }
    }
}
