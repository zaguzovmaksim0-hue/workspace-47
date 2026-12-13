package dev.junta.firmamobile.ui.offlineverification

import dev.junta.firmamobile.signing.XsigCryptographicStatus
import dev.junta.firmamobile.signing.XsigVerifier
import dev.junta.firmamobile.verification.OfflineCmsResult
import dev.junta.firmamobile.verification.OfflineCmsStatus
import dev.junta.firmamobile.verification.OfflinePadesVerifier
import java.security.cert.X509Certificate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MAX_OFFLINE_UI_SIGNERS = 8

internal object OfflineVerificationWorker {
    // Process-wide, with no input stored in it. Even repeated dialog dismissal/reopening
    // cannot accumulate blocking provider/crypto calls. A nonpreemptible old call may
    // delay the next one, but never gets permission to publish its stale result.
    private val operationGate = Mutex()

    suspend fun verify(
        cmsSource: OfflineDocumentSource,
        originalSource: OfflineDocumentSource?,
        trustedTsaCertificates: Set<X509Certificate>? = null,
        verifyCms: (ByteArray, ByteArray?) -> OfflineCmsResult,
    ): OfflineVerificationCompletion = inspect(cmsSource, originalSource, trustedTsaCertificates, verifyCms) {}

    suspend fun inspect(
        cmsSource: OfflineDocumentSource,
        originalSource: OfflineDocumentSource?,
        trustedTsaCertificates: Set<X509Certificate>? = null,
        verifyCms: (ByteArray, ByteArray?) -> OfflineCmsResult,
        onDetails: (OfflineEvidence) -> Unit,
    ): OfflineVerificationCompletion {
        val context = currentCoroutineContext()
        return operationGate.withLock {
            var cms: ByteArray? = null
            var original: ByteArray? = null
            try {
                cms = BoundedOfflineDocument.read(cmsSource, OfflineInputKind.CMS) { context.ensureActive() }
                context.ensureActive()
                // XML can contain a literal PDF marker in its first 1 KiB.
                val isXml = OfflineXmlPrefix.matches(cms)
                val isPdf = !isXml && OfflinePadesVerifier.isPdf(cms)
                if (isPdf && originalSource != null) {
                    context.ensureActive()
                    return@withLock OfflineVerificationCompletion(
                        OfflineVerificationOutcome.INVALID,
                        pdfOriginalConflict = true,
                    )
                }
                original = originalSource?.let { source ->
                    BoundedOfflineDocument.read(source, OfflineInputKind.ORIGINAL) { context.ensureActive() }
                }
                context.ensureActive()
                val result = when {
                    isXml -> xmlCompletion(cms, original)
                    isPdf -> {
                        val pdf = OfflinePadesVerifier.verify(cms, trustedTsaCertificates)
                        completion(OfflineCmsResult(pdf.status, pdf.verifiedSigners)).copy(document = pdf.document)
                    }
                    else -> completion(verifyCms(cms, original))
                }
                context.ensureActive()
                if (result.outcome == OfflineVerificationOutcome.VERIFIED) {
                    inspectEvidence(cms, original, isXml, isPdf)?.let(onDetails)
                }
                context.ensureActive()
                result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: OfflineInputTooLargeException) {
                OfflineVerificationCompletion(OfflineVerificationOutcome.LIMIT_EXCEEDED)
            } catch (_: OutOfMemoryError) {
                OfflineVerificationCompletion(OfflineVerificationOutcome.LIMIT_EXCEEDED)
            } catch (_: Exception) {
                // Provider/crypto exception messages can contain document or certificate data.
                OfflineVerificationCompletion(OfflineVerificationOutcome.READ_FAILED)
            } finally {
                cms?.fill(0)
                original?.fill(0)
            }
        }
    }

    private fun xmlCompletion(bytes: ByteArray, original: ByteArray?): OfflineVerificationCompletion =
        when (XsigVerifier.verify(bytes, original).cryptographicStatus) {
            XsigCryptographicStatus.VERIFIED -> OfflineVerificationCompletion(OfflineVerificationOutcome.VERIFIED, 1)
            XsigCryptographicStatus.INVALID -> OfflineVerificationCompletion(OfflineVerificationOutcome.INVALID)
            XsigCryptographicStatus.UNSUPPORTED -> OfflineVerificationCompletion(OfflineVerificationOutcome.UNSUPPORTED)
            XsigCryptographicStatus.LIMIT_EXCEEDED ->
                OfflineVerificationCompletion(OfflineVerificationOutcome.LIMIT_EXCEEDED)
            XsigCryptographicStatus.ORIGINAL_REQUIRED ->
                OfflineVerificationCompletion(OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED)
            XsigCryptographicStatus.READ_FAILED -> OfflineVerificationCompletion(OfflineVerificationOutcome.READ_FAILED)
        }

    private fun completion(result: OfflineCmsResult): OfflineVerificationCompletion {
        if (result.status == OfflineCmsStatus.VERIFIED && result.verifiedSigners !in 1..MAX_OFFLINE_UI_SIGNERS) {
            return OfflineVerificationCompletion(OfflineVerificationOutcome.INVALID)
        }
        val outcome = when (result.status) {
            OfflineCmsStatus.VERIFIED -> OfflineVerificationOutcome.VERIFIED
            OfflineCmsStatus.INVALID -> OfflineVerificationOutcome.INVALID
            OfflineCmsStatus.UNSUPPORTED -> OfflineVerificationOutcome.UNSUPPORTED
            OfflineCmsStatus.LIMIT_EXCEEDED -> OfflineVerificationOutcome.LIMIT_EXCEEDED
            OfflineCmsStatus.DETACHED_CONTENT_REQUIRED -> OfflineVerificationOutcome.DETACHED_CONTENT_REQUIRED
        }
        val count = if (outcome == OfflineVerificationOutcome.VERIFIED) result.verifiedSigners else 0
        return OfflineVerificationCompletion(outcome, count)
    }
}
