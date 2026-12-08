package dev.junta.firmamobile.signing

import dev.junta.firmamobile.afirma.servlet.AutoFirmaXmlEncoding
import dev.junta.firmamobile.afirma.servlet.NativeSigningXml
import dev.junta.firmamobile.afirma.servlet.NativeXadesEngine
import dev.junta.firmamobile.afirma.servlet.NativeXadesPackaging
import org.w3c.dom.Document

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

        return runCatching {
            XsigWireXml.withUtf8(bytes, MAX_XSIG_BYTES) { utf8 ->
                val document = NativeSigningXml.parse(utf8, MAX_XSIG_BYTES, preflight = true)
                verifyDocument(document, utf8, original)
            }
        }.getOrElse { result(XsigCryptographicStatus.UNSUPPORTED) }
    }

    private fun verifyDocument(document: Document, bytes: ByteArray, original: ByteArray?): XsigVerificationResult {
        if (document.documentElement.localName == "Facturae") {
            return OfflineFacturaeProfile.verify(document, original)
        }
        return XsigProfileClassifier.classify(document)?.let { profile ->
            try {
                verifyProfile(document, bytes, original, profile)
            } finally {
                profile.embeddedPayload?.fill(0)
            }
        } ?: result(XsigCryptographicStatus.UNSUPPORTED)
    }

    private fun verifyProfile(
        document: Document, bytes: ByteArray, original: ByteArray?, profile: XsigProfile,
    ): XsigVerificationResult {
        val invalidInput = inputStatus(original, profile.packaging == NativeXadesPackaging.EXTERNALLY_DETACHED)
        if (invalidInput != null) return result(invalidInput, profile)
        val payload = profile.embeddedPayload ?: original
        val status = when {
            payload == null || payload.isEmpty() -> XsigCryptographicStatus.INVALID
            payload.size > NativeXadesEngine.MAX_INPUT -> XsigCryptographicStatus.LIMIT_EXCEEDED
            verifies(document, bytes, payload, profile) ->
                XsigCryptographicStatus.VERIFIED
            else -> XsigCryptographicStatus.INVALID
        }
        return result(status, profile)
    }

    private fun verifies(document: Document, bytes: ByteArray, payload: ByteArray, profile: XsigProfile): Boolean =
        if (profile.certificateV2) {
            OfflineFacturaeProfile.verifyClassifiedV2(document, payload, profile)
        } else {
            engine.verify(bytes, payload, profile.certificate, profile.algorithm, profile.options)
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

/** Normalize only the XML declaration. Signature references still cover the same canonical nodes;
 * syntactic, DTD and structural checks remain the responsibility of the bounded XML parser. */
internal object XsigWireXml {
    private val declaredCharset = Regex("""^<\?xml(?=\s)[^?]*?\sencoding\s*=\s*['"]([A-Za-z0-9._-]+)['"]""")

    fun <T> withUtf8(bytes: ByteArray, limit: Int, block: (ByteArray) -> T): T {
        require(bytes.isNotEmpty() && bytes.size <= limit)
        if (AutoFirmaXmlEncoding.supportsLocalSigning(bytes)) return block(bytes)
        val decoded = requireNotNull(AutoFirmaXmlEncoding.decodeCandidate(bytes))
        val charset = declaredCharset.find(decoded)?.groups?.get(1)
        val text = if (charset == null) decoded else decoded.replaceRange(charset.range, "UTF-8")
        val normalized = text.toByteArray(Charsets.UTF_8)
        return try {
            require(normalized.size <= limit)
            block(normalized)
        } finally { normalized.fill(0) }
    }
}
