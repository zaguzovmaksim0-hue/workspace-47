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
        val current = read(pdf, document, verifyCryptography = true) ?: return null
        if (!earlierRevisionsMatch(pdf, current)) return null
        for ((index, entry) in current.withIndex()) {
            if (entry.revisionEnd == pdf.size) continue
            val revision = pdf.copyOf(entry.revisionEnd)
            try {
                PDDocument.load(revision, "", null, null, memory()).use { previous ->
                    val historical = read(revision, previous, verifyCryptography = false) ?: return null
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
        val entries = read(pdf, document, verifyCryptography = false, requireCompleteCoverage = false, allowUnsupported = true) ?: return null
        if (!earlierRevisionsMatch(pdf, entries, allowUnsupported = true)) return null
        for ((index, entry) in entries.withIndex()) {
            val revision = pdf.copyOf(entry.revisionEnd)
            try {
                PDDocument.load(revision, "", null, null, memory()).use { previous ->
                    if (read(revision, previous, verifyCryptography = false, allowUnsupported = true) != entries.take(index + 1)) return null
                }
            } finally { revision.fill(0) }
        }
        entries
    }.getOrNull()

    /** Even if the newest catalog hides every old field, earlier complete
     * revisions remain in the preserved file prefix. Reopen bounded historical
     * footers rather than treating an empty latest field list as unsigned. */
    private fun earlierRevisionsMatch(pdf: ByteArray, expected: List<NativePdfPriorSignature>, allowUnsupported: Boolean = false): Boolean {
        val text = String(pdf, Charsets.ISO_8859_1)
        val footers = FOOTER.findAll(text).take(17).toList()
        if (footers.isEmpty() || footers.size > 16) return false
        for (footer in footers) {
            val offset = footer.groupValues[1].toLongOrNull() ?: return false
            if (offset !in 0 until footer.range.first.toLong()) return false
            var end = footer.range.last + 1
            var whitespace = 0
            while (end < pdf.size && pdf[end].toInt() in PDF_WHITESPACE && whitespace < 32) { end++; whitespace++ }
            if (end == pdf.size) continue
            val prefix = pdf.copyOf(end)
            try {
                PDDocument.load(prefix, "", null, null, memory()).use { revision ->
                    if (revision.document.startXref != offset) return false
                    val entries = read(prefix, revision, verifyCryptography = false, requireCompleteCoverage = false, allowUnsupported = allowUnsupported)
                        ?: return false
                    if (entries != expected.filter { it.revisionEnd <= end }) return false
                }
            } finally { prefix.fill(0) }
        }
        return true
    }
    private val FOOTER = Regex("startxref[\\t\\r\\n ]{1,64}([0-9]{1,10})[\\t\\r\\n ]{1,64}%%EOF")
    private val PDF_WHITESPACE = setOf(0, 9, 10, 12, 13, 32)

    private fun read(pdf: ByteArray, document: PDDocument, verifyCryptography: Boolean,
        requireCompleteCoverage: Boolean = true, allowUnsupported: Boolean = false): List<NativePdfPriorSignature>? {
        if (pdf.size !in 5..NativeAfirmaLimits.PDF_OUTPUT_BYTES) return null
        if (document.isEncrypted || document.numberOfPages !in 1..2_000 ||
            document.document.objects.size > 20_000) return null
        val catalog = document.documentCatalog.cosObject
        if (catalog.containsKey(COSName.PERMS)) return null
        val form = catalog.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary
        if (form?.containsKey(COSName.XFA) == true) return null
        val signatures = document.signatureDictionaries
        val fields = document.signatureFields
        if (signatures.size > MAX_SIGNATURES || fields.size != signatures.size) return null
        val observed = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
        val entries = ArrayList<NativePdfPriorSignature>()
        val fieldNames = HashSet<String>()
        for (field in fields) {
            val signature = field.signature ?: return null // Do not choose or fill an existing blank field.
            if (!observed.add(signature.cosObject) || field.cosObject.containsKey(COSName.getPDFName("Lock")) ||
                signature.cosObject.containsKey(COSName.getPDFName("Reference"))) return null
            val fieldName = field.fullyQualifiedName ?: return null
            if (!fieldNames.add(fieldName) || fieldName.length > 1024) return null
            val type = signature.cosObject.getNameAsString(COSName.TYPE)
            val supported = type == "Sig" && signature.subFilter in setOf("ETSI.CAdES.detached", "adbe.pkcs7.detached")
            if (type == "DocTimeStamp" && (signature.subFilter != "ETSI.RFC3161" ||
                    signature.filter != PDSignature.FILTER_ADOBE_PPKLITE.name)) return null
            if (supported && signature.filter != PDSignature.FILTER_ADOBE_PPKLITE.name) return null
            if (!supported && (!allowUnsupported || type !in setOf("Sig", "DocTimeStamp") ||
                    signature.subFilter.isNullOrEmpty() || signature.filter.isNullOrEmpty())) return null
            val range = range(signature) ?: return null
            val end = NativePdfRevisionRange.revisionEnd(pdf, range) ?: return null
            val content = NativePdfRevisionRange.extract(pdf, range) ?: return null
            var contents: ByteArray? = null
            var encoded: ByteArray? = null
            try {
                // PDFBox exposes the dictionary's backing bytes here. Only an
                // owned copy may be erased after cryptographic inspection.
                contents = signature.contents?.copyOf() ?: return null
                if (contents.size !in 1..65_536) return null
                val actualGap = signature.getContents(pdf)
                try { if (!MessageDigest.isEqual(actualGap, contents)) return null }
                finally { actualGap.fill(0) }
                if (!supported) {
                    entries.add(NativePdfPriorSignature(
                        fieldName, range.toList(), hash(contents), null, signature.filter, signature.subFilter,
                        signature.name, signature.reason, signature.location, signature.contactInfo,
                        signature.cosObject.getString(COSName.M), checkNotNull(type),
                    ))
                    continue
                }
                val length = NativeCmsBounds.paddedRootLength(contents, 65_536) ?: return null
                encoded = contents.copyOf(length)
                val cms = CMSSignedData(encoded)
                if (cms.signedContent != null || cms.certificates.getMatches(null).size !in 1..10) return null
                val signed = CMSSignedData(CMSProcessableByteArray(content), encoded)
                val signer = signed.signerInfos.signers.singleOrNull() ?: return null
                val algorithm = NativePdfSignerAlgorithms.fromOids(signer.digestAlgOID, signer.encryptionAlgOID)
                    ?: return null
                val certificate = signed.certificates.getMatches(null).filter(signer.sid::match).singleOrNull() ?: return null
                if (verifyCryptography) {
                    if (!algorithm.acceptsCertificate(
                            JcaX509CertificateConverter().setProvider(provider).getCertificate(certificate),
                        )) return null
                    if (algorithm.ecAlgorithm() != null &&
                        signer.toASN1Structure().digestEncryptionAlgorithm.parameters != null
                    ) return null
                    if (!signer.verify(
                            JcaSimpleSignerInfoVerifierBuilder().setProvider(provider).build(certificate),
                        )) return null
                }
                entries.add(NativePdfPriorSignature(
                    fieldName, range.toList(), hash(encoded), hash(certificate.encoded), signature.filter, signature.subFilter,
                    signature.name, signature.reason, signature.location, signature.contactInfo,
                    signature.cosObject.getString(COSName.M), checkNotNull(type),
                ))
                if (end != entries.last().revisionEnd) return null
            } finally { content.fill(0); contents?.fill(0); encoded?.fill(0) }
        }
        if (signatures.any { it.cosObject !in observed }) return null
        // A second, non-field signature dictionary must not remain unexamined.
        for (obj in document.document.objects) {
            val dict = obj.`object` as? COSDictionary ?: continue
            if ((dict.getNameAsString(COSName.TYPE) in setOf("Sig", "DocTimeStamp") || dict.containsKey(COSName.BYTERANGE)) &&
                dict !in observed) return null
        }
        entries.sortBy { it.revisionEnd }
        var previousEnd = 5
        for (entry in entries) {
            if (entry.range[1] < previousEnd || entry.revisionEnd <= previousEnd) return null
            previousEnd = entry.revisionEnd
        }
        if (requireCompleteCoverage && entries.isNotEmpty() && entries.last().revisionEnd != pdf.size) return null
        return entries
    }

    private fun range(signature: PDSignature): IntArray? {
        val array = signature.cosObject.getDictionaryObject(COSName.BYTERANGE) as? COSArray ?: return null
        if (array.size() != 4) return null
        return IntArray(4) { index ->
            val value = (array.getObject(index) as? COSInteger)?.longValue() ?: return null
            if (value !in 0..Int.MAX_VALUE.toLong()) return null
            value.toInt()
        }
    }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun memory() = MemoryUsageSetting.setupMainMemoryOnly(16L * 1024 * 1024)
}
