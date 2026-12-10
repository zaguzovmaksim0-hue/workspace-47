package dev.junta.firmamobile.signing

import dev.junta.firmamobile.browser.NavigationId
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.security.BoundedReplayLedger
import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

enum class ConsumeError {
    NOT_FOUND,
    ALREADY_CONSUMED,
    REQUEST_EXPIRED,
    PROFILE_CHANGED,
    ORIGIN_CHANGED,
    NAVIGATION_CHANGED,
    PAYLOAD_CHANGED,
    CANCELLED,
}

data class PendingValidationContext(
    val requestId: UUID,
    val profileId: String,
    val profileVersion: Int,
    val origin: TrustedOrigin,
    val navigationId: NavigationId,
    internal val payloadFingerprint: ByteArray,
)

sealed interface PendingConsumeResult {
    data class Accepted(
        val request: NormalizedSignRequest,
        internal val documentConsentLineage: DocumentConsentLineage? = null,
    ) : PendingConsumeResult

    data class Rejected(val error: ConsumeError) : PendingConsumeResult
}

/** Opaque capability; only the store's private issued implementation is accepted. */
interface DocumentConsentLineage

private class IssuedDocumentConsentLineage(
    private val originalOwner: DocumentConsentOwner,
    private val consumedOwner: DocumentConsentOwner,
) : DocumentConsentLineage {
    fun isFor(owner: DocumentConsentOwner, request: NormalizedSignRequest): Boolean =
        originalOwner === owner && consumedOwner === request.documentConsentOwner

    override fun toString(): String = "DocumentConsentLineage(redacted)"
}

internal fun DocumentConsentLineage.isFor(owner: DocumentConsentOwner, request: NormalizedSignRequest): Boolean =
    (this as? IssuedDocumentConsentLineage)?.isFor(owner, request) == true

data class PendingSignSummary(
    val requestId: UUID,
    val context: SigningContext,
    val algorithm: SigningAlgorithm,
    val format: SigningFormat,
    val safeDescription: String,
    val expiresAt: Instant,
    internal val observedAtMonotonicNanos: Long,
    internal val lifetimeNanos: Long,
)

internal fun interface SensitiveSigningCopyObserver {
    fun onCleared(allZero: Boolean)
}

class PendingSignRequestStore internal constructor(
    private val clock: Clock = Clock.systemUTC(),
    private val lifetime: Duration = Duration.ofMinutes(2),
    private val observer: SensitiveSigningCopyObserver = SensitiveSigningCopyObserver {},
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
    replayRetention: Duration = DEFAULT_REPLAY_RETENTION,
    maxReplayEntries: Int = MAX_TRACKED_REQUEST_IDS,
) {
    private var pending: StoredRequest? = null
    private val lifetimeNanos = MonotonicSecurityTime.durationNanos(lifetime)
    private val replayLedger = BoundedReplayLedger<UUID>(
        monotonicNanos = monotonicNanos,
        retention = replayRetention,
        maxEntries = maxReplayEntries,
    )

    init {
        require(replayRetention >= lifetime) {
            "Replay retention must be at least request lifetime"
        }
    }

    @Synchronized
    fun put(request: NormalizedSignRequest): PendingSignSummary {
        val isCurrentId = pending?.summary?.requestId == request.requestId
        if (isCurrentId || replayLedger.contains(request.requestId)) {
            request.close()
            if (isCurrentId) clearPending(ConsumeError.ALREADY_CONSUMED)
            throw IllegalArgumentException("Duplicate signing request ID")
        }
        if (MonotonicSecurityTime.isExpiredOrInvalid(
                request.observedAtMonotonicNanos, lifetimeNanos, monotonicNanos(),
            )
        ) {
            request.close()
            throw IllegalArgumentException("Signing request is already expired")
        }
        if (request.payloadSize > MAX_PAYLOAD_BYTES || request.safeDescription.length > MAX_SAFE_DESCRIPTION_CHARS) {
            request.close()
            throw IllegalArgumentException("Signing request exceeds a closed bound")
        }
        if (!replayLedger.recordNew(request.requestId)) {
            request.close()
            throw IllegalStateException("Signing request replay window is full")
        }
        var payload: ByteArray? = null
        var fingerprint: ByteArray? = null
        var owned = false
        try {
            val copiedPayload = try { request.payloadCopy().also { payload = it } } finally { request.close() }
            val computedFingerprint = digest(copiedPayload).also { fingerprint = it }
            val summary = PendingSignSummary(
                requestId = request.requestId, context = request.context, algorithm = request.algorithm,
                format = request.format, safeDescription = request.safeDescription,
                expiresAt = request.context.observedAt.plus(lifetime),
                observedAtMonotonicNanos = request.observedAtMonotonicNanos, lifetimeNanos = lifetimeNanos,
            )
            // Only a fully admitted replacement owns the right to cancel the previous consent.
            clearPending(ConsumeError.CANCELLED)
            pending = StoredRequest(
                request.protocolId, request.documentConsentOwner, summary, copiedPayload, computedFingerprint,
            )
            owned = true
            return summary
        } finally {
            if (!owned) wipeCopies(payload, fingerprint)
        }
    }

    @Synchronized
    fun peek(): PendingSignSummary? {
        val current = pending ?: return null
        if (isExpired(current.summary)) {
            clearPending(ConsumeError.REQUEST_EXPIRED)
            return null
        }
        return current.summary
    }

    @Synchronized
    fun consume(expected: PendingValidationContext): PendingConsumeResult {
        val current = pending ?: return PendingConsumeResult.Rejected(
            if (replayLedger.contains(expected.requestId)) {
                ConsumeError.ALREADY_CONSUMED
            } else {
                ConsumeError.NOT_FOUND
            },
        )
        if (isExpired(current.summary)) {
            return rejectAndClear(ConsumeError.REQUEST_EXPIRED)
        }
        if (expected.requestId != current.summary.requestId) {
            return PendingConsumeResult.Rejected(ConsumeError.NOT_FOUND)
        }
        if (expected.profileId != current.summary.context.profileId ||
            expected.profileVersion != current.summary.context.profileVersion
        ) {
            return rejectAndClear(ConsumeError.PROFILE_CHANGED)
        }
        if (expected.origin != current.summary.context.origin) {
            return rejectAndClear(ConsumeError.ORIGIN_CHANGED)
        }
        if (expected.navigationId != current.summary.context.navigationId) {
            return rejectAndClear(ConsumeError.NAVIGATION_CHANGED)
        }
        if (expected.payloadFingerprint.size != SHA_256_BYTES) {
            return rejectAndClear(ConsumeError.PAYLOAD_CHANGED)
        }
        val payloadMatches = MessageDigest.isEqual(
            current.fingerprint,
            expected.payloadFingerprint,
        )
        if (!payloadMatches) {
            return rejectAndClear(ConsumeError.PAYLOAD_CHANGED)
        }

        val acceptedPayload = current.payload.copyOf()
        val accepted = NormalizedSignRequest(
            requestId = current.summary.requestId,
            protocolId = current.protocolId,
            context = current.summary.context,
            algorithm = current.summary.algorithm,
            format = current.summary.format,
            safeDescription = current.summary.safeDescription,
            payload = acceptedPayload,
            observedAtMonotonicNanos = current.summary.observedAtMonotonicNanos,
            payloadObserver = observer,
        )
        clearPending(ConsumeError.ALREADY_CONSUMED)
        return PendingConsumeResult.Accepted(
            accepted,
            IssuedDocumentConsentLineage(current.documentConsentOwner, accepted.documentConsentOwner),
        )
    }

    @Synchronized
    fun clear(reason: ConsumeError) {
        clearPending(reason)
    }

    private fun rejectAndClear(error: ConsumeError): PendingConsumeResult.Rejected {
        clearPending(error)
        return PendingConsumeResult.Rejected(error)
    }

    private fun clearPending(reason: ConsumeError) {
        val current = pending ?: return
        pending = null
        try {
            wipeCopies(current.payload, current.fingerprint)
        } finally {
            replayLedger.refresh(current.summary.requestId)
        }
    }

    private fun wipeCopies(payload: ByteArray?, fingerprint: ByteArray?) {
        try {
            payload?.clearAndReport()
        } finally {
            fingerprint?.clearAndReport()
        }
    }

    private fun isExpired(summary: PendingSignSummary): Boolean =
        MonotonicSecurityTime.isExpiredOrInvalid(
            summary.observedAtMonotonicNanos,
            summary.lifetimeNanos,
            monotonicNanos(),
        )

    private fun digest(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance(SHA_256).digest(bytes)

    private fun ByteArray.clearAndReport() {
        fill(0)
        val allZero = all { it == 0.toByte() }
        try {
            observer.onCleared(allZero)
        } catch (_: RuntimeException) {
            // Diagnostic observer failures must not interrupt zeroization or state transitions.
        }
    }

    private data class StoredRequest(
        val protocolId: SigningProtocolId,
        val documentConsentOwner: DocumentConsentOwner,
        val summary: PendingSignSummary,
        val payload: ByteArray,
        val fingerprint: ByteArray,
    )

    companion object {
        const val MAX_PAYLOAD_BYTES = 524_288
        private const val MAX_SAFE_DESCRIPTION_CHARS = 256
        private const val MAX_TRACKED_REQUEST_IDS = 1_024
        private val DEFAULT_REPLAY_RETENTION: Duration = Duration.ofMinutes(5)
        private const val SHA_256 = "SHA-256"
        private const val SHA_256_BYTES = 32
    }
}
