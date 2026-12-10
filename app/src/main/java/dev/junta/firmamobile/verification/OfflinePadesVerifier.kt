package dev.junta.firmamobile.verification

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.junta.firmamobile.afirma.servlet.NativeAfirmaLimits
import dev.junta.firmamobile.afirma.servlet.NativePdfPriorSignature
import dev.junta.firmamobile.afirma.servlet.NativePdfRevisionRange
import dev.junta.firmamobile.afirma.servlet.NativePdfSignatureHistory
import dev.junta.firmamobile.afirma.servlet.NativePdfSignerAlgorithms
import dev.junta.firmamobile.afirma.servlet.NativePdfTimestampIntegrity
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.PdfPreviewSource
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.ecAlgorithm
import dev.junta.firmamobile.signing.isValidSignerLeafCertificate
import java.security.cert.CertPathBuilder
import java.security.cert.CertStore
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.util.Date
import org.bouncycastle.asn1.ASN1Encodable
import org.bouncycastle.asn1.ASN1InputStream
import org.bouncycastle.asn1.ASN1ObjectIdentifier
import org.bouncycastle.asn1.cms.Attribute
import org.bouncycastle.asn1.cms.CMSAlgorithmProtection
import org.bouncycastle.asn1.cms.CMSAttributes
import org.bouncycastle.asn1.cms.CMSObjectIdentifiers
import org.bouncycastle.asn1.cms.SignedData
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.SignerInformation
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder
import org.bouncycastle.tsp.TimeStampToken

private const val MAX_DISPLAY_CHARACTERS = 256
private const val MAX_PDF_MEMORY_BYTES = 16_777_216L
private const val SUBFILTER_CADES_DETACHED = "ETSI.CAdES.detached"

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

private data class ExtractedPdfInspection(
    val history: List<NativePdfPriorSignature>,
    val contentsByRange: Map<List<Int>, ByteArray>,
    val finalSnapshot: PdfDocSnapshot?,
)

private data class VerifiedCmsEntry(
    val signature: OfflineDocumentSignature,
    val status: OfflineCmsStatus,
    val certificate: X509Certificate?,
    val revisionEnd: Int,
)

@Suppress("TooManyFunctions")
internal object OfflinePadesVerifier {
    const val MAX_BYTES = NativeAfirmaLimits.PDF_OUTPUT_BYTES

    fun isPdf(bytes: ByteArray): Boolean = PdfPreviewSource.hasPdfHeaderInPrefix(bytes) &&
        !OfflineCmsPrefix.isSignedData(bytes)

    // Detached PDF byte ranges are octets (id-data), not another typed CMS object.
    fun acceptsSignedContentType(oid: String): Boolean = oid == CMSObjectIdentifiers.data.id

    /**
     * Verifies PAdES signatures and DocTimeStamps in [pdf].
     * When [trustedTsaCertificates] is null (default), DocTimeStamps are evaluated for
     * cryptographic integrity only (preserving offline verification without a trust store).
     * When non-null, each DocTimeStamp signer must match a pinned leaf certificate or build
     * a valid PKIX chain to a CA anchor in [trustedTsaCertificates] at genTime.
     */
    fun verify(
        pdf: ByteArray,
        trustedTsaCertificates: Set<X509Certificate>? = null,
    ): OfflinePadesResult {
        val rejection = preflight(pdf)
        if (rejection != null) return OfflinePadesResult(rejection)
        var snapshot: ByteArray? = null
        var extracted: ExtractedPdfInspection? = null
        return try {
            val bytes = pdf.copyOf().also { snapshot = it }
            extracted = extractInspection(bytes)
            val history = extracted.history
            val outcomes = history.filter { it.supportedCms }.map { entry ->
                verifyEntry(bytes, extracted.contentsByRange.getValue(entry.range), entry)
            }
            val shadowTampered = extracted.finalSnapshot != null &&
                !PdfIncrementalUpdatePolicy.verifyTimestampIncrements(bytes, history, extracted.finalSnapshot)
            val trailingCut = history.lastOrNull()?.revisionEnd?.let { it < bytes.size } ?: false
            val changed = trailingCut || shadowTampered
            val timestampsValid = verifyTimestamps(
                bytes,
                history,
                extracted.contentsByRange,
                outcomes,
                trustedTsaCertificates,
            )
            val signatures = outcomes.map { it.signature }
            val status = documentStatus(history, outcomes, changed, timestampsValid)
            OfflinePadesResult(
                status,
                signatures.count { it.verified },
                document = OfflineDocumentVerification(
                    signatures,
                    changed,
                    verifiedTrailingTimestampCoverage = status == OfflineCmsStatus.VERIFIED &&
                        timestampsValid &&
                        history.lastOrNull()?.documentTimestamp == true,
                ),
            )
        } catch (_: OutOfMemoryError) {
            OfflinePadesResult(OfflineCmsStatus.LIMIT_EXCEEDED)
        } catch (_: Exception) {
            OfflinePadesResult(OfflineCmsStatus.INVALID)
        } finally {
            extracted?.contentsByRange?.values?.forEach { it.fill(0) }
            snapshot?.fill(0)
        }
    }

    private fun extractInspection(snapshot: ByteArray): ExtractedPdfInspection {
        val memory = MemoryUsageSetting.setupMainMemoryOnly(MAX_PDF_MEMORY_BYTES)
        return PDDocument.load(snapshot, "", null, null, memory).use { doc ->
            val history = checkNotNull(NativePdfSignatureHistory.inspectForVerification(snapshot, doc))
            val contentsByRange = history.associate { entry ->
                val signature = doc.signatureDictionaries.single { it.byteRange.toList() == entry.range }
                entry.range to signature.contents.copyOf()
            }
            val tsRanges = history.filter { it.documentTimestamp }.map { it.range }.toSet()
            val finalSnapshot = if (tsRanges.isNotEmpty()) {
                PdfIncrementalUpdatePolicy.captureSnapshot(doc, tsRanges)
            } else {
                null
            }
            ExtractedPdfInspection(history, contentsByRange, finalSnapshot)
        }
    }

    private fun preflight(pdf: ByteArray): OfflineCmsStatus? =
        when {
            pdf.size > MAX_BYTES -> OfflineCmsStatus.LIMIT_EXCEEDED
            !PdfPreviewSource.hasPdfHeaderInPrefix(pdf) -> OfflineCmsStatus.INVALID
            else -> null
        }

    private fun documentStatus(
        history: List<NativePdfPriorSignature>,
        outcomes: List<VerifiedCmsEntry>,
        changed: Boolean,
        timestampsValid: Boolean,
    ): OfflineCmsStatus {
        return when {
            changed || history.isEmpty() || !timestampsValid -> OfflineCmsStatus.INVALID
            outcomes.any { it.status == OfflineCmsStatus.INVALID } -> OfflineCmsStatus.INVALID
            history.any { !it.supportedCms && !it.documentTimestamp } ||
                outcomes.any { it.status == OfflineCmsStatus.UNSUPPORTED } || outcomes.isEmpty() ->
                OfflineCmsStatus.UNSUPPORTED
            else -> OfflineCmsStatus.VERIFIED
        }
    }

    @Suppress("ReturnCount")
    private fun verifyTimestamps(
        snapshot: ByteArray,
        history: List<NativePdfPriorSignature>,
        contentsByRange: Map<List<Int>, ByteArray>,
        outcomes: List<VerifiedCmsEntry>,
        trustedTsaCertificates: Set<X509Certificate>?,
    ): Boolean {
        var previousGenTime: Date? = null
        val provenSignatures = mutableSetOf<Int>()
        for (entry in history) {
            if (!entry.documentTimestamp) continue
            val genTime = timestampGenTime(
                snapshot,
                contentsByRange.getValue(entry.range),
                entry,
                trustedTsaCertificates,
            ) ?: return false
            if (previousGenTime != null && genTime.before(previousGenTime)) return false
            previousGenTime = genTime
            for ((index, verified) in outcomes.withIndex()) {
                if (verified.revisionEnd >= entry.revisionEnd ||
                    verified.status != OfflineCmsStatus.VERIFIED ||
                    index in provenSignatures
                ) {
                    continue
                }
                val cert = verified.certificate ?: return false
                if (runCatching { cert.checkValidity(genTime) }.isFailure) return false
                provenSignatures += index
            }
        }
        return true
    }

    private fun verifyEntry(
        snapshot: ByteArray,
        contents: ByteArray,
        entry: NativePdfPriorSignature,
    ): VerifiedCmsEntry {
        val content = checkNotNull(NativePdfRevisionRange.extract(snapshot, entry.range.toIntArray()))
        return try {
            val der = ASN1InputStream(contents).use { it.readObject().encoded }
            try {
                val cms = CMSSignedData(CMSProcessableByteArray(content), der)
                val signer = cms.signerInfos.signers.single()
                val certificate = cms.certificates.getMatches(null).filter(signer.sid::match).single()
                val leaf = JcaX509CertificateConverter()
                    .setProvider(BundledBouncyCastle.provider)
                    .getCertificate(certificate)
                val status = if (acceptsSignedContentType(cms.signedContentTypeOID)) {
                    verifySigner(cms, signer, certificate, leaf, entry.subFilter)
                } else {
                    OfflineCmsStatus.UNSUPPORTED
                }
                VerifiedCmsEntry(
                    signature = OfflineDocumentSignature(
                        offlineDisplayText(certificate.subject.toString()),
                        entry.claimedTime?.let(::offlineDisplayText),
                        status == OfflineCmsStatus.VERIFIED,
                        entry.revisionEnd < snapshot.size,
                    ),
                    status = status,
                    certificate = leaf,
                    revisionEnd = entry.revisionEnd,
                )
            } finally {
                der.fill(0)
            }
        } finally {
            content.fill(0)
        }
    }

    @Suppress("ReturnCount")
    private fun timestampGenTime(
        pdf: ByteArray,
        contents: ByteArray,
        entry: NativePdfPriorSignature,
        trustedTsaCertificates: Set<X509Certificate>?,
    ): Date? {
        val content = checkNotNull(NativePdfRevisionRange.extract(pdf, entry.range.toIntArray()))
        return try {
            if (!NativePdfTimestampIntegrity.verify(contents, content)) return null
            val der = ASN1InputStream(contents).use { it.readObject().encoded }
            try {
                val token = TimeStampToken(CMSSignedData(der))
                val genTime = token.timeStampInfo.genTime
                if (trustedTsaCertificates != null &&
                    !isTrustedTsaCertificate(token, trustedTsaCertificates, genTime)
                ) {
                    return null
                }
                genTime
            } finally {
                der.fill(0)
            }
        } catch (_: Exception) {
            null
        } finally {
            content.fill(0)
        }
    }

    @Suppress("ReturnCount")
    private fun isTrustedTsaCertificate(
        token: TimeStampToken,
        trustedTsaCertificates: Set<X509Certificate>,
        genTime: Date,
    ): Boolean {
        val converter = JcaX509CertificateConverter().setProvider(BundledBouncyCastle.provider)
        val embedded = token.certificates.getMatches(null).map(converter::getCertificate)
        val signerHolder = token.certificates.getMatches(null).filter(token.sid::match).single()
        val tsaCert = converter.getCertificate(signerHolder)
        if (runCatching { tsaCert.checkValidity(genTime) }.isFailure) return false
        if (tsaCert in trustedTsaCertificates) return true
        val anchors = trustedTsaCertificates
            .filter { it.basicConstraints >= 0 }
            .map { TrustAnchor(it, null) }
            .toSet()
        if (anchors.isEmpty()) return false
        val selector = X509CertSelector().apply { certificate = tsaCert }
        val store = CertStore.getInstance(
            "Collection",
            CollectionCertStoreParameters(embedded + trustedTsaCertificates),
        )
        val params = PKIXBuilderParameters(anchors, selector).apply {
            isRevocationEnabled = false
            date = genTime
            addCertStore(store)
        }
        return runCatching {
            CertPathBuilder.getInstance("PKIX", BundledBouncyCastle.provider).build(params)
            true
        }.getOrDefault(false)
    }

    private fun verifySigner(
        cms: CMSSignedData,
        signer: SignerInformation,
        certificate: X509CertificateHolder,
        leaf: X509Certificate,
        subFilter: String?,
    ): OfflineCmsStatus = try {
        val signedData = SignedData.getInstance(cms.toASN1Structure().content)
        OfflineCmsAlgorithmPolicy.validateSignedData(signedData)
        if (subFilter == SUBFILTER_CADES_DETACHED && signer.toASN1Structure().unauthenticatedAttributes != null) {
            throw OfflineCmsUnsupportedProfileException()
        }
        val algorithm = checkNotNull(
            NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID),
        )
        require(algorithm.acceptsCertificate(leaf) && isValidSignerLeafCertificate(leaf))
        require(
            algorithm.ecAlgorithm() == null ||
                signer.toASN1Structure().digestEncryptionAlgorithm.parameters == null,
        )
        val verifier = JcaSimpleSignerInfoVerifierBuilder()
            .setProvider(BundledBouncyCastle.provider)
            .build(leaf.publicKey)
        require(signer.verify(verifier))
        validateAttributes(signer, certificate, subFilter)
        OfflineCmsStatus.VERIFIED
    } catch (_: OfflineCmsUnsupportedProfileException) {
        OfflineCmsStatus.UNSUPPORTED
    } catch (_: Exception) {
        OfflineCmsStatus.INVALID
    }

    private fun validateAttributes(
        signer: SignerInformation,
        certificate: X509CertificateHolder,
        subFilter: String?,
    ) {
        if (subFilter == SUBFILTER_CADES_DETACHED) {
            require(signer.signedAttributes != null) { "Missing signed attributes for ETSI.CAdES.detached" }
        }
        optionalAttribute(signer, CMSAttributes.contentType)?.let {
            val contentType = ASN1ObjectIdentifier.getInstance(it)
            if (contentType != CMSObjectIdentifiers.data) throw OfflineCmsUnsupportedProfileException()
        }
        optionalAttribute(signer, CMSAttributes.cmsAlgorithmProtect)?.let {
            val protection = CMSAlgorithmProtection.getInstance(it)
            if (protection.digestAlgorithm.algorithm.id != signer.digestAlgOID ||
                protection.signatureAlgorithm?.algorithm?.id != signer.encryptionAlgOID
            ) {
                throw OfflineCmsUnsupportedProfileException()
            }
        }
        // Validate each binding independently when v1 and v2 occur together (RFC 5035).
        val legacy = optionalAttribute(signer, PKCSObjectIdentifiers.id_aa_signingCertificate)?.also {
            OfflineCmsLegacyCertificatePolicy.validate(it, certificate)
        }
        val v2 = optionalAttribute(signer, PKCSObjectIdentifiers.id_aa_signingCertificateV2)?.also {
            OfflineCmsSigningCertificatePolicy.validate(it, certificate, setOf(signer.digestAlgOID))
        }
        if (subFilter == SUBFILTER_CADES_DETACHED) {
            require(legacy != null || v2 != null) { "Missing signing-certificate attribute" }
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
