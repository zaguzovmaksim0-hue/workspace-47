package dev.junta.firmamobile.signing

import dev.junta.firmamobile.certificate.BoundedClearingAccumulator
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.certificate.CertificateSigningSnapshot
import dev.junta.firmamobile.certificate.UnlockedIdentity
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflineCmsVerifier
import java.io.Closeable
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class LocalSigningFailure {
    FileTooLarge, ReadFailed, CertificateUnavailable, SigningFailed, SaveFailed, Unexpected,
}

internal enum class LocalSaveRetry { NONE, CANCELLED, FAILED }

internal data class LocalSigningDestination(val uri: String, val name: String)

internal sealed interface LocalFileSigningState {
    data object Idle : LocalFileSigningState
    data object Loading : LocalFileSigningState
    class Review(
        val token: Long,
        val name: String,
        val document: ActualDocumentMetadata,
        val certificateOwner: String,
        val previewSource: PdfPreviewSource? = null,
    ) : LocalFileSigningState
    data object Signing : LocalFileSigningState
    class Ready(
        val token: Long,
        val name: String,
        val retry: LocalSaveRetry = LocalSaveRetry.NONE,
    ) : LocalFileSigningState
    data object Saving : LocalFileSigningState
    class Saved(destination: LocalSigningDestination?) : LocalFileSigningState {
        @Volatile var destination = destination
            private set

        fun revoke() { destination = null }
    }
    data class Failed(val reason: LocalSigningFailure) : LocalFileSigningState
}

/** Owns one local selection; no portal request, network, or filesystem staging. */
internal class LocalFileSigningController(
    private val session: CertificateSession,
    private val signer: CadesSigner = BouncyCastleCadesSigner(),
    private val ecSigner: SoftwareEcCadesEngine = SoftwareEcCadesEngine(),
) : Closeable {
    private val mutableState = MutableStateFlow<LocalFileSigningState>(LocalFileSigningState.Idle)
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var selectionOwner = 0L
    private var loadClaimed = false
    private var document: ByteArray? = null
    private var certificate: CertificateSigningSnapshot? = null
    private var readyCertificate: CertificateSigningSnapshot? = null
    private var signature: LocalSignature? = null
    private val capabilities = LocalSigningCapabilities(session)

    @Synchronized
    fun begin(ownerGeneration: Long = session.currentGeneration()): Long {
        close()
        selectionOwner = ownerGeneration
        mutableState.value = LocalFileSigningState.Loading
        return generation
    }

    fun load(token: Long, name: String, sizeHint: Long? = null, open: () -> InputStream) {
        // Claim before I/O: duplicate/reentrant picker deliveries cannot replace their owner.
        synchronized(this) {
            if (token != generation || mutableState.value !is LocalFileSigningState.Loading || loadClaimed) return
            loadClaimed = true
        }
        if (sizeHint != null && sizeHint > BouncyCastleCadesSigner.MAX_INPUT_BYTES) {
            fail(token, LocalSigningFailure.FileTooLarge)
            return
        }
        var loaded: ByteArray? = null
        var reason = LocalSigningFailure.ReadFailed
        try {
            checkCurrent(token, currentToken)
            // Own the exact copy before use closes the stream: close() can also fail.
            open().use { input ->
                loaded = readLocalSigningBytes(input) { checkCurrent(token, currentToken) }
            }
            reason = LocalSigningFailure.FileTooLarge
            val bytes = requireNotNull(loaded)
            reason = LocalSigningFailure.CertificateUnavailable
            synchronized(this) {
                checkCurrent(token, currentToken)
                check(mutableState.value is LocalFileSigningState.Loading)
                val snapshot = checkNotNull(session.signingSnapshot())
                certificate = snapshot
                check(snapshot.generation == selectionOwner)
                reason = LocalSigningFailure.Unexpected
                val metadata = ActualDocumentMetadata(
                    bytes.size,
                    MessageDigest.getInstance("SHA-256").digest(bytes),
                    SensitiveSigningCopyObserver {},
                )
                val preview = capabilities.createPreview(bytes, snapshot)
                document = bytes
                loaded = null
                mutableState.value = LocalFileSigningState.Review(
                    token, name, metadata, snapshot.summary.ownerName, preview,
                )
            }
        } catch (_: Exception) {
            fail(token, reason)
        } finally {
            loaded?.fill(0)
        }
    }

    fun sign(token: Long) {
        val pending = synchronized(this) {
            val review = mutableState.value as? LocalFileSigningState.Review
            if (token != generation || review?.token != token) return
            val bytes = checkNotNull(document)
            val snapshot = checkNotNull(certificate)
            document = null
            certificate = null
            capabilities.revoke(review)
            mutableState.value = LocalFileSigningState.Signing
            Triple(bytes, snapshot, review.name)
        }
        val (bytes, snapshot, name) = pending
        var ownedSnapshot: CertificateSigningSnapshot? = snapshot
        var generated: LocalSignature? = null
        try {
            checkCurrent(token, currentToken)
            val identity = checkNotNull(session.revocableIdentityForSigning(snapshot))
            generated = signLocalDetached(bytes, identity, signer, ecSigner)
            checkCurrent(token, currentToken)
            check(generated.withBytes { OfflineCmsVerifier.verify(it, bytes).status } == OfflineCmsStatus.VERIFIED)
            synchronized(this) {
                checkCurrent(token, currentToken)
                checkNotNull(session.identityForSigning(snapshot))
                signature = generated
                generated = null
                readyCertificate = ownedSnapshot
                ownedSnapshot = null
                mutableState.value = LocalFileSigningState.Ready(token, name)
            }
        } catch (_: Exception) {
            fail(token, session.certificateOr(snapshot, LocalSigningFailure.SigningFailed))
        } finally {
            bytes.fill(0)
            ownedSnapshot?.close()
            generated?.close()
        }
    }

    // The interactive picker opts into retry; non-interactive callers retain fail-closed semantics.
    fun save(
        token: Long,
        discardUnfinished: () -> Unit = {},
        retryOnFailure: Boolean = false,
        destination: () -> LocalSigningDestination? = { null },
        open: () -> OutputStream,
    ) {
        val pending = synchronized(this) {
            val ready = mutableState.value as? LocalFileSigningState.Ready
            if (token != generation || ready?.token != token) return
            val result = checkNotNull(signature)
            val snapshot = checkNotNull(readyCertificate)
            signature = null
            readyCertificate = null
            mutableState.value = LocalFileSigningState.Saving
            PendingSave(ready, result, snapshot)
        }
        savePending(pending, discardUnfinished, retryOnFailure, destination, open)
    }

    private class PendingSave(
        val ready: LocalFileSigningState.Ready,
        val signature: LocalSignature,
        val snapshot: CertificateSigningSnapshot,
    )

    private fun savePending(
        pending: PendingSave,
        discardUnfinished: () -> Unit,
        retryOnFailure: Boolean,
        destination: () -> LocalSigningDestination?,
        open: () -> OutputStream,
    ) {
        val token = pending.ready.token
        var attempted = false
        var retainSnapshot = false
        var retainSignature = false
        try {
            checkCurrent(token, currentToken)
            checkNotNull(session.identityForSigning(pending.snapshot))
            open().use { output ->
                attempted = true
                writeSignatureChunks(pending.signature, output) {
                    checkCurrent(token, currentToken)
                    checkNotNull(session.identityForSigning(pending.snapshot))
                }
            }
            val saved = destination()
            synchronized(this) {
                checkCurrent(token, currentToken)
                checkNotNull(session.identityForSigning(pending.snapshot))
                val result = LocalFileSigningState.Saved(saved)
                if (saved != null) {
                    capabilities.watchSaved(result, pending.snapshot)
                    checkNotNull(session.identityForSigning(pending.snapshot))
                    readyCertificate = pending.snapshot
                    retainSnapshot = true
                }
                mutableState.value = result
            }
        } catch (_: Exception) {
            if (attempted) runCatching(discardUnfinished)
            retainSignature = synchronized(this) {
                val canRetry = retryOnFailure && token == generation &&
                    session.identityForSigning(pending.snapshot) != null
                if (canRetry) {
                    signature = pending.signature
                    readyCertificate = pending.snapshot
                    mutableState.value = LocalFileSigningState.Ready(
                        token, pending.ready.name, LocalSaveRetry.FAILED,
                    )
                }
                canRetry
            }
            retainSnapshot = retainSignature
            if (!retainSignature) {
                fail(token, session.certificateOr(pending.snapshot, LocalSigningFailure.SaveFailed))
            }
        } finally {
            if (!retainSignature) pending.signature.close()
            if (!retainSnapshot) pending.snapshot.close()
        }
    }

    @Synchronized
    fun cancelSavePicker(token: Long, retry: LocalSaveRetry = LocalSaveRetry.CANCELLED) {
        val ready = mutableState.value as? LocalFileSigningState.Ready ?: return
        if (token != generation || ready.token != token) return
        if (session.identityForSigning(checkNotNull(readyCertificate)) == null) {
            fail(token, LocalSigningFailure.CertificateUnavailable)
        } else {
            mutableState.value = LocalFileSigningState.Ready(token, ready.name, retry)
        }
    }

    @Synchronized
    fun shareSaved(displayed: LocalFileSigningState.Saved, share: (LocalSigningDestination) -> Boolean): Boolean {
        if (mutableState.value !== displayed) return false
        return runCatching {
            val destination = checkNotNull(displayed.destination)
            val snapshot = checkNotNull(readyCertificate)
            val identity = checkNotNull(session.identityForSigning(snapshot))
            session.withGeneration(snapshot.generation, identity) { share(destination) }
        }.getOrDefault(false)
    }

    @Synchronized
    override fun close() {
        generation++
        loadClaimed = false
        capabilities.revoke(mutableState.value)
        document?.fill(0)
        document = null
        certificate?.close()
        certificate = null
        readyCertificate?.close()
        readyCertificate = null
        signature?.close()
        signature = null
        mutableState.value = LocalFileSigningState.Idle
    }

    private val currentToken: Long
        get() = synchronized(this) { generation }

    @Synchronized
    fun certificateUnavailable(): Boolean {
        val active = mutableState.value !is LocalFileSigningState.Idle &&
            mutableState.value !is LocalFileSigningState.Saved
        if (active) fail(generation, LocalSigningFailure.CertificateUnavailable) else close()
        return active
    }

    @Synchronized
    fun fail(token: Long, reason: LocalSigningFailure = LocalSigningFailure.Unexpected) {
        if (token != generation) return
        close()
        mutableState.value = LocalFileSigningState.Failed(reason)
    }
}

private fun checkCurrent(token: Long, currentToken: Long) {
    if (token != currentToken) throw CancellationException()
}

private fun CertificateSession.certificateOr(
    snapshot: CertificateSigningSnapshot,
    fallback: LocalSigningFailure,
): LocalSigningFailure =
    if (identityForSigning(snapshot) == null) LocalSigningFailure.CertificateUnavailable else fallback

private class LocalSigningCapabilities(private val session: CertificateSession) {
    private var observer: AutoCloseable? = null

    fun createPreview(bytes: ByteArray, snapshot: CertificateSigningSnapshot): PdfPreviewSource? {
        if (!PdfPreviewSource.isPdf(bytes)) return null
        val source = PdfPreviewSource.copyOf(bytes, BouncyCastleCadesSigner.MAX_INPUT_BYTES)
        // Session callbacks revoke only their capability, without entering the controller monitor.
        observer = session.observeGeneration(snapshot.generation) { source.close() }
        return source
    }

    fun watchSaved(saved: LocalFileSigningState.Saved, snapshot: CertificateSigningSnapshot) {
        observer = session.observeGeneration(snapshot.generation) { saved.revoke() }
    }

    fun revoke(state: LocalFileSigningState) {
        if (state is LocalFileSigningState.Review) {
            state.document.close()
            state.previewSource?.close()
        }
        if (state is LocalFileSigningState.Saved) state.revoke()
        observer?.close()
        observer = null
    }
}

/** RSA keeps the existing signer; only supported in-memory EC keys reach the software EC engine. */
private fun signLocalDetached(
    bytes: ByteArray,
    identity: UnlockedIdentity,
    signer: CadesSigner,
    ecSigner: SoftwareEcCadesEngine,
): LocalSignature {
    val ecAlgorithm = SoftwareEcSignatureAlgorithm.entries.firstOrNull {
        SoftwareEcCurvePolicy.publicSpec(identity.certificate, SoftwareEcCurvePolicy.parameters(it)) != null
    }
    if (ecAlgorithm == null) {
        val result = signer.signDetached(bytes, identity, SigningAlgorithm.SHA256_WITH_RSA)
        check(result is LocalSignatureResult.Success)
        return result.signature
    }
    check(identity.keystorePlacement == null)
    val result = identity.withPrivateKey {
        ecSigner.signDetached(bytes, SoftwareEcSignatureRequest(it, identity.certificate, ecAlgorithm))
    }
    check(result is SoftwareEcCadesResult.Success)
    return LocalSignature(result.cmsDer)
}

/**
 * Null denotes an oversized stream. Keep the original cap-plus-one read boundary and
 * reject zero-byte reads, without allocating a maximum-sized buffer for small inputs.
 */
internal fun readLocalSigningBytes(
    input: InputStream,
    allocate: (Int) -> ByteArray = ::ByteArray,
    authorize: () -> Unit,
): ByteArray? {
    val limit = BouncyCastleCadesSigner.MAX_INPUT_BYTES
    val accumulator = BoundedClearingAccumulator(limit, allocate = allocate)
    try {
        val chunk = allocate(DEFAULT_BUFFER_SIZE)
        try {
            return readLocalSigningChunks(input, chunk, accumulator, limit, authorize)
        } finally {
            chunk.fill(0)
        }
    } finally {
        accumulator.clear()
    }
}

private fun readLocalSigningChunks(
    input: InputStream,
    chunk: ByteArray,
    accumulator: BoundedClearingAccumulator,
    limit: Int,
    authorize: () -> Unit,
): ByteArray? {
    var size = 0
    while (size <= limit) {
        authorize()
        val count = input.read(chunk, 0, minOf(chunk.size, limit + 1 - size))
        if (count < 0) return accumulator.toByteArray()
        check(count > 0)
        size += count
        if (size <= limit) accumulator.write(chunk, 0, count)
    }
    return null
}

private fun writeSignatureChunks(
    value: LocalSignature,
    output: OutputStream,
    authorize: () -> Unit,
) {
    value.withBytes { bytes ->
        var offset = 0
        while (offset < bytes.size) {
            authorize()
            val count = minOf(DEFAULT_BUFFER_SIZE, bytes.size - offset)
            output.write(bytes, offset, count)
            offset += count
        }
    }
}
