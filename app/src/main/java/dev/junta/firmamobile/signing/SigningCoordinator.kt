package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSigningSnapshot
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.network.ProfileHttpRoute
import dev.junta.firmamobile.network.TunnelRouteEvent
import dev.junta.firmamobile.network.TunnelRouteStage
import dev.junta.firmamobile.network.TrustedOrigin
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.CompatibilityStatus
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.profile.ProtocolOperation
import dev.junta.firmamobile.profile.SignatureAlgorithm as ProfileSignatureAlgorithm
import dev.junta.firmamobile.profile.SignatureFormat as ProfileSignatureFormat
import dev.junta.firmamobile.security.MonotonicSecurityTime
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

sealed interface SigningUiState {
    data object Idle : SigningUiState

    data class AwaitingConfirmation(
        val requestId: UUID,
        val siteHost: String,
        val profileName: String,
        val compatibilityStatus: CompatibilityStatus,
        val safeDescription: String,
        val format: String,
        val algorithm: String,
        val certificateOwner: String,
        val requiresLegacySha1Warning: Boolean,
        val batchDocumentReview: BatchSigningDocumentReview? = null,
        val documentConsent: DocumentConsentEvidence = DocumentConsentEvidence.unavailable(),
        val operationDescription: SigningOperationDescription = SigningOperationDescription.Literal(safeDescription),
    ) : SigningUiState

    data class Signing(val requestId: UUID) : SigningUiState

    data class ConnectingSecurely(val requestId: UUID) : SigningUiState

    data class Completed(val requestId: UUID) : SigningUiState

    data class Failed(
        val requestId: UUID?,
        val code: SigningErrorCode,
    ) : SigningUiState
}

sealed interface SigningPreparationResult {
    data class Ready(val requestId: UUID) : SigningPreparationResult

    data class Rejected(val code: SigningErrorCode) : SigningPreparationResult
}

sealed interface SigningExecutionResult {
    data class Delivered(val requestId: UUID) : SigningExecutionResult

    data class Failed(val code: SigningErrorCode) : SigningExecutionResult
}

enum class SigningCancelReason(
    internal val code: SigningErrorCode,
    internal val abandonReply: Boolean,
) {
    USER(SigningErrorCode.USER_CANCELLED, false),
    JAVASCRIPT(SigningErrorCode.USER_CANCELLED, true),
    NAVIGATION(SigningErrorCode.NAVIGATION_CHANGED, false),
    RELOAD(SigningErrorCode.NAVIGATION_CHANGED, false),
    CERTIFICATE_LOCKED(SigningErrorCode.CERTIFICATE_LOCKED, false),
    BACKGROUND(SigningErrorCode.CERTIFICATE_LOCKED, true),
}

class SigningCoordinator internal constructor(
    private val certificateSession: CertificateSession,
    adapter: SigningProtocolAdapter,
    private val localSignatureEngine: LocalSignatureEngine,
    private val currentOrigin: () -> TrustedOrigin?,
    private val currentNavigationEpoch: () -> Long = { 0L },
    private val currentPageUrl: () -> String? = { null },
    private val clock: Clock = Clock.systemUTC(),
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
    private val pendingStore: PendingSignRequestStore = PendingSignRequestStore(
        clock = clock,
        monotonicNanos = monotonicNanos,
    ),
    private val expiryScheduler: SigningExpiryScheduler,
    private val adapterResolver: (SigningProtocolId) -> SigningProtocolAdapter? = { id ->
        adapter.takeIf { it.id == id }
    },
    private val profileRegistry: dev.junta.firmamobile.profile.SiteProfileRegistry =
        BuiltInSiteProfiles.runtimeRegistry,
    private val bindingRegistry: ProtocolAdapterRegistry = BuiltInProtocolAdapterRegistry.registry,
) : AutoCloseable {
    private val mutableState = MutableStateFlow<SigningUiState>(SigningUiState.Idle)
    val state: StateFlow<SigningUiState> = mutableState.asStateFlow()

    private var pending: Operation? = null
    private var active: Operation? = null
    private var closed = false

    @Synchronized
    fun prepare(
        request: NormalizedSignRequest,
        reply: SigningReplySink,
    ): SigningPreparationResult {
        val boundaryError = validateBoundary(request, reply)
        if (boundaryError != null) return reject(request, reply, boundaryError)
        val profile = profileRegistry.profile(ProfileId(request.context.profileId))
            ?: return reject(request, reply, SigningErrorCode.PROFILE_NOT_ACTIVE)
        val operationAdapter = adapterResolver(request.protocolId)
            ?: return reject(request, reply, SigningErrorCode.UNSUPPORTED_PROTOCOL)
        if (pending != null || active != null) {
            return reject(request, reply, SigningErrorCode.PROTOCOL_FAILED)
        }
        val certificateSnapshot = certificateSession.signingSnapshot()
            ?: return reject(request, reply, SigningErrorCode.CERTIFICATE_LOCKED)
        if (certificateSession.identityForSigning(certificateSnapshot)?.supportsPortalSigning() == false) {
            certificateSnapshot.close()
            return reject(request, reply, SigningErrorCode.UNSUPPORTED_CERTIFICATE_KEY)
        }
        val payloadFingerprint = try {
            request.withPayload(::sha256)
        } catch (_: Exception) {
            certificateSnapshot.close()
            return reject(request, reply, SigningErrorCode.INVALID_REQUEST)
        }
        val documentConsent = try {
            operationAdapter.documentConsent(request)
        } catch (_: Exception) {
            payloadFingerprint.fill(0)
            certificateSnapshot.close()
            return reject(request, reply, SigningErrorCode.INVALID_REQUEST)
        }
        if (!documentConsent.matches(request)) {
            documentConsent.close()
            payloadFingerprint.fill(0)
            certificateSnapshot.close()
            return reject(request, reply, SigningErrorCode.PAYLOAD_CHANGED)
        }
        val summary = try {
            pendingStore.put(request)
        } catch (_: Exception) {
            documentConsent.close()
            payloadFingerprint.fill(0)
            certificateSnapshot.close()
            return reject(request, reply, SigningErrorCode.INVALID_REQUEST)
        }
        val operation = Operation(
            summary = summary,
            payloadFingerprint = payloadFingerprint,
            certificateSnapshot = certificateSnapshot,
            reply = reply,
            adapter = operationAdapter,
            documentConsent = documentConsent,
        )
        val expiryDelay = MonotonicSecurityTime.remaining(
            summary.observedAtMonotonicNanos,
            summary.lifetimeNanos,
            monotonicNanos(),
        )
        if (expiryDelay.isZero) {
            pendingStore.clear(ConsumeError.REQUEST_EXPIRED)
            operation.clearSensitive()
            return reject(request, reply, SigningErrorCode.REQUEST_EXPIRED)
        }
        registerExpiry(request, operation, expiryDelay)?.let { return it }
        mutableState.value = SigningUiState.AwaitingConfirmation(
            requestId = summary.requestId,
            siteHost = summary.context.origin.host,
            profileName = profile.displayName,
            compatibilityStatus = profile.compatibilityStatus,
            safeDescription = summary.safeDescription,
            format = summary.format.displayName(),
            algorithm = summary.algorithm.displayName(),
            certificateOwner = certificateSnapshot.summary.ownerName,
            requiresLegacySha1Warning = summary.algorithm == SigningAlgorithm.SHA1_WITH_RSA,
            documentConsent = documentConsent,
        )
        return SigningPreparationResult.Ready(summary.requestId)
    }

    /** Called under the prepare lock. The scheduler may fire inline before returning its handle. */
    private fun registerExpiry(
        request: NormalizedSignRequest,
        operation: Operation,
        delay: Duration,
    ): SigningPreparationResult.Rejected? {
        val rejected = if (closed) {
            pendingStore.clear(ConsumeError.CANCELLED)
            operation.clearSensitive()
            reject(request, operation.reply, SigningErrorCode.PROTOCOL_FAILED)
        } else {
            pending = operation
            val failed = try {
                operation.attachExpiry(expiryScheduler.schedule(delay) { expirePending(operation) })
                false
            } catch (_: Exception) {
                true
            }
            when {
                failed && pending === operation -> {
                    pending = null
                    pendingStore.clear(ConsumeError.CANCELLED)
                    operation.clearSensitive()
                    reject(request, operation.reply, SigningErrorCode.PROTOCOL_FAILED)
                }
                !closed && pending === operation -> null
                else -> SigningPreparationResult.Rejected(
                    operation.cancellationCode() ?: SigningErrorCode.REQUEST_EXPIRED,
                )
            }
        }
        return rejected
    }

    suspend fun confirm(requestId: UUID): SigningExecutionResult {
        val operation = synchronized(this) {
            if (closed) return@synchronized null
            val candidate = pending
            if (candidate == null || candidate.summary.requestId != requestId) return@synchronized null
            candidate.cancelExpiry()
            if (closed || pending !== candidate) return@synchronized null
            candidate.documentConsent.dismissDisplay()
            pending = null
            active = candidate
            mutableState.value = SigningUiState.Signing(requestId)
            candidate
        } ?: return SigningExecutionResult.Failed(SigningErrorCode.INVALID_REQUEST)

        var acceptedRequest: NormalizedSignRequest? = null
        try {
            if (!originStillMatches(operation)) {
                return fail(operation, SigningErrorCode.ORIGIN_NOT_ALLOWED)
            }
            val consumed = pendingStore.consume(
                PendingValidationContext(
                    requestId = operation.summary.requestId,
                    profileId = operation.summary.context.profileId,
                    profileVersion = operation.summary.context.profileVersion,
                    origin = operation.summary.context.origin,
                    navigationId = operation.summary.context.navigationId,
                    payloadFingerprint = operation.payloadFingerprint,
                ),
            )
            if (consumed is PendingConsumeResult.Rejected) {
                return fail(operation, consumed.error.toSigningError())
            }
            val accepted = consumed as PendingConsumeResult.Accepted
            val request = accepted.request
            acceptedRequest = request
            if (!isActive(operation) || !originStillMatches(operation)) {
                return fail(operation, SigningErrorCode.NAVIGATION_CHANGED)
            }
            // The store retained the exact request lineage; verify all fields and envelope locally.
            // Never ask an adapter to produce replacement evidence after consent.
            val consentMatches = operation.documentConsent.matches(request, accepted.documentConsentLineage)
            operation.documentConsent.close()
            if (!consentMatches) return fail(operation, SigningErrorCode.PAYLOAD_CHANGED)
            val identity = certificateSession.identityForSigning(operation.certificateSnapshot)
                ?: return fail(operation, SigningErrorCode.CERTIFICATE_LOCKED)
            val revocableIdentity = certificateSession.revocableIdentityForSigning(operation.certificateSnapshot)
                ?: return fail(operation, SigningErrorCode.CERTIFICATE_LOCKED)
            val preSign = when (
                val prepared = runPhase(discard = { result: ProtocolPrepareResult ->
                    if (result is ProtocolPrepareResult.Success) result.preSign.close()
                }) { operation.adapter.prepare(request, identity.chain) }
            ) {
                is ProtocolPrepareResult.Failure -> return fail(operation, prepared.code)
                is ProtocolPrepareResult.Success -> prepared.preSign
            }
            val completion = preSign.use { ownedPreSign ->
                operationValidationError(operation, identity)?.let { code ->
                    return fail(operation, code)
                }
                val localSignature = when (
                    val local = runPhase(discard = { result: LocalSignatureResult ->
                        if (result is LocalSignatureResult.Success) result.signature.close()
                    }) {
                        ownedPreSign.withBytesToSign { bytes ->
                            localSignatureEngine.sign(bytes, revocableIdentity, request.algorithm)
                        }
                    }
                ) {
                    is LocalSignatureResult.Failure -> {
                        return fail(
                            operation,
                            operationValidationError(operation, identity)
                                ?: SigningErrorCode.LOCAL_SIGNATURE_FAILED,
                        )
                    }
                    is LocalSignatureResult.Success -> local.signature
                }
                try {
                    operationValidationError(operation, identity)?.let { code ->
                        return fail(operation, code)
                    }
                    runPhase(discard = { result: ProtocolCompletionResult ->
                        if (result is ProtocolCompletionResult.Success) result.signature.close()
                    }) { operation.adapter.complete(request, ownedPreSign, localSignature) }
                } finally {
                    localSignature.close()
                }
            }
            val finalSignature = when (completion) {
                is ProtocolCompletionResult.Failure -> return fail(operation, completion.code)
                is ProtocolCompletionResult.Success -> completion.signature
            }
            val finalValidationError = operationValidationError(operation, identity)
            if (finalValidationError != null) {
                finalSignature.close()
                return fail(operation, finalValidationError)
            }
            val certificateDer = try {
                identity.certificate.encoded
            } catch (_: Exception) {
                finalSignature.close()
                return fail(operation, SigningErrorCode.RESULT_DELIVERY_FAILED)
            }
            if (!operation.claimFlow()) {
                finalSignature.close()
                certificateDer.fill(0)
                return SigningExecutionResult.Failed(
                    operation.cancellationCode() ?: SigningErrorCode.RESULT_DELIVERY_FAILED,
                )
            }
            val delivered = try {
                operation.reply.success(finalSignature, certificateDer)
            } catch (_: Exception) {
                false
            } finally {
                finalSignature.close()
                certificateDer.fill(0)
            }
            if (!delivered) {
                synchronized(this) {
                    if (!closed && active === operation && operation.cancellationCode() == null) {
                        mutableState.value = SigningUiState.Failed(
                            operation.summary.requestId,
                            SigningErrorCode.RESULT_DELIVERY_FAILED,
                        )
                    }
                }
                return SigningExecutionResult.Failed(SigningErrorCode.RESULT_DELIVERY_FAILED)
            }
            synchronized(this) {
                if (active === operation) {
                    active = null
                    if (!closed) {
                        mutableState.value = SigningUiState.Completed(requestId)
                    }
                }
            }
            return SigningExecutionResult.Delivered(requestId)
        } catch (cancellation: CancellationException) {
            fail(
                operation,
                operation.cancellationCode() ?: SigningErrorCode.NAVIGATION_CHANGED,
            )
            throw cancellation
        } catch (_: Exception) {
            return fail(operation, SigningErrorCode.PROTOCOL_FAILED)
        } finally {
            acceptedRequest?.close()
            operation.clearSensitive()
            synchronized(this) {
                // A completion observer may already have prepared the next request.
                if (active === operation) {
                    pendingStore.clear(ConsumeError.CANCELLED)
                    active = null
                }
            }
        }
    }

    /** Keep validation on the caller and close results lost on cancellation at dispatcher return. */
    private suspend fun <T : Any> runPhase(discard: (T) -> Unit, block: suspend () -> T): T {
        val produced = AtomicReference<T?>(null)
        try {
            val result = withContext(Dispatchers.Default) {
                block().also { produced.set(it) }
            }
            produced.set(null)
            return result
        } finally {
            produced.getAndSet(null)?.let(discard)
        }
    }

    @Synchronized
    internal fun onTunnelRouteEvent(requestId: UUID, event: TunnelRouteEvent): Boolean {
        val operation = active ?: return false
        if (closed || operation.summary.requestId != requestId || operation.cancellationCode() != null) {
            return false
        }

        if (event.route == ProfileHttpRoute.SECURE_TUNNEL) {
            mutableState.value = when (event.stage) {
                TunnelRouteStage.TUNNEL_CONNECTING -> when (val current = mutableState.value) {
                    is SigningUiState.Signing -> if (current.requestId == requestId) {
                        SigningUiState.ConnectingSecurely(requestId)
                    } else {
                        current
                    }
                    else -> current
                }
                TunnelRouteStage.TUNNEL_ESTABLISHED,
                TunnelRouteStage.TUNNEL_FAILED,
                -> when (val current = mutableState.value) {
                    is SigningUiState.ConnectingSecurely -> if (current.requestId == requestId) {
                        SigningUiState.Signing(requestId)
                    } else {
                        current
                    }
                    else -> current
                }
                TunnelRouteStage.DIRECT_FAILED_PRE_HTTP -> mutableState.value
            }
        }
        return true
    }

    fun cancel(
        reason: SigningCancelReason,
        requestId: UUID? = null,
    ): Boolean {
        val operation = synchronized(this) {
            val candidate = pending?.takeIf { requestId == null || it.summary.requestId == requestId }
                ?: active?.takeIf { requestId == null || it.summary.requestId == requestId }
                ?: return false
            if (!candidate.claimCancellation(reason.code)) return false
            candidate.documentConsent.close()
            if (pending === candidate) {
                pending = null
                pendingStore.clear(ConsumeError.CANCELLED)
                candidate.clearSensitive()
            }
            mutableState.value = SigningUiState.Idle
            candidate
        }
        if (reason.abandonReply) {
            operation.reply.abandon()
        } else {
            operation.reply.failure(reason.code)
        }
        return true
    }

    @Synchronized
    fun dismissTerminalState() {
        if (mutableState.value is SigningUiState.Completed ||
            mutableState.value is SigningUiState.Failed
        ) {
            mutableState.value = SigningUiState.Idle
        }
    }

    override fun close() {
        val cancelled = synchronized(this) {
            closed = true
            val candidate = pending ?: active
            val claimed = candidate?.takeIf {
                it.claimCancellation(SigningCancelReason.BACKGROUND.code)
            }
            pending?.clearSensitive()
            pending = null
            pendingStore.clear(ConsumeError.CANCELLED)
            active?.documentConsent?.close()
            mutableState.value = SigningUiState.Idle
            claimed
        }
        if (cancelled != null) {
            runCatching { cancelled.reply.abandon() }
        }
    }

    private fun validateBoundary(
        request: NormalizedSignRequest,
        reply: SigningReplySink,
    ): SigningErrorCode? {
        if (closed) return SigningErrorCode.PROTOCOL_FAILED
        if (reply.requestId != request.requestId) return SigningErrorCode.INVALID_REQUEST
        val profileId = runCatching { ProfileId(request.context.profileId) }.getOrNull()
            ?: return SigningErrorCode.PROFILE_NOT_ACTIVE
        val profile = profileRegistry.profile(profileId)
            ?: return SigningErrorCode.PROFILE_NOT_ACTIVE
        if (request.context.profileVersion != profile.profileVersion) return SigningErrorCode.PROFILE_NOT_ACTIVE
        if (profile.initiatorOrigins.none { it.toTrustedOrigin() == request.context.origin }) {
            return SigningErrorCode.ORIGIN_NOT_ALLOWED
        }
        val operation = profile.operationPolicies[ProtocolOperation.SIGN]
            ?: return SigningErrorCode.UNSUPPORTED_PROTOCOL
        val binding = bindingRegistry.resolve(profileId, ProtocolOperation.SIGN)
            ?: return SigningErrorCode.UNSUPPORTED_PROTOCOL
        if (binding.signingProtocolId != request.protocolId ||
            adapterResolver(request.protocolId)?.id != request.protocolId
        ) return SigningErrorCode.UNSUPPORTED_PROTOCOL
        val expectedAlgorithm = when (request.algorithm) {
            SigningAlgorithm.SHA1_WITH_RSA -> ProfileSignatureAlgorithm.SHA1_WITH_RSA
            SigningAlgorithm.SHA256_WITH_RSA -> ProfileSignatureAlgorithm.SHA256_WITH_RSA
            SigningAlgorithm.SHA384_WITH_RSA,
            SigningAlgorithm.SHA256_WITH_ECDSA,
            SigningAlgorithm.SHA384_WITH_ECDSA,
            SigningAlgorithm.SHA512_WITH_ECDSA -> return SigningErrorCode.UNSUPPORTED_PROTOCOL
            SigningAlgorithm.SHA512_WITH_RSA -> ProfileSignatureAlgorithm.SHA512_WITH_RSA
        }
        val expectedFormat = when (request.format) {
            SigningFormat.CADES -> ProfileSignatureFormat.CADES
            SigningFormat.PADES -> ProfileSignatureFormat.PADES
            SigningFormat.XADES -> ProfileSignatureFormat.XADES
        }
        if (expectedAlgorithm !in operation.algorithms || expectedFormat != operation.format) {
            return SigningErrorCode.UNSUPPORTED_PROTOCOL
        }
        if (MonotonicSecurityTime.isExpiredOrInvalid(
                request.observedAtMonotonicNanos,
                REQUEST_LIFETIME_NANOS,
                monotonicNanos(),
            )
        ) return SigningErrorCode.REQUEST_EXPIRED
        if (currentOriginSafely() != request.context.origin) {
            return SigningErrorCode.ORIGIN_NOT_ALLOWED
        }
        if (currentNavigationEpochSafely() != request.context.navigationEpoch ||
            !pageUrlStillMatches(request.context.pageUrl)
        ) {
            return SigningErrorCode.NAVIGATION_CHANGED
        }
        return null
    }

    private fun reject(
        request: NormalizedSignRequest,
        reply: SigningReplySink,
        code: SigningErrorCode,
    ): SigningPreparationResult.Rejected {
        request.close()
        if (reply !== pending?.reply && reply !== active?.reply) runCatching { reply.failure(code) }
        if (!closed && pending == null && active == null) {
            mutableState.value = SigningUiState.Failed(request.requestId, code)
        }
        return SigningPreparationResult.Rejected(code)
    }

    private fun fail(
        operation: Operation,
        code: SigningErrorCode,
    ): SigningExecutionResult.Failed {
        pendingStore.clear(ConsumeError.CANCELLED)
        if (operation.claimFlow()) {
            runCatching { operation.reply.failure(code) }
        }
        val cancellationCode = operation.cancellationCode()
        synchronized(this) {
            if (!closed && active === operation && cancellationCode == null) {
                mutableState.value = SigningUiState.Failed(operation.summary.requestId, code)
            }
        }
        return SigningExecutionResult.Failed(cancellationCode ?: code)
    }

    private fun expirePending(expected: Operation) {
        val operation = synchronized(this) {
            val candidate = pending?.takeIf { it === expected } ?: return
            if (!candidate.claimFlow()) return
            pending = null
            pendingStore.clear(ConsumeError.REQUEST_EXPIRED)
            candidate.clearSensitive()
            mutableState.value = SigningUiState.Failed(
                candidate.summary.requestId,
                SigningErrorCode.REQUEST_EXPIRED,
            )
            candidate
        }
        runCatching { operation.reply.failure(SigningErrorCode.REQUEST_EXPIRED) }
    }

    @Synchronized
    private fun isActive(operation: Operation): Boolean =
        !closed && active === operation && operation.cancellationCode() == null

    private fun operationValidationError(
        operation: Operation,
        identity: UnlockedIdentity,
    ): SigningErrorCode? {
        operation.cancellationCode()?.let { return it }
        if (!isActive(operation)) return SigningErrorCode.NAVIGATION_CHANGED
        if (MonotonicSecurityTime.isExpiredOrInvalid(
                operation.summary.observedAtMonotonicNanos,
                operation.summary.lifetimeNanos,
                monotonicNanos(),
            )
        ) return SigningErrorCode.REQUEST_EXPIRED
        if (!originStillMatches(operation)) return SigningErrorCode.NAVIGATION_CHANGED
        if (certificateSession.identityForSigning(operation.certificateSnapshot) !== identity) {
            return SigningErrorCode.CERTIFICATE_LOCKED
        }
        return operation.cancellationCode()
    }

    private fun originStillMatches(operation: Operation): Boolean =
        currentOriginSafely() == operation.summary.context.origin &&
            currentNavigationEpochSafely() == operation.summary.context.navigationEpoch &&
            pageUrlStillMatches(operation.summary.context.pageUrl)

    private fun pageUrlStillMatches(boundPageUrl: String?): Boolean =
        boundPageUrl == null || currentPageUrlSafely() == boundPageUrl

    private fun currentPageUrlSafely(): String? = try {
        currentPageUrl()
    } catch (_: Exception) {
        null
    }

    private fun currentOriginSafely(): TrustedOrigin? = try {
        currentOrigin()
    } catch (_: Exception) {
        null
    }

    private fun currentNavigationEpochSafely(): Long = try {
        currentNavigationEpoch().takeIf { it >= 0L } ?: Long.MIN_VALUE
    } catch (_: Exception) {
        Long.MIN_VALUE
    }

    private fun sha256(payload: ByteArray): ByteArray =
        MessageDigest.getInstance(SHA_256).digest(payload)

    private fun ConsumeError.toSigningError(): SigningErrorCode = when (this) {
        ConsumeError.REQUEST_EXPIRED -> SigningErrorCode.REQUEST_EXPIRED
        ConsumeError.PROFILE_CHANGED -> SigningErrorCode.PROFILE_NOT_ACTIVE
        ConsumeError.ORIGIN_CHANGED -> SigningErrorCode.ORIGIN_NOT_ALLOWED
        ConsumeError.NAVIGATION_CHANGED -> SigningErrorCode.NAVIGATION_CHANGED
        ConsumeError.PAYLOAD_CHANGED -> SigningErrorCode.PAYLOAD_CHANGED
        ConsumeError.NOT_FOUND,
        ConsumeError.ALREADY_CONSUMED,
        ConsumeError.CANCELLED,
        -> SigningErrorCode.INVALID_REQUEST
    }

    private fun SigningFormat.displayName(): String = when (this) {
        SigningFormat.CADES -> "CAdES"
        SigningFormat.PADES -> "PAdES"
        SigningFormat.XADES -> "XAdES"
    }

    private fun SigningAlgorithm.displayName(): String = when (this) {
        SigningAlgorithm.SHA1_WITH_RSA -> "SHA1withRSA"
        SigningAlgorithm.SHA256_WITH_RSA -> "SHA256withRSA"
        SigningAlgorithm.SHA256_WITH_ECDSA -> "SHA256withECDSA"
        SigningAlgorithm.SHA384_WITH_RSA -> "SHA384withRSA"
        SigningAlgorithm.SHA384_WITH_ECDSA -> "SHA384withECDSA"
        SigningAlgorithm.SHA512_WITH_RSA -> "SHA512withRSA"
        SigningAlgorithm.SHA512_WITH_ECDSA -> "SHA512withECDSA"
    }

    private class Operation(
        val summary: PendingSignSummary,
        val payloadFingerprint: ByteArray,
        val certificateSnapshot: CertificateSigningSnapshot,
        val reply: SigningReplySink,
        val adapter: SigningProtocolAdapter,
        val documentConsent: DocumentConsentEvidence,
    ) {
        private val terminalClaim = AtomicReference<TerminalClaim?>(null)
        private var expiryHandle: SigningExpiryHandle? = null
        private var cleared = false

        fun claimFlow(): Boolean = terminalClaim.compareAndSet(null, TerminalClaim.Flow)

        fun claimCancellation(code: SigningErrorCode): Boolean =
            terminalClaim.compareAndSet(null, TerminalClaim.Cancellation(code))

        fun cancellationCode(): SigningErrorCode? =
            (terminalClaim.get() as? TerminalClaim.Cancellation)?.code

        @Synchronized
        fun attachExpiry(handle: SigningExpiryHandle) {
            if (cleared) {
                handle.cancel()
                return
            }
            check(expiryHandle == null)
            expiryHandle = handle
        }

        @Synchronized
        fun cancelExpiry() {
            expiryHandle?.cancel()
            expiryHandle = null
        }

        @Synchronized
        fun clearSensitive() {
            if (cleared) return
            cleared = true
            expiryHandle?.cancel()
            expiryHandle = null
            payloadFingerprint.fill(0)
            documentConsent.close()
            certificateSnapshot.close()
        }
    }

    private sealed interface TerminalClaim {
        data object Flow : TerminalClaim

        data class Cancellation(val code: SigningErrorCode) : TerminalClaim
    }

    private companion object {
        const val SHA_256 = "SHA-256"
        val REQUEST_LIFETIME: Duration = Duration.ofMinutes(2)
        val REQUEST_LIFETIME_NANOS: Long = MonotonicSecurityTime.durationNanos(REQUEST_LIFETIME)
    }
}
