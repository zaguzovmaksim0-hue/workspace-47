package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.digitalsignature.PDSignature
import dev.junta.firmamobile.signing.BundledBouncyCastle
import dev.junta.firmamobile.signing.acceptsCertificate
import dev.junta.firmamobile.signing.ecAlgorithm
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import java.security.MessageDigest
import java.security.Provider
import java.util.Collections
import java.util.IdentityHashMap
import org.bouncycastle.cms.CMSProcessableByteArray
import org.bouncycastle.cms.CMSSignedData
import org.bouncycastle.cms.jcajce.JcaSimpleSignerInfoVerifierBuilder

/** Public verification facts only. Validity is cryptographic, not an attestation
 * of the prior signer's identity, legal status, timestamp or certificate trust. */
internal data class NativePdfPriorSignature(
    val field: String, val range: List<Int>, val contentsSha256: String,
    val certificateSha256: String?, val filter: String?, val subFilter: String?,
    val name: String?, val reason: String?, val location: String?, val contact: String?, val claimedTime: String?,
    val signatureType: String,
) {
    val revisionEnd: Int get() = range[2] + range[3]
    val supportedCms: Boolean get() = certificateSha256 != null
    val documentTimestamp: Boolean get() = signatureType == "DocTimeStamp" && subFilter == "ETSI.RFC3161"
}

/** Rejects unsupported document permissions, missing/hidden signature entries,
 * invalid old signatures and unsigned trailing revisions. Each old dictionary
 * is rebound to its own signed revision, not trusted solely from the newest xref. */
internal object NativePdfSignatureHistory {
    const val MAX_SIGNATURES = 8
    private val provider = BundledBouncyCastle.provider

    fun inspect(pdf: ByteArray, document: PDDocument): List<NativePdfPriorSignature>? = runCatching {
        val current = read(pdf, document, verifyCryptography = true)
        if (!earlierRevisionsMatch(pdf, current)) return null
        for ((index, entry) in current.withIndex()) {
            if (entry.revisionEnd == pdf.size) continue
            val revision = pdf.copyOf(entry.revisionEnd)
            try {
                PDDocument.load(revision, "", null, null, memory()).use { previous ->
                    val historical = read(revision, previous, verifyCryptography = false)
                    if (historical != current.take(index + 1)) return null
                }
            } finally { revision.fill(0) }
        }
        current
    }.getOrNull()

    /** Read-only verification retains structurally bounded unsupported signatures.
     * Each revision must still match its historical dictionary. The signing path
     * requires complete coverage and authenticates only its existing CMS profiles. */
    fun inspectForVerification(pdf: ByteArray, document: PDDocument): List<NativePdfPriorSignature>? = runCatching {
        val entries = read(
            pdf, document, verifyCryptography = false, requireCompleteCoverage = false, allowUnsupported = true,
        )
        if (!earlierRevisionsMatch(pdf, entries, allowUnsupported = true)) return null
        for ((index, entry) in entries.withIndex()) {
            val revision = pdf.copyOf(entry.revisionEnd)
            try {
                PDDocument.load(revision, "", null, null, memory()).use { previous ->
                    val historical = read(revision, previous, verifyCryptography = false, allowUnsupported = true)
                    if (historical != entries.take(index + 1)) return null
                }
            } finally { revision.fill(0) }
        }
        entries
    }.getOrNull()

    /** Even if the newest catalog hides every old field, earlier complete
     * revisions remain in the preserved file prefix. Reopen bounded historical
     * footers rather than treating an empty latest field list as unsigned. */
    private fun earlierRevisionsMatch(
        pdf: ByteArray, expected: List<NativePdfPriorSignature>, allowUnsupported: Boolean = false,
    ): Boolean {
        val text = String(pdf, Charsets.ISO_8859_1)
        val footers = FOOTER.findAll(text).take(17).toList()
        return footers.isNotEmpty() && footers.size <= 16 &&
            footers.all { footerMatches(pdf, expected, allowUnsupported, it) }
    }

    private fun footerMatches(
        pdf: ByteArray, expected: List<NativePdfPriorSignature>, allowUnsupported: Boolean, footer: MatchResult,
    ): Boolean {
        val offset = footer.groupValues[1].toLongOrNull() ?: return false
        require(offset in 0 until footer.range.first.toLong())
        var end = footer.range.last + 1
        var whitespace = 0
        while (end < pdf.size && pdf[end].toInt() in PDF_WHITESPACE && whitespace < 32) { end++; whitespace++ }
        return end == pdf.size || prefixMatches(pdf, end, offset, expected, allowUnsupported)
    }

    private fun prefixMatches(
        pdf: ByteArray, end: Int, offset: Long, expected: List<NativePdfPriorSignature>, allowUnsupported: Boolean,
    ): Boolean {
        val prefix = pdf.copyOf(end)
        return try {
            PDDocument.load(prefix, "", null, null, memory()).use { revision ->
                require(revision.document.startXref == offset)
                val entries = read(
                    prefix, revision, verifyCryptography = false,
                    requireCompleteCoverage = false, allowUnsupported = allowUnsupported,
                )
                entries == expected.filter { it.revisionEnd <= end }
            }
        } finally { prefix.fill(0) }
    }
    private val FOOTER = Regex("startxref[\\t\\r\\n ]{1,64}([0-9]{1,10})[\\t\\r\\n ]{1,64}%%EOF")
    private val PDF_WHITESPACE = setOf(0, 9, 10, 12, 13, 32)

    // All callers are inside the public runCatching boundaries: a failed
    // structural requirement rejects the entire history, never a partial list.
    private fun read(
        pdf: ByteArray, document: PDDocument, verifyCryptography: Boolean,
        requireCompleteCoverage: Boolean = true, allowUnsupported: Boolean = false,
    ): List<NativePdfPriorSignature> {
        requireDocumentBounds(pdf, document)
        val signatures = document.signatureDictionaries
        val fields = document.signatureFields
        require(signatures.size <= MAX_SIGNATURES && fields.size == signatures.size)
        val observed = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
        val entries = ArrayList<NativePdfPriorSignature>()
        val fieldNames = HashSet<String>()
        val reader = PdfHistoryEntryReader(pdf, verifyCryptography, allowUnsupported, provider)
        for (field in fields) {
            // Do not choose or fill an existing blank field.
            val signature = checkNotNull(field.signature)
            require(observed.add(signature.cosObject))
            require(!field.cosObject.containsKey(COSName.getPDFName("Lock")))
            require(!signature.cosObject.containsKey(COSName.getPDFName("Reference")))
            val fieldName = checkNotNull(field.fullyQualifiedName)
            require(fieldNames.add(fieldName) && fieldName.length <= 1024)
            entries.add(reader.read(signature, fieldName))
        }
        require(signatures.none { it.cosObject !in observed })
        requireNoHiddenSignatures(document, observed)
        entries.sortBy { it.revisionEnd }
        requireOrderedRevisions(entries)
        require(!requireCompleteCoverage || entries.isEmpty() || entries.last().revisionEnd == pdf.size)
        return entries
    }

    private fun requireDocumentBounds(pdf: ByteArray, document: PDDocument) {
        require(pdf.size in 5..NativeAfirmaLimits.PDF_OUTPUT_BYTES)
        require(!document.isEncrypted && document.numberOfPages in 1..2_000)
        require(document.document.objects.size <= 20_000)
        val catalog = document.documentCatalog.cosObject
        require(!catalog.containsKey(COSName.PERMS))
        val form = catalog.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary
        require(form?.containsKey(COSName.XFA) != true)
    }

    // A second, non-field signature dictionary must not remain unexamined.
    private fun requireNoHiddenSignatures(document: PDDocument, observed: Set<COSDictionary>) {
        for (obj in document.document.objects) {
            val dict = obj.`object` as? COSDictionary ?: continue
            val signatureLike = dict.getNameAsString(COSName.TYPE) in setOf("Sig", "DocTimeStamp") ||
                dict.containsKey(COSName.BYTERANGE)
            require(!signatureLike || dict in observed)
        }
    }

    private fun requireOrderedRevisions(entries: List<NativePdfPriorSignature>) {
        var previousEnd = 5
        for (entry in entries) {
            require(entry.range[1] >= previousEnd && entry.revisionEnd > previousEnd)
            previousEnd = entry.revisionEnd
        }
    }

    private fun memory() = MemoryUsageSetting.setupMainMemoryOnly(16L * 1024 * 1024)
}

private class PdfHistoryEntryReader(
    private val pdf: ByteArray,
    private val verifyCryptography: Boolean,
    private val allowUnsupported: Boolean,
    private val provider: Provider,
) {
    fun read(signature: PDSignature, fieldName: String): NativePdfPriorSignature {
        val type = signature.cosObject.getNameAsString(COSName.TYPE)
        val supported = type == "Sig" && signature.subFilter in setOf("ETSI.CAdES.detached", "adbe.pkcs7.detached")
        requireSupportedType(signature, type, supported)
        val range = range(signature)
        val field = PdfHistoryField(signature, fieldName, range, checkNotNull(type))
        val end = checkNotNull(NativePdfRevisionRange.revisionEnd(pdf, range))
        val content = checkNotNull(NativePdfRevisionRange.extract(pdf, range))
        var contents: ByteArray? = null
        return try {
            // PDFBox exposes backing bytes. Only an owned copy may be erased.
            contents = checkNotNull(signature.contents?.copyOf())
            require(contents.size in 1..MAX_CONTENTS_BYTES)
            val actualGap = signature.getContents(pdf)
            try { require(MessageDigest.isEqual(actualGap, contents)) }
            finally { actualGap.fill(0) }
            val entry = if (supported) {
                readCms(field, content, contents)
            } else {
                entry(field, contents, null)
            }
            if (supported) require(end == entry.revisionEnd)
            entry
        } finally { content.fill(0); contents?.fill(0) }
    }

    private fun requireSupportedType(signature: PDSignature, type: String?, supported: Boolean) {
        if (type == "DocTimeStamp") {
            require(signature.subFilter == "ETSI.RFC3161")
            require(signature.filter == PDSignature.FILTER_ADOBE_PPKLITE.name)
        }
        if (supported) {
            require(signature.filter == PDSignature.FILTER_ADOBE_PPKLITE.name)
        } else {
            require(allowUnsupported && type in setOf("Sig", "DocTimeStamp"))
            require(!signature.subFilter.isNullOrEmpty() && !signature.filter.isNullOrEmpty())
        }
    }

    private fun readCms(
        field: PdfHistoryField, content: ByteArray, contents: ByteArray,
    ): NativePdfPriorSignature {
        val length = checkNotNull(NativeCmsBounds.paddedRootLength(contents, MAX_CONTENTS_BYTES))
        val encoded = contents.copyOf(length)
        return try {
            val cms = CMSSignedData(encoded)
            require(cms.signedContent == null && cms.certificates.getMatches(null).size in 1..MAX_CERTIFICATES)
            val signed = CMSSignedData(CMSProcessableByteArray(content), encoded)
            val signer = checkNotNull(signed.signerInfos.signers.singleOrNull())
            val algorithm = checkNotNull(
                NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID),
            )
            val certificate = checkNotNull(
                signed.certificates.getMatches(null).filter(signer.sid::match).singleOrNull(),
            )
            if (verifyCryptography) {
                require(algorithm.acceptsCertificate(
                    JcaX509CertificateConverter().setProvider(provider).getCertificate(certificate),
                ))
                require(algorithm.ecAlgorithm() == null ||
                    signer.toASN1Structure().digestEncryptionAlgorithm.parameters == null)
                require(signer.verify(
                    JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(certificate),
                ))
            }
            entry(field, encoded, hash(certificate.encoded))
        } finally { encoded.fill(0) }
    }

    private fun entry(
        field: PdfHistoryField, contents: ByteArray, certificateSha256: String?,
    ): NativePdfPriorSignature {
        val signature = field.signature
        return NativePdfPriorSignature(
            field.name, field.range.toList(), hash(contents), certificateSha256, signature.filter, signature.subFilter,
            signature.name, signature.reason, signature.location, signature.contactInfo,
            signature.cosObject.getString(COSName.M), field.type,
        )
    }

    private class PdfHistoryField(
        val signature: PDSignature, val name: String, val range: IntArray, val type: String,
    )

    private fun range(signature: PDSignature): IntArray {
        val array = checkNotNull(signature.cosObject.getDictionaryObject(COSName.BYTERANGE) as? COSArray)
        require(array.size() == RANGE_SIZE)
        return IntArray(RANGE_SIZE) { index ->
            val value = checkNotNull((array.getObject(index) as? COSInteger)?.longValue())
            require(value in 0..Int.MAX_VALUE.toLong())
            value.toInt()
        }
    }

    private fun hash(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val MAX_CONTENTS_BYTES = 65_536
        const val MAX_CERTIFICATES = 10
        const val RANGE_SIZE = 4
    }
}
