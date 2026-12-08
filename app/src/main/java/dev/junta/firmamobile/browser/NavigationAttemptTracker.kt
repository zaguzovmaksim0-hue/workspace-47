package dev.junta.firmamobile.browser

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Tracks monotonic per-start top-level navigation attempts independent of credential epochs.
 * Prevents delayed errors or finishes from superseded navigations from corrupting address state
 * or triggering false-positive blank-document errors over a newer visible page.
 */
internal class NavigationAttemptTracker {
    data class Attempt(
        val attemptId: Long,
        val startedUrl: String?,
        val navigationEpoch: Long,
        val failed: Boolean = false,
        val failedUrl: String? = null,
        val blankReported: Boolean = false,
    )

    data class BlankProbeExpectation(
        val attemptId: Long,
        val navigationEpoch: Long,
        val finishedUrl: String,
        val probeId: Long = 0L,
    )

    private val sequence = AtomicLong(0L)
    private val probeSequence = AtomicLong(0L)
    private val activeProbeId = AtomicLong(0L)
    private val current = AtomicReference<Attempt?>(null)
    private val ownership = NavigationCallbackOwnership()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val pendingBlankProbe = AtomicReference<Runnable?>(null)

    @Synchronized
    fun onProvisionalNavigation(url: String, epoch: Long, explicit: Boolean = true) {
        val existing = current.get()
        if (!ownership.admit(url, epoch, existing?.startedUrl, explicit)) return
        if (existing?.startedUrl != url || existing.navigationEpoch != epoch) {
            cancelPendingBlankProbe()
        }
    }

    @Synchronized
    fun onStart(url: String, epoch: Long): Attempt {
        cancelPendingBlankProbe()
        ownership.replace(current.get()?.startedUrl, url, epoch)
        val attempt = Attempt(sequence.incrementAndGet(), url, epoch)
        current.set(attempt)
        return attempt
    }

    val retiredDigestSnapshot: Set<String>
        @Synchronized get() = ownership.retiredSnapshot()

    @Synchronized
    fun rebindEpoch(attemptId: Long, epoch: Long) {
        current.updateAndGet { existing ->
            if (existing?.attemptId == attemptId) {
                ownership.rebindEpoch(existing.navigationEpoch, epoch)
                existing.copy(navigationEpoch = epoch)
            } else existing
        }
    }

    @Synchronized
    fun isStaleError(failedUrl: String, displayedUrl: String?, epoch: Long): Boolean =
        ownership.isStale(current.get(), failedUrl, displayedUrl, epoch)

    @Synchronized
    fun markFailed(failedUrl: String, epoch: Long, displayedUrl: String?): Boolean {
        if (isStaleError(failedUrl, displayedUrl, epoch)) return false
        cancelPendingBlankProbe()
        val attempt = attemptForCallback(failedUrl, epoch)
        ownership.recordAlias(failedUrl, attempt.startedUrl)
        current.set(attempt.copy(failed = true, failedUrl = failedUrl))
        return true
    }

    @Synchronized
    fun snapshotForFinish(finishedUrl: String, epoch: Long, displayedUrl: String?): Attempt? {
        if (isStaleError(finishedUrl, displayedUrl, epoch)) return null
        val attempt = attemptForCallback(finishedUrl, epoch)
        ownership.recordAlias(finishedUrl, attempt.startedUrl)
        return attempt
    }

    private fun attemptForCallback(url: String, epoch: Long): Attempt {
        val existing = current.get()
        val provisional = ownership.ownsProvisional(url, epoch)
        val newTarget = provisional && !ownership.ownsCurrent(url, existing?.startedUrl)
        val replace = existing == null || existing.navigationEpoch != epoch || newTarget
        if (!replace) return checkNotNull(existing)
        ownership.replace(existing?.startedUrl, url, epoch)
        val startedUrl = url.takeIf { provisional }
        return Attempt(sequence.incrementAndGet(), startedUrl, epoch).also(current::set)
    }

    fun isCurrentForBlankProbe(
        expected: BlankProbeExpectation,
        currentEpoch: Long,
        observedUrl: String?,
        displayedUrl: String?,
    ): Boolean {
        val existing = current.get() ?: return false
        val probeMatches = expected.probeId == 0L || activeProbeId.get() == expected.probeId
        return existing.attemptId == expected.attemptId &&
            probeMatches &&
            !existing.failed && !existing.blankReported &&
            existing.navigationEpoch == expected.navigationEpoch &&
            currentEpoch == expected.navigationEpoch &&
            observedUrl == expected.finishedUrl &&
            (displayedUrl == null || displayedUrl == expected.finishedUrl)
    }

    fun cancelPendingBlankProbe() {
        activeProbeId.set(probeSequence.incrementAndGet())
        pendingBlankProbe.getAndSet(null)?.let { mainHandler.removeCallbacks(it) }
    }

    fun scheduleBlankProbe(
        view: WebView,
        expectation: BlankProbeExpectation,
        isStillCurrent: (BlankProbeExpectation) -> Boolean,
        onBlankConfirmed: () -> Unit,
    ) {
        val probeId = probeSequence.incrementAndGet()
        activeProbeId.set(probeId)
        val owned = expectation.copy(probeId = probeId)
        lateinit var probe: Runnable
        probe = Runnable {
            pendingBlankProbe.compareAndSet(probe, null)
            runCatching {
                if (!isStillCurrent(owned)) return@runCatching
                view.evaluateJavascript(BLANK_DOCUMENT_PROBE) { result ->
                    val confirmed = result?.removeSurrounding("\"", "\"") == BLANK_DOCUMENT_RESULT &&
                        isStillCurrent(owned)
                    if (confirmed && activeProbeId.compareAndSet(probeId, probeSequence.incrementAndGet()) &&
                        synchronized(this) { current.consumeBlankReport(owned) }
                    ) {
                        onBlankConfirmed()
                    }
                }
            }
        }
        pendingBlankProbe.getAndSet(probe)?.let(mainHandler::removeCallbacks)
        mainHandler.postDelayed(probe, BLANK_DOCUMENT_SETTLE_MILLIS)
    }

    val currentAttempt: Attempt? get() = current.get()

    companion object {
        const val MAX_RETIRED_DIGESTS = 16
        private const val BLANK_DOCUMENT_RESULT = "blank"
        private const val BLANK_DOCUMENT_SETTLE_MILLIS = 3_000L
        private val BLANK_DOCUMENT_PROBE = """
            (() => {
              const body = document.body;
              if (!body) return 'blank';
              const text = (body.innerText || '').trim();
              if (text.length > 0) return 'content';
              const visible = Array.from(body.querySelectorAll('*')).some((element) => {
                const rect = element.getBoundingClientRect();
                const style = getComputedStyle(element);
                return rect.width > 0 && rect.height > 0 &&
                  style.display !== 'none' && style.visibility !== 'hidden';
              });
              return visible ? 'content' : 'blank';
            })()
        """.trimIndent()
    }
}

// Finishes and errors use the same callback identity rules.
internal fun NavigationAttemptTracker.isStaleFinish(finishedUrl: String, displayedUrl: String?, epoch: Long): Boolean =
    isStaleError(finishedUrl, displayedUrl, epoch)

/**
 * WebView does not supply a navigation ID. Keep only fixed-size identities of
 * admitted targets and accepted redirect aliases, under the tracker monitor.
 * Independent admission revives a URL; callbacks alone cannot revive tombstones.
 */
private class NavigationCallbackOwnership {
    private val retiredDigests = linkedSetOf<String>()
    private val ownedAliasDigests = linkedSetOf<String>()
    private data class Provisional(val digest: String, val epoch: Long, val explicit: Boolean)
    private val provisional = mutableListOf<Provisional>()

    // Passive observations have no originating navigation ID. They may establish
    // a new identity, but only explicit admission can revive a tombstone.
    fun admit(url: String, epoch: Long, startedUrl: String?, explicit: Boolean): Boolean {
        val digest = urlDigest(url)
        val admitted = explicit || digest !in retiredDigests
        val isNewObservation = !ownsCurrent(url, startedUrl) || provisional.isEmpty()
        if (admitted && (explicit || isNewObservation)) {
            retiredDigests.remove(digest)
            enqueue(Provisional(digest, epoch, explicit))
        }
        return admitted
    }

    private fun enqueue(target: Provisional) {
        val index = provisional.indexOfFirst { it.digest == target.digest }
        val previous = provisional.getOrNull(index)
        if (previous != null && previous.epoch == target.epoch) {
            provisional[index] = previous.copy(explicit = previous.explicit || target.explicit)
        } else {
            if (index >= 0) provisional.removeAt(index)
            provisional.add(target)
            if (provisional.size > MAX_PROVISIONAL) retire(provisional.removeAt(0).digest)
        }
    }

    // A matched start/finish consumes its prefix, not successors independently
    // admitted after it. An unmatched start keeps only same-epoch explicit
    // successors (or observations before the first start).
    fun replace(startedUrl: String?, newUrl: String, epoch: Long) {
        val digest = urlDigest(newUrl)
        val index = provisional.indexOfFirst { it.digest == digest }
        val successors = if (index >= 0) {
            provisional.drop(index + 1).filter { it.epoch >= epoch }
        } else {
            val previousDigest = startedUrl?.let(::urlDigest)
            provisional.filter {
                it.epoch == epoch && (it.explicit || startedUrl == null) &&
                    it.digest != previousDigest && it.digest !in ownedAliasDigests
            }
        }
        startedUrl?.let { retire(urlDigest(it)) }
        ownedAliasDigests.forEach(::retire)
        ownedAliasDigests.clear()
        provisional.filterNot { it in successors }.forEach { retire(it.digest) }
        provisional.clear()
        provisional.addAll(successors)
        successors.forEach { retiredDigests.remove(it.digest) }
        retiredDigests.remove(digest)
    }

    fun rebindEpoch(previous: Long, next: Long) {
        if (previous == next) return
        for (index in provisional.indices) {
            val target = provisional[index]
            if (target.epoch == previous) provisional[index] = target.copy(epoch = next)
        }
    }

    fun recordAlias(url: String, startedUrl: String?) {
        val digest = urlDigest(url)
        if (url != startedUrl) {
            ownedAliasDigests.addBounded(digest, MAX_OWNED_ALIASES)?.let(::retire)
        }
    }

    fun ownsProvisional(url: String, epoch: Long): Boolean =
        provisional.any { it.epoch == epoch && it.digest == urlDigest(url) }

    fun ownsCurrent(url: String, startedUrl: String?): Boolean =
        url == startedUrl || urlDigest(url) in ownedAliasDigests

    fun retiredSnapshot(): Set<String> = retiredDigests.toSet()

    fun isStale(
        existing: NavigationAttemptTracker.Attempt?,
        url: String,
        displayedUrl: String?,
        epoch: Long,
    ): Boolean {
        val digest = urlDigest(url)
        val knownCurrent = ownsCurrent(url, existing?.startedUrl)
        val startedDigest = existing?.startedUrl?.let(::urlDigest)
        val latestTarget = provisional.lastOrNull { it.epoch == epoch }
        val newTargetAdmitted = latestTarget != null &&
            latestTarget.digest != startedDigest && latestTarget.digest !in ownedAliasDigests
        val displayMismatch = existing?.startedUrl != null && displayedUrl != null && displayedUrl != url
        return when {
            latestTarget?.digest == digest -> false
            provisional.any { it.digest == digest } -> true
            digest in retiredDigests -> true
            existing == null -> false
            existing.navigationEpoch != epoch -> true
            knownCurrent -> newTargetAdmitted
            else -> displayMismatch
        }
    }

    private fun retire(digest: String) {
        retiredDigests.addBounded(digest, NavigationAttemptTracker.MAX_RETIRED_DIGESTS)
    }

    private companion object {
        const val MAX_OWNED_ALIASES = 8
        const val MAX_PROVISIONAL = 4
    }
}

private fun AtomicReference<NavigationAttemptTracker.Attempt?>.consumeBlankReport(
    expected: NavigationAttemptTracker.BlankProbeExpectation,
): Boolean {
    val existing = get() ?: return false
    val ownsAttempt = existing.attemptId == expected.attemptId &&
        existing.navigationEpoch == expected.navigationEpoch
    val mayReport = ownsAttempt && !existing.failed && !existing.blankReported
    return mayReport && compareAndSet(existing, existing.copy(blankReported = true))
}

private fun urlDigest(url: String): String =
    MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

private fun LinkedHashSet<String>.addBounded(digest: String, limit: Int): String? {
    remove(digest)
    add(digest)
    return if (size > limit) first().also { remove(it) } else null
}
