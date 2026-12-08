package dev.junta.firmamobile.signing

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

internal sealed interface LocalFileSigningState {
    data object Idle : LocalFileSigningState
    data object Loading : LocalFileSigningState
    class Review(
        val token: Long,
        val name: String,
        val document: ActualDocumentMetadata,
        val certificateOwner: String,
    ) : LocalFileSigningState
    data object Signing : LocalFileSigningState
    class Ready(val token: Long, val name: String) : LocalFileSigningState
    class AwaitingSave(val ready: Ready) : LocalFileSigningState
    data object Saving : LocalFileSigningState
    data object Saved : LocalFileSigningState
    class Failed(val reason: LocalSigningFailure) : LocalFileSigningState
}

internal enum class LocalSigningFailure { READ, LIMIT, SIGN, SAVE, PICKER }

private class LocalSigningLimitException : Exception()

/** Owns one local selection; no portal request, network, or filesystem staging. */
internal class LocalFileSigningController(
    private val session: CertificateSession,
    private val signer: CadesSigner = BouncyCastleCadesSigner(),
    private val ecSigner: SoftwareEcCadesEngine = SoftwareEcCadesEngine(),
) : Closeable {
    private val mutableState = MutableStateFlow<LocalFileSigningState>(LocalFileSigningState.Idle)
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var document: ByteArray? = null
    private var certificate: CertificateSigningSnapshot? = null
    private var readyCertificate: CertificateSigningSnapshot? = null
    private var signature: LocalSignature? = null

    @Synchronized
    fun begin(): Long {
        close()
        mutableState.value = LocalFileSigningState.Loading
        return generation
    }

    fun load(token: Long, name: String, open: () -> InputStream) {
        val buffer = ByteArray(BouncyCastleCadesSigner.MAX_INPUT_BYTES + 1)
        var loaded: ByteArray? = null
        try {
            checkCurrent(token)
            val size = open().use { input -> readBounded(input, buffer) { checkCurrent(token) } }
            loaded = buffer.copyOf(size)
            synchronized(this) {
                checkCurrent(token)
                check(mutableState.value is LocalFileSigningState.Loading)
                val snapshot = checkNotNull(session.signingSnapshot())
                certificate = snapshot
                val metadata = ActualDocumentMetadata(
                    size,
                    MessageDigest.getInstance("SHA-256").digest(loaded),
                    SensitiveSigningCopyObserver {},
                )
                document = loaded
                loaded = null
                mutableState.value = LocalFileSigningState.Review(
                    token, name, metadata, snapshot.summary.ownerName,
                )
            }
        } catch (_: LocalSigningLimitException) {
            fail(token, LocalSigningFailure.LIMIT)
        } catch (_: Exception) {
            fail(token, LocalSigningFailure.READ)
        } finally {
            buffer.fill(0)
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
            review.document.close()
            mutableState.value = LocalFileSigningState.Signing
            Triple(bytes, snapshot, review.name)
        }
        val (bytes, snapshot, name) = pending
        var ownedSnapshot: CertificateSigningSnapshot? = snapshot
        var generated: LocalSignature? = null
        try {
            checkCurrent(token)
            val identity = checkNotNull(session.revocableIdentityForSigning(snapshot))
            generated = signLocalDetached(bytes, identity, signer, ecSigner)
            checkCurrent(token)
            check(generated.withBytes { OfflineCmsVerifier.verify(it, bytes).status } == OfflineCmsStatus.VERIFIED)
            synchronized(this) {
                checkCurrent(token)
                checkNotNull(session.identityForSigning(snapshot))
                signature = generated
                generated = null
                readyCertificate = ownedSnapshot
                ownedSnapshot = null
                mutableState.value = LocalFileSigningState.Ready(token, name)
            }
        } catch (_: Exception) {
            fail(token, LocalSigningFailure.SIGN)
        } finally {
            bytes.fill(0)
            ownedSnapshot?.close()
            generated?.close()
        }
    }

    /** Claim the picker synchronously, before launching any external activity. */
    @Synchronized
    fun requestSave(ready: LocalFileSigningState.Ready): LocalFileSigningState.AwaitingSave? {
        if (ready.token != generation || mutableState.value !== ready) return null
        return LocalFileSigningState.AwaitingSave(ready).also { mutableState.value = it }
    }

    /** Consume exactly one picker result before dispatching any output IO. */
    @Synchronized
    fun finishSavePicker(pending: LocalFileSigningState.AwaitingSave, selected: Boolean): Boolean {
        val token = pending.ready.token
        if (token != generation || mutableState.value !== pending) return false
        mutableState.value = if (selected) {
            LocalFileSigningState.Saving
        } else {
            LocalFileSigningState.Ready(token, pending.ready.name)
        }
        return selected
    }

    fun save(token: Long, discardUnfinished: () -> Unit = {}, open: () -> OutputStream) {
        val (owned, readySnapshot) = synchronized(this) {
            if (token != generation || mutableState.value != LocalFileSigningState.Saving) return
            val result = signature ?: return
            val snapshot = checkNotNull(readyCertificate)
            signature = null
            readyCertificate = null
            result to snapshot
        }
        var attempted = false
        try {
            checkCurrent(token)
            checkNotNull(session.identityForSigning(readySnapshot))
            open().use { output ->
                attempted = true
                writeSignatureChunks(token, readySnapshot, owned, output)
            }
            synchronized(this) {
                checkCurrent(token)
                checkNotNull(session.identityForSigning(readySnapshot))
                mutableState.value = LocalFileSigningState.Saved
            }
        } catch (_: Exception) {
            if (attempted) runCatching(discardUnfinished)
            fail(token, LocalSigningFailure.SAVE)
        } finally {
            owned.close()
            readySnapshot.close()
        }
    }

    private fun writeSignatureChunks(
        token: Long,
        snapshot: CertificateSigningSnapshot,
        value: LocalSignature,
        output: OutputStream,
    ) {
        value.withBytes { bytes ->
            var offset = 0
            while (offset < bytes.size) {
                checkCurrent(token)
                checkNotNull(session.identityForSigning(snapshot))
                val count = minOf(DEFAULT_BUFFER_SIZE, bytes.size - offset)
                output.write(bytes, offset, count)
                offset += count
            }
        }
    }

    @Synchronized
    override fun close() {
        generation++
        (mutableState.value as? LocalFileSigningState.Review)?.document?.close()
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

    @Synchronized
    private fun checkCurrent(token: Long) {
        if (token != generation) throw CancellationException()
    }

    @Synchronized
    fun fail(token: Long, reason: LocalSigningFailure = LocalSigningFailure.PICKER) {
        if (token != generation) return
        close()
        mutableState.value = LocalFileSigningState.Failed(reason)
    }
}

private fun readBounded(input: InputStream, buffer: ByteArray, checkCurrent: () -> Unit): Int {
    var size = 0
    while (size < buffer.size) {
        checkCurrent()
        val count = input.read(buffer, size, minOf(DEFAULT_BUFFER_SIZE, buffer.size - size))
        if (count < 0) break
        check(count > 0)
        size += count
    }
    if (size > BouncyCastleCadesSigner.MAX_INPUT_BYTES) throw LocalSigningLimitException()
    return size
}

/** RSA keeps the existing signer; only in-memory P-256/P-384 keys reach the software EC engine. */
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
