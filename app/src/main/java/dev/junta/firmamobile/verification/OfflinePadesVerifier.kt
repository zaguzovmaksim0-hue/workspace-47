package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.afirma.servlet.NativePdfRevisionRange
import dev.junta.firmamobile.afirma.servlet.NativePdfPriorSignature
import dev.junta.firmamobile.afirma.servlet.NativePdfTimestampIntegrity
import dev.junta.firmamobile.afirma.servlet.NativePdfSignatureHistory
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.ecAlgorithm
import dev.junta.firmamobile.afirma.servlet.NativePdfSignerAlgorithms
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder

private const val MAX_DISPLAY_CHARACTERS = 256
private const val MAX_PDF_MEMORY_BYTES = 16_777_216L

internal data class OfflineDocumentSignature(
    val signer: String,
    val claimedTime: String?,
    val verified: Boolean,
    val laterChanges: Boolean = false,
)

internal data class OfflinePadesResult(
    val status: OfflineCmsStatus,
    val verifiedSigners: Int = 0,
    val document: OfflineDocumentVerification? = null,
)

internal data class OfflineDocumentVerification(
    val signatures: List<OfflineDocumentSignature>,
    val unsignedChanges: Boolean = false,
    // True only when the entire revision chain verifies and ends in a DocTimeStamp.
    // The CMS signer's own revision coverage remains unchanged.
    val verifiedTrailingTimestampCoverage: Boolean = false,
)

/** Metadata is transient UI data only; never pass it to the session journal. */
internal fun offlineDisplayText(value: String): String = value.take(MAX_DISPLAY_CHARACTERS).filterNot {
    it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069'
}

internal object OfflinePadesVerifier {
    const val MAX_BYTES = NativeAfirmaLimits.PDF_OUTPUT_BYTES

    fun isPdf(bytes: ByteArray): Boolean = PdfPreviewSource.hasPdfHeaderInPrefix(bytes) &&
        !OfflineCmsPrefix.isSignedData(bytes)

    // Detached PDF byte ranges are octets (id-data), not another typed CMS object.
    fun acceptsSignedContentType(oid: String): Boolean = oid == CMSObjectIdentifiers.data.id

    fun verify(pdf: ByteArray): OfflinePadesResult {
        val rejection = preflight(pdf)
        if (rejection != null) return OfflinePadesResult(rejection)
        val snapshot = pdf.copyOf()
        return try {
            val memory = MemoryUsageSetting.setupMainMemoryOnly(MAX_PDF_MEMORY_BYTES)
            PDDocument.load(snapshot, "", null, null, memory).use { doc ->
                val history = checkNotNull(NativePdfSignatureHistory.inspectForVerification(snapshot, doc))
                val outcomes = history.filter { it.supportedCms }.map { verifyEntry(snapshot, doc, it) }
                val changed = history.lastOrNull()?.revisionEnd?.let { it < snapshot.size } ?: false
                val signatures = outcomes.map { it.first }
                val status = documentStatus(snapshot, doc, history, outcomes, changed)
                OfflinePadesResult(
                    status,
                    signatures.count { it.verified },
                    document = OfflineDocumentVerification(
                        signatures, changed,
                        verifiedTrailingTimestampCoverage = status == OfflineCmsStatus.VERIFIED &&
                            history.lastOrNull()?.documentTimestamp == true,
                    ),
                )
            }
        } catch (_: Exception) {
            OfflinePadesResult(OfflineCmsStatus.INVALID)
        } finally { snapshot.fill(0) }
    }

    private fun preflight(pdf: ByteArray): OfflineCmsStatus? =
        when {
            pdf.size > MAX_BYTES -> OfflineCmsStatus.LIMIT_EXCEEDED
            !PdfPreviewSource.hasPdfHeaderInPrefix(pdf) -> OfflineCmsStatus.INVALID
            else -> null
        }

    private fun documentStatus(
        snapshot: ByteArray, doc: PDDocument, history: List<NativePdfPriorSignature>,
        outcomes: List<Pair<OfflineDocumentSignature, OfflineCmsStatus>>, changed: Boolean,
    ): OfflineCmsStatus {
        return when {
            changed || history.isEmpty() || outcomes.any { it.second == OfflineCmsStatus.INVALID } ->
                OfflineCmsStatus.INVALID
            history.filter { it.documentTimestamp }.any { !timestampIntact(snapshot, doc, it) } ->
                OfflineCmsStatus.INVALID
            history.any { !it.supportedCms && !it.documentTimestamp } ||
                outcomes.any { it.second == OfflineCmsStatus.UNSUPPORTED } || outcomes.isEmpty() ->
                OfflineCmsStatus.UNSUPPORTED
            else -> OfflineCmsStatus.VERIFIED
        }
    }

    private fun verifyEntry(
        snapshot: ByteArray, doc: PDDocument, entry: NativePdfPriorSignature,
    ): Pair<OfflineDocumentSignature, OfflineCmsStatus> {
        val signature = doc.signatureDictionaries.single { it.byteRange.toList() == entry.range }
        val content = checkNotNull(NativePdfRevisionRange.extract(snapshot, entry.range.toIntArray()))
        val contents = signature.contents.copyOf()
        return try {
            val der = ASN1InputStream(contents).use { it.readObject().encoded }
            try {
                val cms = CMSSignedData(CMSProcessableByteArray(content), der)
                val signer = cms.signerInfos.signers.single()
                val certificate = cms.certificates.getMatches(null).filter(signer.sid::match).single()
                val status = if (acceptsSignedContentType(cms.signedContentTypeOID)) {
                    verifySigner(signer, certificate)
                } else {
                    OfflineCmsStatus.UNSUPPORTED
                }
                OfflineDocumentSignature(
                    offlineDisplayText(certificate.subject.toString()),
                    entry.claimedTime?.let(::offlineDisplayText), status == OfflineCmsStatus.VERIFIED,
                    entry.revisionEnd < snapshot.size,
                ) to status
            } finally { der.fill(0) }
        } finally { content.fill(0); contents.fill(0) }
    }

    private fun timestampIntact(pdf: ByteArray, doc: PDDocument, entry: NativePdfPriorSignature): Boolean {
        val signature = doc.signatureDictionaries.single { it.byteRange.toList() == entry.range }
        val content = checkNotNull(NativePdfRevisionRange.extract(pdf, entry.range.toIntArray()))
        val contents = signature.contents.copyOf()
        return try {
            NativePdfTimestampIntegrity.verify(contents, content)
        } finally {
            content.fill(0)
            contents.fill(0)
        }
    }

    private fun verifySigner(
        signer: SignerInformation,
        certificate: X509CertificateHolder,
    ): OfflineCmsStatus = try {
        // Offline verification enforces modern SHA-2 digests; legacy SHA-1 remains in NativePdfSignerAlgorithms
        // for signing and history compatibility only.
        OfflineCmsAlgorithmPolicy.validateDigestIdentifier(signer.toASN1Structure().digestAlgorithm)
        val algorithm = checkNotNull(NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID))
        val leaf = JcaX509CertificateConverter().setProvider(BundledBouncyCastle.provider).getCertificate(certificate)
        require(algorithm.acceptsCertificate(leaf))
        require(algorithm.ecAlgorithm() == null ||
            signer.toASN1Structure().digestEncryptionAlgorithm.parameters == null)
        val publicKey = leaf.publicKey
        val verifier = JcaSimpleSignerInfoVerifierBuilder().setProvider(BundledBouncyCastle.provider).build(publicKey)
        require(signer.verify(verifier))
        validateAttributes(signer, certificate)
        OfflineCmsStatus.VERIFIED
    } catch (_: OfflineCmsUnsupportedProfileException) {
        OfflineCmsStatus.UNSUPPORTED
    } catch (_: Exception) {
        OfflineCmsStatus.INVALID
    }

    private fun validateAttributes(signer: SignerInformation, certificate: X509CertificateHolder) {
        // Validate each binding independently when v1 and v2 occur together (RFC 5035).
        optionalAttribute(signer, PKCSObjectIdentifiers.id_aa_signingCertificate)?.let {
            OfflineCmsLegacyCertificatePolicy.validate(it, certificate)
        }
        optionalAttribute(signer, PKCSObjectIdentifiers.id_aa_signingCertificateV2)?.let {
            OfflineCmsSigningCertificatePolicy.validate(it, certificate, setOf(signer.digestAlgOID))
        }
        optionalAttribute(signer, PKCSObjectIdentifiers.id_aa_ets_sigPolicyId)?.let(OfflineCmsSignaturePolicy::validate)
        optionalAttribute(signer, CMSAttributes.signingTime)?.let(OfflineCmsSigningTimePolicy::validate)
    }

    private fun optionalAttribute(signer: SignerInformation, oid: ASN1ObjectIdentifier): ASN1Encodable? =
        signer.signedAttributes?.getAll(oid)?.let { entries ->
            require(entries.size() <= 1) { "Duplicate signed attribute" }
            if (entries.size() == 0) null else {
                val values = Attribute.getInstance(entries.get(0)).attrValues
                require(values.size() == 1) { "Invalid signed attribute values" }
                values.getObjectAt(0)
            }
        }
}
