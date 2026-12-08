package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesEngine
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging

object XsigVerifier {
    internal const val MAX_XSIG_BYTES = 2_097_152
    private const val MAX_ORIGINAL_BYTES = NativeXadesEngine.MAX_INPUT
    private const val MAX_SIGNER_DISPLAY_LENGTH = 256
    private val engine = NativeXadesEngine()

    // Detekt: early returns keep each terminal verification state explicit and
    // prevent nested cryptographic checks.
    @Suppress("ReturnCount", "MagicNumber")
    fun verify(bytes: ByteArray, original: ByteArray?): XsigVerificationResult {
        if (bytes.isEmpty()) return result(XsigCryptographicStatus.READ_FAILED)
        if (bytes.size > MAX_XSIG_BYTES) return result(XsigCryptographicStatus.LIMIT_EXCEEDED)

        val document = runCatching {
            NativeSigningXml.parse(bytes, MAX_XSIG_BYTES, preflight = true)
        }.getOrNull() ?: return result(XsigCryptographicStatus.UNSUPPORTED)
        if (document.documentElement.localName == "Facturae") {
            return OfflineFacturaeProfile.verify(document, original)
        }
        val profile = XsigProfileClassifier.classify(document)
            ?: return result(XsigCryptographicStatus.UNSUPPORTED)

        return try {
            verifyProfile(bytes, original, profile)
        } finally {
            profile.embeddedPayload?.fill(0)
        }
    }

    private fun verifyProfile(
        bytes: ByteArray, original: ByteArray?, profile: XsigProfile,
    ): XsigVerificationResult {
        val invalidInput = inputStatus(original, profile.packaging == NativeXadesPackaging.EXTERNALLY_DETACHED)
        if (invalidInput != null) return result(invalidInput, profile)
        val payload = profile.embeddedPayload ?: original
        val status = when {
            payload == null || payload.isEmpty() -> XsigCryptographicStatus.INVALID
            payload.size > NativeXadesEngine.MAX_INPUT -> XsigCryptographicStatus.LIMIT_EXCEEDED
            engine.verify(bytes, payload, profile.certificate, profile.algorithm, profile.options) ->
                XsigCryptographicStatus.VERIFIED
            else -> XsigCryptographicStatus.INVALID
        }
        return result(status, profile)
    }

    private fun inputStatus(original: ByteArray?, detached: Boolean): XsigCryptographicStatus? {
        return when {
            detached && original == null -> XsigCryptographicStatus.ORIGINAL_REQUIRED
            !detached && original != null -> XsigCryptographicStatus.INVALID
            original != null && original.size > MAX_ORIGINAL_BYTES -> XsigCryptographicStatus.LIMIT_EXCEEDED
            else -> null
        }
    }

    private fun result(
        status: XsigCryptographicStatus,
        profile: XsigProfile? = null,
    ) = XsigVerificationResult(
        cryptographicStatus = status,
        certificateTrust = XsigCertificateTrust.NOT_EVALUATED,
        packaging = profile?.packaging,
        signerDisplay = profile?.certificate?.subjectX500Principal?.name?.take(MAX_SIGNER_DISPLAY_LENGTH),
    )
}
