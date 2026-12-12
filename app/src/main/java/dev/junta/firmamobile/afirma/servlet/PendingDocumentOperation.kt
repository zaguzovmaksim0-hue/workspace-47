package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import java.time.Clock
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Keeps the original relay reservation and external replay owner through the selection transition. */
internal class PendingDocumentOperation(
    private val request: AfirmaServletInvocation,
    private val transport: AfirmaResultTransport,
    clock: Clock,
) : PreparedAfirmaOperation {
    private val closed = AtomicBoolean(false)
    private val notified = AtomicBoolean(false)
    private val plan = checkNotNull(request.input)
    private val provisional = AfirmaConsentDetails(
        sourceOrigin = request.sourceOrigin,
        destination = AfirmaEndpointPolicy.recipient(request.storageUrl),
        operation = "sign",
        format = plan.format,
        algorithm = plan.algorithm,
        payloadBytes = 0,
        payloadSha256 = null,
        externalContext = request.externalContext,
    )
    private val selection = AfirmaFileInput(plan) {
        NativeAfirmaOperation(it, transport = transport, clock = clock)
    }
    private val resolved get() = selection.ready

    override val details get() = resolved?.details ?: provisional
    override val fileInput get() = selection.takeIf { resolved == null }
    override val invoiceReview get() = resolved?.invoiceReview
    override val fileTransfer get() = resolved?.fileTransfer
    override val pdfPreviews get() = resolved?.pdfPreviews.orEmpty()

    override fun certificateCompatible(identity: UnlockedIdentity): Boolean =
        !closed.get() && resolved?.certificateCompatible(identity) == true

    override fun detailsForIdentity(identity: UnlockedIdentity) = checkNotNull(resolved).detailsForIdentity(identity)

    override suspend fun execute(identity: UnlockedIdentity, authorizeUpload: suspend () -> Unit) =
        executeWithCheckpoints(identity, {}, authorizeUpload)

    override suspend fun executeWithCheckpoints(
        identity: UnlockedIdentity,
        checkpoint: suspend () -> Unit,
        authorizeUpload: suspend () -> Unit,
    ): AfirmaDeliveryResult {
        check(!closed.get())
        return checkNotNull(resolved).executeWithCheckpoints(identity, checkpoint, authorizeUpload)
    }

    override suspend fun notifyCancellation(authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
        check(!closed.get() && notified.compareAndSet(false, true))
        resolved?.let { return it.notifyCancellation(authorizeUpload) }
        val status = checkNotNull(selection.authorizedStatus)
        currentCoroutineContext().ensureActive()
        authorizeUpload()
        currentCoroutineContext().ensureActive()
        check(!closed.get())
        return transport.store(request.storageUrl, request.sessionId, status)
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            selection.close()
            request.close()
        }
    }
}
