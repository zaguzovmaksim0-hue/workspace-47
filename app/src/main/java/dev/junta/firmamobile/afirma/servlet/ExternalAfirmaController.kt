package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.security.BoundedReplayLedger
import java.io.Closeable
import java.net.URI
import java.security.MessageDigest
import java.time.Duration
import java.util.UUID
import kotlinx.coroutines.CoroutineScope

/** Main-thread core only: the Android caller must validate the VIEW envelope and provide
 * resumed/visible/focused/unlocked ownership plus admission shared with portals.
 * receive never queues a background delivery. prepare is local and performs no I/O.
 */
internal class ExternalAfirmaController(
    scope: CoroutineScope,
    private val canRespond: () -> Boolean,
    identityProvider: () -> UnlockedIdentity?,
    private val prepare: (AfirmaServletInvocation) -> PreparedAfirmaOperation,
    private val onPrompt: (AfirmaConsentPrompt?) -> Unit,
    fetchSupport: ExternalAfirmaFetchSupport = ExternalAfirmaFetchSupport(),
) : Closeable {
    private var owner: ExternalAfirmaContext? = null
    private var prompt: AfirmaConsentPrompt? = null
    private var closed = false
    val needsDocumentReturn: Boolean get() = prompt?.fileTransfer?.parked?.value == true ||
        prompt?.fileInput?.parked?.value == true
    val documentReturnAvailable: Boolean get() = needsDocumentReturn &&
        prompt?.fileTransfer?.awaitingPicker != true && prompt?.fileInput?.awaitingPicker != true
    private val consent = AfirmaConsentController<ExternalAfirmaContext>(
        scope = scope,
        isCurrent = { candidate, _ -> !closed && owner === candidate && (canRespond() || needsDocumentReturn) },
        identityProvider = identityProvider,
        canRespond = { canRespond() },
        onPrompt = { prompt = it; onPrompt(it) },
        monotonicNanos = fetchSupport.monotonicNanos,
    )

    val retrieval = ExternalAfirmaRetrieval(scope, fetchSupport.resolver, canRespond, fetchSupport.onPrompt,
        { context, operation ->
            val accepted = runCatching {
                check(canRespond())
                check(!ExternalAfirmaReplay.ledger.contains(context.requestSha256))
                owner = context
                consent.offer(context, 0L, ExternalOnceOperation(operation, context))
            }.getOrDefault(false)
            if (!accepted) {
                operation.close()
                owner = null
            }
            accepted
        }, fetchSupport.monotonicNanos)

    val hasPending: Boolean get() = consent.hasPending || retrieval.hasPending

    fun receiveResult(rawUri: String, documentRequests: Boolean = false): ExternalAfirmaReceiveResult = when {
        closed -> ExternalAfirmaReceiveResult.UNAVAILABLE
        hasPending -> ExternalAfirmaReceiveResult.BUSY
        !canRespond() -> ExternalAfirmaReceiveResult.UNAVAILABLE
        else -> when (val parsed = AfirmaServletInvocationParser.parseExternal(rawUri, documentRequests)) {
            is AfirmaServletParseResult.Accepted -> if (offer(parsed.invocation)) {
                ExternalAfirmaReceiveResult.OFFERED
            } else ExternalAfirmaReceiveResult.REVIEW_FAILED
            is AfirmaServletParseResult.Invalid -> ExternalAfirmaReceiveResult.INVALID_REQUEST
            is AfirmaServletParseResult.Unsupported -> ExternalAfirmaReceiveResult.unsupported(parsed.reason)
            is AfirmaServletParseResult.Save -> {
                parsed.invocation.close()
                ExternalAfirmaReceiveResult.unsupported("external_save_not_implemented")
            }
            is AfirmaServletParseResult.Deferred -> if (retrieval.offer(parsed.invocation)) {
                ExternalAfirmaReceiveResult.OFFERED
            } else ExternalAfirmaReceiveResult.REVIEW_FAILED
        }
    }

    private fun offer(invocation: AfirmaServletInvocation): Boolean {
        val context = checkNotNull(invocation.externalContext)
        var operation: PreparedAfirmaOperation? = null
        val accepted = runCatching {
            check(!ExternalAfirmaReplay.ledger.contains(context.requestSha256))
            val prepared = prepare(invocation).also { operation = it }
            check(prepared.fileInput?.plan === invocation.input)
            check(matchesReview(invocation, prepared.details))
            owner = context
            consent.offer(context, 0L, ExternalOnceOperation(prepared, context))
        }.getOrDefault(false)
        if (!accepted) {
            operation?.close()
            invocation.close()
            owner = null
        }
        return accepted
    }

    fun refreshIdentity() = consent.refreshIdentity()

    fun confirm(token: UUID): Boolean {
        val current = prompt?.takeIf { it.token == token && it.canConfirm } ?: return false
        val owned = canRespond() && owner === current.details.externalContext
        return if (owned) consent.confirm(token) else { consent.cancel(token); false }
    }

    /** External cancellation is local; never send an automatic server CANCEL. */
    fun cancel(token: UUID) = consent.cancel(token)
    fun dismiss(token: UUID) {
        if (prompt?.token != token) return
        // Publishing dismissal can synchronously admit the next external request.
        owner = null
        consent.dismiss(token)
    }
    fun tick() { retrieval.tick(); consent.tick() }
    fun onBackground() {
        retrieval.invalidate()
        val picking = prompt?.fileTransfer?.awaitingPicker == true || prompt?.fileInput?.awaitingPicker == true
        consent.onBackground(expectedExternalReturn = picking)
    }

    fun onForeground() {
        if (!needsDocumentReturn || canRespond()) consent.onForeground(returnStillValid = needsDocumentReturn)
    }
    override fun close() { closed = true; retrieval.invalidate(permanent = true); consent.close(); owner = null }
}

/** Reserve replay authority after identity/token validation, before any native effect. */
private class ExternalOnceOperation(
    private val operation: PreparedAfirmaOperation,
    private val context: ExternalAfirmaContext,
) : PreparedAfirmaOperation by operation {
    override suspend fun notifyCancellation(authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
        checkNotNull(operation.fileInput?.authorizedStatus)
        return operation.notifyCancellation {
            authorizeUpload()
            check(ExternalAfirmaReplay.ledger.recordNew(context.requestSha256))
        }
    }

    override suspend fun execute(identity: UnlockedIdentity,
        authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult =
        executeWithCheckpoints(identity, {}, authorizeUpload)

    override suspend fun executeWithCheckpoints(identity: UnlockedIdentity, checkpoint: suspend () -> Unit,
        authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
        checkpoint()
        check(ExternalAfirmaReplay.ledger.recordNew(context.requestSha256)) { "External request already consumed" }
        return operation.executeWithCheckpoints(identity, checkpoint, authorizeUpload)
    }
}

private object ExternalAfirmaReplay {
    val ledger = BoundedReplayLedger<String>(retention = Duration.ofMinutes(2), maxEntries = 128)
}

internal fun matchesReview(invocation: AfirmaServletInvocation, details: AfirmaConsentDetails): Boolean {
    val digest = if (invocation.input == null) {
        val bytes = invocation.payloadCopy()
        try { MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } }
        finally { bytes.fill(0) }
    } else null
    val remote = invocation.remoteOptions
    val recipients = listOfNotNull(remote?.preUrl, remote?.postUrl).map(::recipient).distinct()
    val samePayload = details.payloadBytes == invocation.dataSize && details.payloadSha256 == digest
    val sameRecipients = details.destination == recipient(invocation.storageUrl) &&
        details.serviceDestinations == recipients
    val sameContext = details.externalContext === invocation.externalContext && details.sourceOrigin == null
    val operation = if (invocation.operation == AfirmaServletOperation.SELECT_CERTIFICATE) "selectcert"
        else invocation.operation.name.lowercase()
    val sameOperation = details.operation == operation
    return sameContext && samePayload && sameRecipients && sameOperation
}

private fun recipient(uri: URI): String =
    AfirmaEndpointPolicy.recipient(uri)
