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
    private enum class State { AWAITING_INITIAL, OBSERVED_INITIAL, OBSERVED_REDIRECT, CONSUMED, REVOKED }

    private val born = nowNanos()
    private val origin = exactOrigin(source)
    private var state = State.AWAITING_INITIAL
    private var owner: Owner? = null
    private var observedUrl: String? = null
    // Chromium may report the initial navigation in override, then interception.
    // Only that ordered, single matching pair can be coalesced.
    private var awaitingIntercept = false

    @Synchronized fun bind(child: Owner): Boolean {
        if (owner != null || !fresh()) return false
        owner = child
        return true
    }

    @Synchronized fun observe(child: Owner, url: String, method: String, redirect: Boolean) =
        observeRequest(child, url, method, redirect, intercepted = false)

    @Synchronized fun intercept(child: Owner, url: String, method: String, redirect: Boolean) =
        observeRequest(child, url, method, redirect, intercepted = true)

    private fun observeRequest(child: Owner, url: String, method: String, redirect: Boolean, intercepted: Boolean) {
        val blankGet = url == "about:blank" && method == "GET"
        when {
            !fresh() -> Unit
            owner !== child -> invalidate()
            state == State.AWAITING_INITIAL && blankGet && !redirect -> Unit
            else -> {
                val target = publicTarget(url)
                if (target == null || exactOrigin(url) != origin || method != "GET") {
                    invalidate()
                } else if (advance(target, redirect, intercepted)) {
                    observedUrl = target
                } else invalidate()
            }
        }
    }

    private fun advance(target: String, redirect: Boolean, intercepted: Boolean): Boolean {
        val initialIntercept = state == State.OBSERVED_INITIAL && intercepted && !redirect
        val matchingIntercept = initialIntercept && awaitingIntercept && target == observedUrl
        val overrideRedirect = redirect && !intercepted
        return when {
            state == State.AWAITING_INITIAL && !redirect -> {
                state = State.OBSERVED_INITIAL
                awaitingIntercept = !intercepted
                true
            }
            matchingIntercept -> {
                awaitingIntercept = false
                true
            }
            state != State.AWAITING_INITIAL && overrideRedirect && !awaitingIntercept -> {
                state = State.OBSERVED_REDIRECT
                awaitingIntercept = false
                true
            }
            else -> false
        }
    }

    @Synchronized fun pageStarted(child: Owner, url: String) {
        if (owner === child && fresh()) {
            if (url != "about:blank" || state != State.AWAITING_INITIAL) invalidate()
        }
    }

    /** Consume on the first attempt, even if the request does not match. */
    @Synchronized fun consume(child: Owner, epoch: Long?, target: String): String? {
        val currentOwner = owner === child && epoch == creationEpoch && fresh()
        val observed = state == State.OBSERVED_INITIAL || state == State.OBSERVED_REDIRECT
        val proven = currentOwner && !awaitingIntercept && observed
        val key = publicTarget(target)
        val result = origin.takeIf { proven && key != null && key == observedUrl && exactOrigin(target) == origin }
        if (result != null) {
            state = State.CONSUMED
            release()
        } else invalidate()
        return result
    }

    @Synchronized fun invalidate() {
        if (state != State.CONSUMED) state = State.REVOKED
        release()
    }

    private fun release() {
        owner = null
        observedUrl = null
        awaitingIntercept = false
    }

    private fun fresh(): Boolean {
        val age = nowNanos() - born
        if (age < 0 || age >= TTL_NANOS || origin == null) invalidate()
        return state != State.REVOKED && state != State.CONSUMED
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
