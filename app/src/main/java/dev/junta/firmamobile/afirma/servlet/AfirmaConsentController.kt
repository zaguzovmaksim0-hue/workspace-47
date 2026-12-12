package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.security.MonotonicSecurityTime
import dev.junta.firmamobile.signing.PdfPreviewSource
import java.io.Closeable
import java.security.MessageDigest
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Public facts only: never a session ID, cipher key, encoded payload or URL query. */
internal data class AfirmaConsentDetails(
    val sourceOrigin: String?,
    val destination: String,
    val operation: String,
    val format: String?,
    val algorithm: String?,
    val payloadBytes: Int,
    val payloadSha256: String?,
    val serviceDestinations: List<String> = emptyList(),
    val batchItems: Int? = null,
    val delegatedSigning: Boolean = false,
    val requiresExactCertificate: Boolean = false,
    val providedDigestAlgorithm: String? = null,
    val providedDigestItems: Int = 0,
    val signaturePolicySummary: String? = null,
    val signaturePolicyItems: Int = 0,
    val batchReview: NativeBatchConsentReview? = null,
    val externalContext: ExternalAfirmaContext? = null,
    val multiPhaseFormat: NativeMultiPhaseFormat? = null,
    val visibleSignaturePage: Int? = null,
    val visibleSignaturePosition: String? = null,
    val counterSignScope: NativeCounterSignScope? = null,
)

internal sealed interface AfirmaResultSummary {
    data object ServiceResult : AfirmaResultSummary
    data class Batch(val documents: Int, val positive: Int) : AfirmaResultSummary
}

internal interface PreparedAfirmaOperation : Closeable {
    val details: AfirmaConsentDetails
    val invoiceReview: FacturaeReviewData? get() = null
    val fileTransfer: AfirmaFileTransfer? get() = null
    val fileInput: AfirmaFileInput? get() = null
    val pdfPreviews: Map<Int, PdfPreviewSource?> get() = emptyMap()
    val resultSummary: AfirmaResultSummary? get() = null
    val batchReceipt: NativeBatchReceipt? get() = null
    fun certificateCompatible(identity: UnlockedIdentity): Boolean
    fun detailsForIdentity(identity: UnlockedIdentity): AfirmaConsentDetails = details
    /** Implementations call authorizeUpload immediately before the one upload.
     * It must return to the caller's UI dispatcher and revalidate ownership. */
    suspend fun execute(identity: UnlockedIdentity, authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult
    /** Revalidate ownership between phases without consuming the single final
     * upload permission. Default keeps existing one-stage operations unchanged. */
    suspend fun executeWithCheckpoints(identity: UnlockedIdentity, checkpoint: suspend () -> Unit,
        authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
        checkpoint()
        return execute(identity, authorizeUpload)
    }
    /** Optional one-shot CANCEL notification, never uses a personal key or document.
     * The caller must explicitly authorize before upload. Unsupported operations
     * return NOT_SENT; implementations share a terminal gate with execute. */
    suspend fun notifyCancellation(authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult = AfirmaDeliveryResult.NOT_SENT
}

internal enum class AfirmaConsentPhase { REVIEW, WORKING, SENDING, CANCELLING, FINISHED }
internal enum class AfirmaConsentProblem { LOCKED, INCOMPATIBLE, EXPIRED, CANCELLED, FAILED, ACKNOWLEDGED, HANDED_TO_PAGE, REJECTED, UNCERTAIN, NOT_SENT, CANCEL_ACKNOWLEDGED, CANCEL_HANDED_TO_PAGE, CANCEL_NOT_SENT, CANCEL_REJECTED, CANCEL_UNCERTAIN }
internal data class AfirmaCertificateEvidence(val bytes: Int, val sha256: String)

internal data class AfirmaConsentPrompt(
    val token: UUID,
    val details: AfirmaConsentDetails,
    val phase: AfirmaConsentPhase,
    val certificateOwner: String?,
    val problem: AfirmaConsentProblem?,
    val resultSummary: AfirmaResultSummary? = null,
    val batchReceipt: NativeBatchReceipt? = null,
    val certificateEvidence: AfirmaCertificateEvidence? = null,
    val pdfPreviews: Map<Int, PdfPreviewSource?> = emptyMap(),
    val invoiceReview: FacturaeReviewData? = null,
    val fileTransfer: AfirmaFileTransfer? = null,
    val fileInput: AfirmaFileInput? = null,
    val selectedOnDevice: Boolean = false,
) {
    val canConfirm: Boolean get() = fileInput == null && phase == AfirmaConsentPhase.REVIEW &&
        problem == null && certificateOwner != null
}

/** Main-thread request ownership. Unlock != consent; no automatic retry after
 * signing, cancellation or a possibly accepted upload. Ordinary browsing and
 * the server's cookies are not changed by this controller. */
internal class AfirmaConsentController<Owner : Any>(
    private val scope: CoroutineScope,
    private val isCurrent: (Owner, Long) -> Boolean,
    private val identityProvider: () -> UnlockedIdentity?,
    private val canRespond: () -> Boolean,
    private val onPrompt: (AfirmaConsentPrompt?) -> Unit,
    private val monotonicNanos: () -> Long = MonotonicSecurityTime::nowNanos,
) : Closeable {
    private class Pending<Owner>(val owner: Owner, val epoch: Long, val operation: PreparedAfirmaOperation, val born: Long) {
        val requestedFile = operation.fileInput != null
        var details = operation.details
        var token = UUID.randomUUID()
        var fingerprint: String? = null
        var certificateOwner: String? = null
        var certificateEvidence: AfirmaCertificateEvidence? = null
        var phase = AfirmaConsentPhase.REVIEW
        var problem: AfirmaConsentProblem? = null
        var job: Job? = null
        var started = false
        var cancellationOutcome: AfirmaCancellationOutcome? = null
        var terminalBatchReceipt: NativeBatchReceipt? = null
        var released = false
        fun release() { if (!released) { released = true; operation.close() } }
    }
    private var current: Pending<Owner>? = null
    private var closed = false
    private var backgrounded = false

    val hasPending: Boolean get() = current != null

    fun offer(owner: Owner, epoch: Long, operation: PreparedAfirmaOperation): Boolean {
        if (closed || backgrounded || current != null || !isCurrent(owner, epoch) || !canRespond()) {
            operation.close(); return false
        }
        val born = runCatching(monotonicNanos).getOrNull()
        if (born == null) { operation.close(); return false }
        val pending = Pending(owner, epoch, operation, born)
        current = pending
        operation.fileInput?.attach(AfirmaFileInput.Owner(
            scope = scope,
            permitted = {
                current === pending && !pending.started && !backgrounded && valid(pending) && canRespond()
            },
            review = {
                pending.token = UUID.randomUUID()
                pending.details = pending.operation.details
                refreshIdentity()
            },
            report = { requestCancellation(pending.token) },
            abort = { if (current === pending) cancel(pending.token) },
        ))
        refreshIdentity()
        return true
    }

    fun refreshIdentity() {
        val pending = current ?: return
        if (pending.phase == AfirmaConsentPhase.FINISHED) return
        if (!valid(pending)) { expire(pending); return }
        // Cancellation is key-free, including recompositions and foreground return.
        if (pending.cancellationOutcome != null) return
        if (pending.operation.fileInput != null) {
            publish(pending)
            return
        }
        val identity = identityProvider()
        val evidence = certificateEvidence(identity)
        val fingerprint = evidence?.sha256
        if (pending.started) {
            if (fingerprint != pending.fingerprint) cancel(pending.token)
            return
        }
        val problem = identityProblem(pending.operation, identity, fingerprint)
        val review = if (identity != null && problem == null) pending.operation.detailsForIdentity(identity)
            else pending.operation.details
        if (pending.fingerprint != fingerprint || pending.problem != problem || pending.details != review) {
            pending.token = UUID.randomUUID()
        }
        pending.details = review
        pending.fingerprint = fingerprint
        pending.certificateOwner = identity?.summary?.ownerName
        pending.certificateEvidence = evidence
        pending.problem = problem
        publish(pending)
    }

    private fun identityProblem(operation: PreparedAfirmaOperation, identity: UnlockedIdentity?,
        fingerprint: String?): AfirmaConsentProblem? = when {
        identity == null || fingerprint == null -> AfirmaConsentProblem.LOCKED
        !runCatching { operation.certificateCompatible(identity) }.getOrDefault(false) ->
            AfirmaConsentProblem.INCOMPATIBLE
        else -> null
    }

    private fun matchesReview(pending: Pending<Owner>, identity: UnlockedIdentity, fingerprint: String): Boolean =
        fingerprint == pending.fingerprint && pending.problem == null &&
            runCatching { pending.operation.certificateCompatible(identity) &&
                pending.operation.detailsForIdentity(identity) == pending.details }.getOrDefault(false)

    fun confirm(token: UUID): Boolean {
        val pending = current?.takeIf { it.token == token && !it.started && it.phase == AfirmaConsentPhase.REVIEW } ?: return false
        if (pending.operation.fileInput != null || backgrounded || !canRespond()) return false
        if (!valid(pending)) { expire(pending); return false }
        val identity = identityProvider()
        val fp = fingerprint(identity)
        if (identity == null || fp == null || !matchesReview(pending, identity, fp)) {
            refreshIdentity(); return false
        }
        pending.started = true
        pending.phase = AfirmaConsentPhase.WORKING
        pending.operation.fileTransfer?.bind {
            current === pending && pending.phase == AfirmaConsentPhase.WORKING && !backgrounded &&
                valid(pending) && canRespond() && fingerprint(identityProvider()) == pending.fingerprint
        }
        publish(pending)
        if (current !== pending || pending.phase != AfirmaConsentPhase.WORKING || !valid(pending) || backgrounded || !canRespond()) {
            if (current === pending && pending.phase == AfirmaConsentPhase.WORKING) {
                finish(pending, if (!valid(pending)) AfirmaConsentProblem.EXPIRED else AfirmaConsentProblem.CANCELLED)
            }
            return false
        }
        val bodyEntered = AtomicBoolean(false)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            bodyEntered.set(true)
            try {
                val checkpoint: suspend () -> Unit = {
                    currentCoroutineContext().ensureActive()
                    if (current !== pending || pending.phase !in setOf(AfirmaConsentPhase.WORKING, AfirmaConsentPhase.SENDING) ||
                        !valid(pending) || backgrounded || !canRespond() || fingerprint(identityProvider()) != pending.fingerprint
                    ) throw CancellationException("Signing phase no longer owned")
                }
                val delivery = pending.operation.executeWithCheckpoints(identity, checkpoint) {
                    // execute must call this in the controller's coroutine
                    // context, never from a detached global scope.
                    if (current !== pending || pending.phase != AfirmaConsentPhase.WORKING || !valid(pending) || backgrounded || !canRespond() ||
                        fingerprint(identityProvider()) != pending.fingerprint
                    ) throw CancellationException("Request no longer owned")
                    pending.phase = AfirmaConsentPhase.SENDING
                    publish(pending)
                    currentCoroutineContext().ensureActive()
                    if (current !== pending || pending.phase != AfirmaConsentPhase.SENDING || !valid(pending) ||
                        backgrounded || !canRespond() || fingerprint(identityProvider()) != pending.fingerprint
                    ) throw CancellationException("Request changed during upload notification")
                }
                if (current === pending) finish(pending, pending.operation.fileTransfer?.report(delivery) ?: when (delivery) {
                    AfirmaDeliveryResult.ACKNOWLEDGED -> AfirmaConsentProblem.ACKNOWLEDGED
                    AfirmaDeliveryResult.HANDED_TO_PAGE -> AfirmaConsentProblem.HANDED_TO_PAGE
                    AfirmaDeliveryResult.REJECTED -> AfirmaConsentProblem.REJECTED
                    AfirmaDeliveryResult.NOT_SENT -> AfirmaConsentProblem.NOT_SENT
                    AfirmaDeliveryResult.UNCERTAIN -> AfirmaConsentProblem.UNCERTAIN
                })
            } catch (error: CancellationException) {
                if (current === pending && pending.phase != AfirmaConsentPhase.FINISHED) {
                    finish(pending, if (pending.phase == AfirmaConsentPhase.SENDING) AfirmaConsentProblem.UNCERTAIN else AfirmaConsentProblem.CANCELLED)
                }
                throw error
            } catch (_: Exception) {
                if (current === pending) finish(pending,
                    if (pending.phase == AfirmaConsentPhase.SENDING) AfirmaConsentProblem.UNCERTAIN else AfirmaConsentProblem.FAILED)
            } finally { pending.release() }
        }
        pending.job = job
        job.invokeOnCompletion {
            if (!bodyEntered.get()) {
                // A canceled scheduled coroutine may never enter its finally.
                // Enter cleanup even if the owning scope is already canceled.
                // This tiny idempotent cleanup performs no signing/I/O.
                scope.launchAfirmaCleanup {
                    if (current === pending) finish(pending, AfirmaConsentProblem.CANCELLED)
                    else pending.release()
                }
            }
        }
        if (!job.start()) {
            finish(pending, AfirmaConsentProblem.CANCELLED)
            return false
        }
        return true
    }

    /** Explicit REVIEW button only. Lifecycle callers continue using local cancel. */
    fun requestCancellation(token: UUID): Boolean {
        val pending = current?.takeIf {
            it.token == token && !it.started && it.phase == AfirmaConsentPhase.REVIEW
        } ?: return false
        if (backgrounded || !canRespond()) return false
        if (!valid(pending)) { expire(pending); return false }
        val input = pending.operation.fileInput
        if (input != null && input.authorizedStatus == null) return false
        val outcome = AfirmaCancellationOutcome()
        pending.cancellationOutcome = outcome
        pending.started = true
        pending.phase = AfirmaConsentPhase.CANCELLING
        pending.problem = null
        publish(pending)
        if (!ownsCancellation(pending)) {
            if (current === pending && pending.phase != AfirmaConsentPhase.FINISHED) finish(pending, outcome.interrupt())
            return false
        }
        val entered = AtomicBoolean(false)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            entered.set(true)
            try {
                val delivery = withTimeout(15_000L) {
                    pending.operation.notifyCancellation {
                        currentCoroutineContext().ensureActive()
                        if (!ownsCancellation(pending) || !outcome.markAuthorized()) {
                            throw CancellationException("Cancellation request no longer owned")
                        }
                        currentCoroutineContext().ensureActive()
                        if (!ownsCancellation(pending)) throw CancellationException("Cancellation ownership changed")
                    }
                }
                currentCoroutineContext().ensureActive()
                if (current === pending && pending.phase == AfirmaConsentPhase.CANCELLING) {
                    val result = outcome.complete(delivery)
                    finish(pending, input?.responded(delivery) ?: result)
                }
            } catch (error: CancellationException) {
                if (current === pending && pending.phase == AfirmaConsentPhase.CANCELLING) finish(pending, outcome.interrupt())
                throw error
            } catch (_: Exception) {
                if (current === pending && pending.phase == AfirmaConsentPhase.CANCELLING) finish(pending, outcome.interrupt())
            } finally { pending.release() }
        }
        pending.job = job
        job.invokeOnCompletion {
            if (!entered.get()) scope.launchAfirmaCleanup {
                if (current === pending && pending.phase == AfirmaConsentPhase.CANCELLING) {
                    finish(pending, outcome.interrupt())
                } else pending.release()
            }
        }
        if (!job.start()) {
            finish(pending, outcome.interrupt())
            return false
        }
        return true
    }

    private fun ownsCancellation(pending: Pending<Owner>): Boolean =
        current === pending && pending.phase == AfirmaConsentPhase.CANCELLING &&
            valid(pending) && !backgrounded && canRespond()

    fun cancel(token: UUID) {
        val pending = current?.takeIf { it.token == token } ?: return
        if (pending.phase == AfirmaConsentPhase.FINISHED) return
        val reason = pending.cancellationOutcome?.interrupt()
            ?: if (pending.phase == AfirmaConsentPhase.SENDING) AfirmaConsentProblem.UNCERTAIN else AfirmaConsentProblem.CANCELLED
        finish(pending, reason)
        pending.job?.cancel()
    }

    fun dismiss(token: UUID) {
        val pending = current?.takeIf { it.token == token } ?: return
        current = null
        pending.job?.cancel()
        pending.release()
        onPrompt(null)
    }

    fun invalidate() { current?.let { dismiss(it.token) } }

    fun tick() { current?.takeIf { it.phase != AfirmaConsentPhase.FINISHED && !valid(it) }?.let(::expire) }

    fun onBackground(expectedExternalReturn: Boolean) {
        backgrounded = true
        val pending = current ?: return
        // A signed operation may park only at its own inert SAF picker, never during I/O or upload.
        val parked = pending.phase == AfirmaConsentPhase.WORKING &&
            pending.operation.fileTransfer?.awaitingPicker == true
        val input = pending.operation.fileInput
        when {
            !expectedExternalReturn -> cancel(pending.token)
            input?.awaitingPicker == true -> input.setParked(true)
            parked -> pending.operation.fileTransfer?.park()
            input != null || pending.started -> cancel(pending.token)
        }
    }

    fun onForeground(returnStillValid: Boolean) {
        if (backgrounded && !returnStillValid) current?.let { cancel(it.token) }
        backgrounded = false
        refreshIdentity()
        val pending = current ?: return
        val transfer = pending.operation.fileTransfer
        val input = pending.operation.fileInput
        if (transfer?.parked?.value == true || input?.parked?.value == true) {
            pending.token = UUID.randomUUID()
            transfer?.resume()
            input?.setParked(false)
            publish(pending)
        }
    }

    override fun close() { closed = true; invalidate() }

    private fun valid(pending: Pending<Owner>): Boolean = runCatching {
        !closed && isCurrent(pending.owner, pending.epoch) &&
            !MonotonicSecurityTime.isExpiredOrInvalid(pending.born,
                (if (pending.details.externalContext == null) LIFETIME else EXTERNAL_LIFETIME).toNanos(),
                monotonicNanos())
    }.getOrDefault(false)

    private fun expire(pending: Pending<Owner>) {
        finish(pending, pending.cancellationOutcome?.interrupt()
            ?: if (pending.phase == AfirmaConsentPhase.SENDING) AfirmaConsentProblem.UNCERTAIN else AfirmaConsentProblem.EXPIRED)
        pending.job?.cancel()
    }

    private fun finish(pending: Pending<Owner>, result: AfirmaConsentProblem) {
        if (pending.phase == AfirmaConsentPhase.FINISHED) return
        pending.phase = AfirmaConsentPhase.FINISHED
        pending.problem = result
        pending.terminalBatchReceipt = pending.operation.batchReceipt
        pending.release()
        publish(pending)
    }

    private fun publish(pending: Pending<Owner>) {
        if (current === pending) onPrompt(AfirmaConsentPrompt(pending.token, pending.details,
            pending.phase, pending.certificateOwner, pending.problem, pending.operation.resultSummary,
            if (pending.phase == AfirmaConsentPhase.FINISHED) pending.terminalBatchReceipt else null,
            certificateEvidence = pending.certificateEvidence,
            fileTransfer = pending.operation.fileTransfer,
            fileInput = pending.operation.fileInput,
            selectedOnDevice = pending.requestedFile && pending.operation.fileInput == null,
            invoiceReview = if (pending.phase == AfirmaConsentPhase.REVIEW) pending.operation.invoiceReview else null,
            pdfPreviews = if (pending.phase == AfirmaConsentPhase.REVIEW)
                pending.operation.pdfPreviews else emptyMap()))
    }

    private fun fingerprint(identity: UnlockedIdentity?): String? = certificateEvidence(identity)?.sha256

    private fun certificateEvidence(identity: UnlockedIdentity?): AfirmaCertificateEvidence? = runCatching {
        val bytes = identity?.certificate?.encoded ?: return null
        try { AfirmaCertificateEvidence(bytes.size,
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }) }
        finally { bytes.fill(0) }
    }.getOrNull()

    private companion object {
        val LIFETIME: Duration = Duration.ofMinutes(5)
        val EXTERNAL_LIFETIME: Duration = Duration.ofMinutes(2)
    }
}
