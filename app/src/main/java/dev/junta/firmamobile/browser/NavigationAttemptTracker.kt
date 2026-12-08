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
        val hasStarted: Boolean = false,
        val retryGetUrl: String? = null,
    ) {
        val hasSettledDocumentIdentity: Boolean get() = hasStarted && !failed
    }

    data class Failure(val retryGetUrl: String?)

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
    // Main-thread presentation dispatch must not outlive a newer admission/start/terminal callback.
    private var presentationRevision = 0L
    private var presentationSettled = false
    private var pendingEpochRebindId: Long? = null

    /** Passive IO observations cannot revive tombstones or duplicate an admitted request. */
    @Synchronized
    fun onProvisionalNavigation(
        url: String,
        epoch: Long,
        explicit: Boolean = true,
        isPost: Boolean = false,
        retryGetUrl: String? = null,
    ): Long? {
        val confirmedGet = retryGetUrl.takeIf { !isPost && it == url }
        val existing = current.get()
        val known = ownership.provisionalFor(url, epoch) != null
        val sameDocument = ownership.ownsCurrent(url, existing?.startedUrl)
        val settledDocument = presentationSettled && existing?.hasSettledDocumentIdentity == true
        val newSameDocument = settledDocument || existing.hasDifferentEpochOutsideStart(epoch, pendingEpochRebindId)
        val distinctObservation = !known && (!sameDocument || newSameDocument)
        val admitted = (explicit || distinctObservation) &&
            ownership.admit(
                NavigationCallbackOwnership.Provisional(
                    urlDigest(url), epoch, explicit,
                    awaitsFreshStart = sameDocument && existing?.hasStarted == true,
                    retryGetUrl = confirmedGet,
                ),
                sameDocument,
            )
        if (admitted) {
            current.updateAndGet { it?.copy(retryGetUrl = null) }
            cancelPendingBlankProbe()
            presentationSettled = false
            return ++presentationRevision
        }
        // A main-frame non-GET may arrive before or after onPageStarted consumed the queue.
        val revoked = if (explicit || confirmedGet != null) false else {
            val queued = ownership.clearRetryTargets(url, epoch)
            current.revokeObservedGet(url, epoch) || queued
        }
        return if (revoked) ++presentationRevision else null
    }

    val presentationRevisionSnapshot: Long
        @Synchronized get() = presentationRevision

    @Synchronized
    fun onStart(url: String, epoch: Long, awaitingEpochRebind: Boolean = false): Attempt {
        cancelPendingBlankProbe()
        presentationRevision++
        presentationSettled = false
        val retryGetUrl = ownership.provisionalFor(url, epoch)?.retryGetUrl
        ownership.replace(current.get()?.startedUrl, url, epoch)
        val attempt = Attempt(sequence.incrementAndGet(), url, epoch, hasStarted = true, retryGetUrl = retryGetUrl)
        current.set(attempt)
        pendingEpochRebindId = attempt.attemptId.takeIf { awaitingEpochRebind }
        return attempt
    }

    val retiredDigestSnapshot: Set<String>
        @Synchronized get() = ownership.retiredSnapshot

    @Synchronized
    fun rebindStartedAttemptEpoch(started: Attempt, epoch: Long) {
        if (pendingEpochRebindId != started.attemptId) return
        pendingEpochRebindId = null
        val existing = current.get() ?: return
        val sameStart = existing.attemptId == started.attemptId && existing.navigationEpoch == started.navigationEpoch
        if (sameStart && existing.hasStarted && epoch >= started.navigationEpoch) {
            ownership.rebindEpoch(existing.navigationEpoch, epoch)
            current.set(existing.copy(navigationEpoch = epoch))
        }
    }

    @Synchronized
    fun isStaleError(
        failedUrl: String,
        displayedUrl: String?,
        epoch: Long,
        requireKnownTarget: Boolean = false,
    ): Boolean {
        val existing = current.get()
        val known = (ownership.provisionalFor(failedUrl, epoch) != null) ||
            existing?.let { it.navigationEpoch == epoch && it.startedUrl == failedUrl } == true
        return (requireKnownTarget && !known) || ownership.isStale(existing, failedUrl, displayedUrl, epoch)
    }

    // The terminal callback consumes retry capability under the same monitor as admission.
    @Synchronized
    fun recordFailure(failedUrl: String, epoch: Long, displayedUrl: String?): Failure? {
        if (isStaleError(failedUrl, displayedUrl, epoch)) return null
        cancelPendingBlankProbe()
        val attempt = attemptForCallback(failedUrl, epoch)
        ownership.recordAlias(failedUrl, attempt.startedUrl)
        current.set(attempt.copy(failed = true, failedUrl = failedUrl, retryGetUrl = null))
        presentationRevision++
        presentationSettled = true
        return Failure(attempt.retryGetUrl.takeIf { it == failedUrl })
    }

    @Synchronized
    fun snapshotForFinish(finishedUrl: String, epoch: Long, displayedUrl: String?): Attempt? {
        if (isStaleError(finishedUrl, displayedUrl, epoch)) return null
        val attempt = attemptForCallback(finishedUrl, epoch)
        ownership.recordAlias(finishedUrl, attempt.startedUrl)
        presentationRevision++
        presentationSettled = true
        return attempt.copy(retryGetUrl = null).also(current::set)
    }

    @Synchronized
    fun retireRetryTargets() {
        pendingEpochRebindId = null
        ownership.clearRetryTargets()
        current.updateAndGet { it?.copy(retryGetUrl = null) }
        presentationRevision++
    }

    private fun attemptForCallback(url: String, epoch: Long): Attempt {
        val existing = current.get()
        val provisional = ownership.provisionalFor(url, epoch) != null
        val newTarget = provisional &&
            (!ownership.ownsCurrent(url, existing?.startedUrl) || existing?.hasStarted != true)
        val replace = existing == null || existing.navigationEpoch != epoch || newTarget
        if (!replace) return checkNotNull(existing)
        val retryGetUrl = ownership.provisionalFor(url, epoch)?.retryGetUrl
        ownership.replace(existing?.startedUrl, url, epoch)
        val startedUrl = url.takeIf { provisional }
        // A promoted terminal target is a callback identity, not proof of a document start.
        return Attempt(sequence.incrementAndGet(), startedUrl, epoch, retryGetUrl = retryGetUrl).also(current::set)
    }

    val activeProbeIdSnapshot: Long get() = activeProbeId.get()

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

// A passive observation during a synchronous page-start epoch transfer is
// not evidence of another load of that same document.
private fun NavigationAttemptTracker.Attempt?.hasDifferentEpochOutsideStart(
    epoch: Long,
    pendingEpochRebindId: Long?,
): Boolean {
    val transferringStart = this != null && pendingEpochRebindId == attemptId
    return this?.navigationEpoch != epoch && !transferringStart
}

// Finishes and errors use the same callback identity rules.
internal fun NavigationAttemptTracker.isStaleFinish(finishedUrl: String, displayedUrl: String?, epoch: Long): Boolean =
    isStaleError(finishedUrl, displayedUrl, epoch)

internal fun NavigationAttemptTracker.markFailed(failedUrl: String, epoch: Long, displayedUrl: String?): Boolean =
    recordFailure(failedUrl, epoch, displayedUrl) != null

internal fun NavigationAttemptTracker.isCurrentForBlankProbe(
    expected: NavigationAttemptTracker.BlankProbeExpectation,
    currentEpoch: Long,
    observedUrl: String?,
    displayedUrl: String?,
): Boolean {
    val existing = currentAttempt ?: return false
    val probeMatches = expected.probeId == 0L || activeProbeIdSnapshot == expected.probeId
    return existing.attemptId == expected.attemptId &&
        probeMatches &&
        !existing.failed && !existing.blankReported &&
        existing.navigationEpoch == expected.navigationEpoch &&
        currentEpoch == expected.navigationEpoch &&
        observedUrl == expected.finishedUrl &&
        (displayedUrl == null || displayedUrl == expected.finishedUrl)
}


/**
 * WebView does not supply a navigation ID. Keep only fixed-size identities of
 * admitted targets and accepted redirect aliases, under the tracker monitor.
 * Independent admission revives a URL; callbacks alone cannot revive tombstones.
 */
private class NavigationCallbackOwnership {
    private val retiredDigests = linkedSetOf<String>()
    private val ownedAliasDigests = linkedSetOf<String>()
    data class Provisional(
        val digest: String,
        val epoch: Long,
        val explicit: Boolean,
        val awaitsFreshStart: Boolean,
        val retryGetUrl: String?,
    )
    private val provisional = mutableListOf<Provisional>()

    // Passive observations have no originating navigation ID. They may establish
    // a new identity, but only explicit admission can revive a tombstone.
    fun admit(target: Provisional, sameDocument: Boolean): Boolean {
        val allowed = target.explicit || target.digest !in retiredDigests
        val isNewObservation = !sameDocument || provisional.isEmpty()
        val admitted = allowed && (target.explicit || isNewObservation)
        if (admitted) {
            retiredDigests.remove(target.digest)
            enqueue(target)
        }
        return admitted
    }

    private fun enqueue(target: Provisional) {
        val index = provisional.indexOfFirst { it.digest == target.digest }
        val previous = provisional.getOrNull(index)
        if (previous != null && previous.epoch == target.epoch) {
            provisional[index] = previous.copy(
                explicit = previous.explicit || target.explicit,
                awaitsFreshStart = previous.awaitsFreshStart || target.awaitsFreshStart,
                retryGetUrl = target.retryGetUrl,
            )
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

    fun provisionalFor(url: String, epoch: Long): Provisional? {
        val digest = urlDigest(url)
        return provisional.lastOrNull { it.epoch == epoch && it.digest == digest }
    }

    fun clearRetryTargets(url: String? = null, epoch: Long? = null): Boolean {
        val digest = url?.let(::urlDigest)
        val latestDigest = provisional.lastOrNull { it.epoch == epoch }?.digest
        var changed = false
        for (index in provisional.indices) {
            val target = provisional[index]
            val matches = digest == null || target.digest == digest && target.epoch == epoch
            if (target.retryGetUrl != null && matches) {
                provisional[index] = target.copy(retryGetUrl = null)
                changed = true
            }
        }
        return changed && (digest == null || digest == latestDigest)
    }

    fun ownsCurrent(url: String, startedUrl: String?): Boolean =
        url == startedUrl || urlDigest(url) in ownedAliasDigests

    val retiredSnapshot: Set<String> get() = retiredDigests.toSet()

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
            // No WebView navigation ID exists: an explicit same-document reload
            // cannot own a terminal callback until its new start consumes admission.
            latestTarget?.digest == digest -> latestTarget.awaitsFreshStart && knownCurrent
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

private fun AtomicReference<NavigationAttemptTracker.Attempt?>.revokeObservedGet(url: String, epoch: Long): Boolean {
    val active = get() ?: return false
    return active.navigationEpoch == epoch && active.retryGetUrl == url &&
        compareAndSet(active, active.copy(retryGetUrl = null))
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
