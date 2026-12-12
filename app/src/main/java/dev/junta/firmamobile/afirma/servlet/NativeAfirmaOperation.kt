package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.signing.LocalSignatureResult
import kotlin.coroutines.ContinuationInterceptor
import dev.junta.firmamobile.signing.SigningAlgorithm
import dev.junta.firmamobile.signing.facturae.FacturaeInvoice
import dev.junta.firmamobile.signing.PdfPreviewSource
import java.net.URI
import java.time.Clock
import java.security.MessageDigest
import java.util.Date
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Joins syntax, original CMS signing, wire encoding and the one approved
 * storage upload. No profile ID and no protocol-specific site URL recipe. */
internal class NativeAfirmaOperation(
    private val invocation: AfirmaServletInvocation,
    private val transport: AfirmaResultTransport = AfirmaServletTransport(),
    private val clock: Clock = Clock.systemUTC(),
    private val engine: NativeCadesEngine = NativeCadesEngine(clock = clock),
    private val padesEngine: NativePadesEngine = NativePadesEngine(clock = clock),
    private val xadesEngine: NativeXadesEngine = NativeXadesEngine(clock),
) : PreparedAfirmaOperation {
    private val lock = Any()
    private var closed = false
    private val invoked = AtomicBoolean(false)
    override val pdfPreviews: Map<Int, PdfPreviewSource?> = if (invocation.padesOptions != null) {
        mapOf(0 to PdfPreviewSource(NativeAfirmaLimits.PDF_INPUT_BYTES, allowLeadingPrefix = true) {
            synchronized(lock) { check(!closed && !invoked.get()); invocation.payloadCopy() }
        })
    } else emptyMap()
    override val fileTransfer = invocation.output?.let(::AfirmaFileTransfer)
    override var invoiceReview: FacturaeReviewData? = null
        private set
    override val details: AfirmaConsentDetails = run {
        val payload = invocation.payloadCopy()
        try {
            if (invocation.cadesCoSign) {
                requireNotNull(NativeCadesHistory.inspect(payload, NativeCadesEngine.MAX_INPUT_BYTES)).close()
            }
            val visible = invocation.padesOptions?.visiblePlacement?.let {
                requireNotNull(NativePadesVisibleWidget.resolve(payload, it))
            }
            invoiceReview = invocation.xadesOptions?.facturaeRole?.let { role ->
                FacturaeReviewData(FacturaeInvoice.inspect(payload), role, sendOnConfirm = fileTransfer == null)
            }
            AfirmaConsentDetails(
                sourceOrigin = invocation.sourceOrigin,
                externalContext = invocation.externalContext,
                destination = safeDestination(invocation.storageUrl),
                operation = if (invocation.operation == AfirmaServletOperation.SELECT_CERTIFICATE) "selectcert" else invocation.operation.name.lowercase(),
                format = if (invocation.operation != AfirmaServletOperation.SELECT_CERTIFICATE) {
                    invocation.padesOptions?.let { "PDF · PAdES · ${it.subFilter}" }
                        ?: invoiceReview?.let { "Facturae · XAdES-EPES 3.1" }
                        ?: invocation.xadesOptions?.let { "XAdES · ${it.packaging}" }
                        ?: invocation.precalculatedHash?.let { "CAdES · precomputed ${it.digestName} · detached" }
                        ?: if (invocation.counterSignTarget != null) "CAdES"
                        else if (invocation.cadesCoSign)
                            "CAdES · co-sign · ${if (invocation.detached) "detached" else "attached"}"
                        else if (invocation.detached) "CAdES · detached" else "CAdES · attached"
                } else null,
                algorithm = invocation.algorithm?.wireName(),
                payloadBytes = payload.size,
                payloadSha256 = if (invocation.externalContext != null ||
                    invocation.operation != AfirmaServletOperation.SELECT_CERTIFICATE) {
                    MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
                } else null,
                counterSignScope = invocation.counterSignTarget?.let { target ->
                    NativeCounterSignScope(target, checkNotNull(NativeCadesCounterSignEngine(clock).preflight(
                        payload, checkNotNull(invocation.algorithm),
                        NativeCounterSignOptions(target, invocation.detached, invocation.cadesPolicy))))
                },
                requiresExactCertificate = invocation.requiresExactCertificate,
                visibleSignaturePage = visible?.let { it.pageIndex + 1 },
                visibleSignaturePosition = invocation.padesOptions?.visiblePlacement?.let {
                    listOf(it.lowerLeftX, it.lowerLeftY, it.upperRightX, it.upperRightY).joinToString(", ")
                },
                providedDigestAlgorithm = invocation.precalculatedHash?.digestName,
                signaturePolicySummary = (invocation.cadesPolicy ?: invocation.padesOptions?.policy
                    ?: invocation.xadesOptions?.policy)?.let {
                    "${it.identifier} · ${it.hashAlgorithm} · " +
                        java.util.Base64.getEncoder().encodeToString(it.hashCopy())
                },
            )
        } finally { payload.fill(0) }
    }

    private val keyCheck = NativeIdentityKeyCheck()

    override fun detailsForIdentity(identity: UnlockedIdentity): AfirmaConsentDetails =
        details.copy(algorithm = invocation.resolveAlgorithm(identity.certificate)?.let {
            with(NativeTriphaseCodec) { it.wireName() }
        })

    override fun certificateCompatible(identity: UnlockedIdentity): Boolean = runCatching {
        if (!invocation.matchesCertificate(identity.certificate)) return@runCatching false
        identity.certificate.checkValidity(Date.from(clock.instant()))
        if (invocation.operation != AfirmaServletOperation.SELECT_CERTIFICATE) {
            val usage = identity.certificate.keyUsage
            (usage == null || usage.getOrElse(0) { false } || usage.getOrElse(1) { false }) &&
                invocation.resolveAlgorithm(identity.certificate)?.let { keyCheck.accepts(identity, it) } == true
        } else true
    }.getOrDefault(false)

    override suspend fun execute(identity: UnlockedIdentity, authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult =
        executeWithCheckpoints(identity, {}, authorizeUpload)

    override suspend fun executeWithCheckpoints(
        identity: UnlockedIdentity, checkpoint: suspend () -> Unit, authorizeUpload: suspend () -> Unit,
    ): AfirmaDeliveryResult {
        checkpoint()
        check(invoked.compareAndSet(false, true)) { "Operation was already started" }
        val snapshot = synchronized(lock) {
            check(!closed) { "Operation is closed" }
            Snapshot(invocation.operation, invocation.storageUrl, invocation.sessionId, invocation.key,
                invocation.resolveAlgorithm(identity.certificate), invocation.detached, invocation.payloadCopy(),
                invocation.cipherCopy(), invocation.padesOptions, invocation.pdfCoSign, invocation.xadesOptions,
                invocation.cadesCoSign, invocation.precalculatedHash, invocation.cadesPolicy)
        }
        try {
            currentCoroutineContext().ensureActive()
            check(certificateCompatible(identity)) { "Certificate is not compatible" }
            val result = signedResponse(snapshot, identity, checkpoint) ?: return AfirmaDeliveryResult.NOT_SENT
            currentCoroutineContext().ensureActive()
            synchronized(lock) { check(!closed) { "Operation was cancelled" } }
            authorizeUpload()
            currentCoroutineContext().ensureActive()
            synchronized(lock) { check(!closed) { "Operation was cancelled during authorization" } }
            return transport.store(snapshot.endpoint, snapshot.sessionId, result)
        } finally { snapshot.payload.fill(0); snapshot.cipher?.close() }
    }

    private suspend fun signedResponse(
        snapshot: Snapshot, identity: UnlockedIdentity, checkpoint: suspend () -> Unit,
    ): String? {
        val owner = requireNotNull(currentCoroutineContext()[ContinuationInterceptor])
        return withContext(Dispatchers.Default) {
            currentCoroutineContext().ensureActive()
            if (snapshot.operation == AfirmaServletOperation.SELECT_CERTIFICATE) {
                return@withContext encodeCertificate(snapshot, identity)
            }
            val result = generate(snapshot, identity)
            check(result is LocalSignatureResult.Success) { "Native signature validation failed" }
            result.signature.use { signature ->
                currentCoroutineContext().ensureActive()
                if (fileTransfer != null) {
                    snapshot.payload.fill(0)
                    val outcome = withContext(owner) { fileTransfer.saveAndReview(signature, checkpoint) }
                        ?: return@use null
                    if (outcome != AfirmaSaveOutcome.SAVED) return@use fileTransfer.output.problem(outcome)
                }
                currentCoroutineContext().ensureActive()
                // AutoScript needs independent certificate/signature fields. Never use bare OK here.
                encodeCertificate(snapshot, identity) + "|" + signature.withBytes { encodedSignature(snapshot, it) }
            }
        }
    }

    private fun generate(snapshot: Snapshot, identity: UnlockedIdentity): LocalSignatureResult {
        val algorithm = checkNotNull(snapshot.algorithm)
        val data = snapshot.payload
        val target = invocation.counterSignTarget
        return when {
            snapshot.pades != null -> padesEngine.sign(data, identity, algorithm, snapshot.pades, snapshot.pdfCoSign)
            snapshot.xades != null -> xadesEngine.sign(data, identity, algorithm, snapshot.xades)
            snapshot.cadesCoSign -> NativeCadesCoSignEngine(clock).cosignWithPolicy(
                data, identity, algorithm, snapshot.detached, snapshot.policy,
            )
            target != null -> NativeCadesCounterSignEngine(clock).countersign(
                data, identity, algorithm, NativeCounterSignOptions(target, snapshot.detached, snapshot.policy),
            )
            snapshot.precalculatedHash != null -> {
                check(snapshot.precalculatedHash.accepts(data, algorithm))
                engine.signDigestWithPolicy(data, identity, algorithm, snapshot.policy)
            }
            else -> engine.signWithPolicy(data, identity, algorithm, snapshot.detached, snapshot.policy)
        }
    }

    private fun encodeCertificate(snapshot: Snapshot, identity: UnlockedIdentity): String {
        val bytes = identity.certificate.encoded
        return try {
            snapshot.cipher?.encode(bytes) ?: when (snapshot.operation) {
                AfirmaServletOperation.SELECT_CERTIFICATE -> AfirmaIntermediateCipher.encodeLast(bytes, snapshot.key)
                else -> AfirmaIntermediateCipher.encode(bytes, snapshot.key)
            }
        } finally { bytes.fill(0) }
    }

    override suspend fun notifyCancellation(authorizeUpload: suspend () -> Unit): AfirmaDeliveryResult {
        check(invoked.compareAndSet(false, true)) { "Operation was already started" }
        try {
            val (endpoint, sessionId) = synchronized(lock) {
                check(!closed) { "Operation is closed" }
                val target = invocation.storageUrl to invocation.sessionId
                // Release document and cipher buffers before awaiting authorization.
                invocation.close()
                target
            }
            currentCoroutineContext().ensureActive()
            authorizeUpload()
            currentCoroutineContext().ensureActive()
            synchronized(lock) { check(!closed) { "Operation was cancelled during authorization" } }
            val cancellation = fileTransfer?.output?.problem(AfirmaSaveOutcome.CANCELLED) ?: "CANCEL"
            return transport.store(endpoint, sessionId, cancellation)
        } finally { close() }
    }

    override fun close() {
        keyCheck.clear()
        fileTransfer?.close()
        synchronized(lock) {
            invoiceReview = null
            if (!closed) { closed = true; invocation.close() }
        }
        pdfPreviews.values.forEach { it?.close() }
    }

    private fun encodedSignature(snapshot: Snapshot, data: ByteArray): String =
        snapshot.cipher?.encode(data) ?: AfirmaIntermediateCipher.encodeLast(data, snapshot.key)

    private class Snapshot(val operation: AfirmaServletOperation, val endpoint: URI, val sessionId: String,
        val key: String?, val algorithm: SigningAlgorithm?, val detached: Boolean, val payload: ByteArray,
        val cipher: AfirmaAesParameters?, val pades: NativePadesOptions?, val pdfCoSign: Boolean, val xades: NativeXadesOptions?, val cadesCoSign: Boolean, val precalculatedHash: NativePrecalculatedHash?, val policy: NativeCadesPolicy?)

    private companion object {
        fun SigningAlgorithm.wireName() = when (this) {
            SigningAlgorithm.SHA1_WITH_RSA -> "SHA1withRSA"
            SigningAlgorithm.SHA256_WITH_RSA -> "SHA256withRSA"
            SigningAlgorithm.SHA256_WITH_ECDSA -> "SHA256withECDSA"
            SigningAlgorithm.SHA384_WITH_RSA -> "SHA384withRSA"
            SigningAlgorithm.SHA384_WITH_ECDSA -> "SHA384withECDSA"
            SigningAlgorithm.SHA512_WITH_RSA -> "SHA512withRSA"
            SigningAlgorithm.SHA512_WITH_ECDSA -> "SHA512withECDSA"
        }
        fun safeDestination(uri: URI): String = AfirmaEndpointPolicy.recipient(uri)
    }
}
