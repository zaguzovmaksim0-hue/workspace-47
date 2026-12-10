package dev.junta.firmamobile.afirma.servlet

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSInteger
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSObject
import com.tom_roush.pdfbox.cos.COSObjectKey
import com.tom_roush.pdfbox.cos.COSStream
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
        val current = read(pdf, document, verifyCryptography = true, allowLegacySha1 = true)
        if (!earlierRevisionsMatch(pdf, document, current, allowLegacySha1 = true)) return null
        for ((index, entry) in current.withIndex()) {
            if (entry.revisionEnd == pdf.size) continue
            val revision = pdf.copyOf(entry.revisionEnd)
            try {
                PDDocument.load(revision, "", null, null, memory()).use { previous ->
                    val historical = read(
                        revision, previous, verifyCryptography = false, allowLegacySha1 = true,
                    )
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
            pdf, document, verifyCryptography = false, requireCompleteCoverage = false,
            allowUnsupported = true, allowLegacySha1 = true,
        )
        if (!earlierRevisionsMatch(
                pdf, document, entries, allowUnsupported = true, allowLegacySha1 = true,
            )
        ) {
            return null
        }
        for ((index, entry) in entries.withIndex()) {
            val revision = pdf.copyOf(entry.revisionEnd)
            try {
                PDDocument.load(revision, "", null, null, memory()).use { previous ->
                    val historical = read(
                        revision, previous, verifyCryptography = false,
                        allowUnsupported = true, allowLegacySha1 = true,
                    )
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
        pdf: ByteArray,
        document: PDDocument,
        expected: List<NativePdfPriorSignature>,
        allowUnsupported: Boolean = false,
        allowLegacySha1: Boolean = false,
    ): Boolean {
        val streamRanges = PdfVerifiedStreamRanges.extract(pdf, document)
        val footers = PdfFooterScanner.scan(pdf, streamRanges) ?: return false
        return footers.all { footerMatches(pdf, expected, allowUnsupported, allowLegacySha1, it) }
    }

    private fun footerMatches(
        pdf: ByteArray,
        expected: List<NativePdfPriorSignature>,
        allowUnsupported: Boolean,
        allowLegacySha1: Boolean,
        footer: PdfFooter,
    ): Boolean {
        require(footer.offset in 0 until footer.start.toLong())
        var end = footer.endExclusive
        var whitespace = 0
        while (end < pdf.size && PdfFooterScanner.isWhitespace(pdf[end]) &&
            whitespace < PdfFooterScanner.MAX_TRAILING_WHITESPACE
        ) {
            end++
            whitespace++
        }
        return end == pdf.size ||
            prefixMatches(pdf, end, footer.offset, expected, allowUnsupported, allowLegacySha1)
    }

    @Suppress("LongParameterList")
    private fun prefixMatches(
        pdf: ByteArray,
        end: Int,
        offset: Long,
        expected: List<NativePdfPriorSignature>,
        allowUnsupported: Boolean,
        allowLegacySha1: Boolean,
    ): Boolean {
        val prefix = pdf.copyOf(end)
        return try {
            PDDocument.load(prefix, "", null, null, memory()).use { revision ->
                require(revision.document.startXref == offset)
                val entries = read(
                    prefix, revision, verifyCryptography = false,
                    requireCompleteCoverage = false, allowUnsupported = allowUnsupported,
                    allowLegacySha1 = allowLegacySha1,
                )
                entries == expected.filter { it.revisionEnd <= end }
            }
        } finally { prefix.fill(0) }
    }

    // All callers are inside the public runCatching boundaries: a failed
    // structural requirement rejects the entire history, never a partial list.
    @Suppress("LongParameterList")
    private fun read(
        pdf: ByteArray, document: PDDocument, verifyCryptography: Boolean,
        requireCompleteCoverage: Boolean = true, allowUnsupported: Boolean = false,
        allowLegacySha1: Boolean = false,
    ): List<NativePdfPriorSignature> {
        requireDocumentBounds(pdf, document)
        val signatures = document.signatureDictionaries
        val fields = document.signatureFields
        require(signatures.size <= MAX_SIGNATURES && fields.size == signatures.size)
        val observed = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
        val entries = ArrayList<NativePdfPriorSignature>()
        val fieldNames = HashSet<String>()
        val reader = PdfHistoryEntryReader(pdf, verifyCryptography, allowUnsupported, allowLegacySha1, provider)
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

private class PdfFooter(val start: Int, val endExclusive: Int, val offset: Long)

private object PdfFooterScanner {
    const val MAX_REVISIONS = 16
    const val MAX_TRAILING_WHITESPACE = 32
    private const val MAX_GAP_BYTES = 4_096
    private const val MAX_OFFSET_DIGITS = 10
    private const val DECIMAL_BASE = 10
    private const val BYTE_MASK = 0xFF
    private const val DIGIT_ZERO = '0'.code
    private const val DIGIT_NINE = '9'.code
    private const val PERCENT = '%'.code
    private const val NUL = 0x00
    private const val HT = 0x09
    private const val LF = 0x0A
    private const val FF = 0x0C
    private const val CR = 0x0D
    private const val SPACE = 0x20
    private val STARTXREF = "startxref".toByteArray(Charsets.US_ASCII)
    private val EOF_MARKER = "%%EOF".toByteArray(Charsets.US_ASCII)
    private val PDF_WHITESPACE = setOf(NUL, HT, LF, FF, CR, SPACE)
    private val PDF_DELIMITERS = setOf(
        '('.code, ')'.code, '<'.code, '>'.code, '['.code, ']'.code, '{'.code, '}'.code, '/'.code, '%'.code,
    )

    fun scan(pdf: ByteArray, verifiedStreams: List<IntRange> = emptyList()): List<PdfFooter>? {
        val footers = ArrayList<PdfFooter>()
        var index = 0
        var invalid = false
        while (index in 0 until pdf.size && !invalid) {
            when {
                matchesAscii(pdf, index, STARTXREF) && (index == 0 || isSeparator(pdf[index - 1])) -> {
                    val footer = matchAt(pdf, index)
                    when {
                        footer == null -> index += STARTXREF.size
                        footers.size >= MAX_REVISIONS -> invalid = true
                        else -> {
                            footers.add(footer)
                            index = footer.endExclusive
                        }
                    }
                }
                isStandaloneEofMarker(pdf, index) && verifiedStreams.none { index in it } -> invalid = true
                else -> index++
            }
        }
        return if (!invalid && footers.isNotEmpty()) footers else null
    }

    fun isWhitespace(byte: Byte): Boolean = (byte.toInt() and BYTE_MASK) in PDF_WHITESPACE

    private fun isStandaloneEofMarker(pdf: ByteArray, index: Int): Boolean {
        if (!matchesAscii(pdf, index, EOF_MARKER)) return false
        val beforeOk = index == 0 || (pdf[index - 1].toInt() and BYTE_MASK).let { it == LF || it == CR }
        val afterPos = index + EOF_MARKER.size
        val afterOk = afterPos == pdf.size || isWhitespace(pdf[afterPos])
        return beforeOk && afterOk
    }

    private fun isSeparator(byte: Byte): Boolean {
        val value = byte.toInt() and BYTE_MASK
        return value in PDF_WHITESPACE || value in PDF_DELIMITERS
    }

    private fun matchAt(pdf: ByteArray, start: Int): PdfFooter? {
        val afterKeyword = start + STARTXREF.size
        val offsetStart = skipWhitespaceAndComments(pdf, afterKeyword)
        val parsed = if (offsetStart > afterKeyword) parseOffset(pdf, offsetStart) else null
        val eofStart = if (parsed != null) skipWhitespaceAndComments(pdf, parsed.second) else -1
        return if (parsed != null && eofStart >= 0 && matchesAscii(pdf, eofStart, EOF_MARKER)) {
            PdfFooter(start, eofStart + EOF_MARKER.size, parsed.first)
        } else {
            null
        }
    }

    private fun parseOffset(pdf: ByteArray, start: Int): Pair<Long, Int>? {
        var pos = start
        var digits = 0
        var value = 0L
        while (pos < pdf.size && digits <= MAX_OFFSET_DIGITS) {
            val b = pdf[pos].toInt() and BYTE_MASK
            if (b !in DIGIT_ZERO..DIGIT_NINE) break
            digits++
            value = value * DECIMAL_BASE + (b - DIGIT_ZERO)
            pos++
        }
        return if (digits in 1..MAX_OFFSET_DIGITS) value to pos else null
    }

    private fun skipWhitespaceAndComments(pdf: ByteArray, start: Int): Int {
        var pos = start
        val limit = minOf(pdf.size, start + MAX_GAP_BYTES)
        var done = false
        while (pos in 0 until limit && !done) {
            val b = pdf[pos].toInt() and BYTE_MASK
            when {
                isWhitespace(pdf[pos]) -> pos++
                b == PERCENT && !matchesAscii(pdf, pos, EOF_MARKER) ->
                    pos = skipCommentLine(pdf, pos + 1, limit)
                else -> done = true
            }
        }
        val hasMoreGap = pos in 0 until pdf.size && !done && (
            isWhitespace(pdf[pos]) ||
                ((pdf[pos].toInt() and BYTE_MASK) == PERCENT && !matchesAscii(pdf, pos, EOF_MARKER))
            )
        return if (pos < 0 || hasMoreGap) -1 else pos
    }

    private fun skipCommentLine(pdf: ByteArray, start: Int, limit: Int): Int {
        var pos = start
        while (pos < limit) {
            val c = pdf[pos].toInt() and BYTE_MASK
            if (c == LF || c == CR) return pos
            pos++
        }
        return if (pos < pdf.size) -1 else pos
    }

    fun matchesAscii(pdf: ByteArray, offset: Int, token: ByteArray): Boolean =
        offset >= 0 && offset + token.size <= pdf.size &&
            token.indices.all { pdf[offset + it] == token[it] }
}

private object PdfVerifiedStreamRanges {
    private const val MAX_DICT_HEADER_BYTES = 4_096
    private const val STREAM_COMPARE_BUFFER_BYTES = 4_096
    private const val BYTE_MASK = 0xFF
    private const val CLOSE_ANGLE = '>'.code
    private const val LF = 0x0A
    private const val CR = 0x0D
    private val OBJ_KW = "obj".toByteArray(Charsets.US_ASCII)
    private val STREAM_KW = "stream".toByteArray(Charsets.US_ASCII)
    private val ENDSTREAM_KW = "endstream".toByteArray(Charsets.US_ASCII)

    fun extract(pdf: ByteArray, document: PDDocument): List<IntRange> {
        val cosDoc = document.document
        val ranges = ArrayList<IntRange>()
        for (obj in cosDoc.objects) {
            val stream = obj.`object` as? COSStream ?: continue
            val length = stream.getLong(COSName.LENGTH)
            val offset = cosDoc.xrefTable[COSObjectKey(obj.objectNumber, obj.generationNumber)] ?: -1L
            if (length >= 0L && offset in 0L until pdf.size.toLong()) {
                verifiedRange(pdf, offset.toInt(), obj, stream, length)?.let { ranges.add(it) }
            }
        }
        return ranges
    }

    private fun verifiedRange(
        pdf: ByteArray,
        objOffset: Int,
        obj: COSObject,
        stream: COSStream,
        length: Long,
    ): IntRange? {
        val headerEnd = matchObjectHeader(pdf, objOffset, obj.objectNumber, obj.generationNumber)
        if (headerEnd < 0) return null
        val limit = minOf(pdf.size - STREAM_KW.size, headerEnd + MAX_DICT_HEADER_BYTES)
        var pos = headerEnd
        var matched: IntRange? = null
        while (pos <= limit && matched == null) {
            matched = candidateRange(pdf, pos, length, stream)
            pos++
        }
        return matched
    }

    private fun candidateRange(
        pdf: ByteArray, pos: Int, length: Long, stream: COSStream,
    ): IntRange? {
        if (!isStreamAfterDictEnd(pdf, pos)) return null
        val bodyStart = consumeStreamEol(pdf, pos + STREAM_KW.size)
        val bodyEndLong = bodyStart.toLong() + length
        val validBounds = bodyStart >= 0 && bodyEndLong in bodyStart.toLong()..pdf.size.toLong()
        val bodyEnd = if (validBounds) bodyEndLong.toInt() else -1
        val afterBody = if (bodyEnd >= 0) skipOptionalEol(pdf, bodyEnd) else -1
        return if (
            afterBody >= 0 &&
            PdfFooterScanner.matchesAscii(pdf, afterBody, ENDSTREAM_KW) &&
            rawPayloadMatches(stream, pdf, bodyStart, bodyEnd)
        ) {
            bodyStart until bodyEnd
        } else {
            null
        }
    }

    private fun matchObjectHeader(pdf: ByteArray, objOffset: Int, objNum: Long, genNum: Int): Int {
        var pos = objOffset
        while (pos < pdf.size && PdfFooterScanner.isWhitespace(pdf[pos])) pos++
        val objBytes = objNum.toString().toByteArray(Charsets.US_ASCII)
        val genBytes = genNum.toString().toByteArray(Charsets.US_ASCII)
        if (!PdfFooterScanner.matchesAscii(pdf, pos, objBytes)) return -1
        pos += objBytes.size
        val afterObjWs = skipRequiredWhitespace(pdf, pos)
        val afterGen = if (afterObjWs >= 0 && PdfFooterScanner.matchesAscii(pdf, afterObjWs, genBytes)) {
            skipRequiredWhitespace(pdf, afterObjWs + genBytes.size)
        } else {
            -1
        }
        return if (afterGen >= 0 && PdfFooterScanner.matchesAscii(pdf, afterGen, OBJ_KW)) {
            afterGen + OBJ_KW.size
        } else {
            -1
        }
    }

    private fun skipRequiredWhitespace(pdf: ByteArray, start: Int): Int {
        var pos = start
        while (pos < pdf.size && PdfFooterScanner.isWhitespace(pdf[pos])) pos++
        return if (pos > start) pos else -1
    }

    private fun isStreamAfterDictEnd(pdf: ByteArray, index: Int): Boolean {
        if (!PdfFooterScanner.matchesAscii(pdf, index, STREAM_KW)) return false
        var back = index - 1
        while (back >= 0 && PdfFooterScanner.isWhitespace(pdf[back])) back--
        return back >= 1 &&
            (pdf[back].toInt() and BYTE_MASK) == CLOSE_ANGLE &&
            (pdf[back - 1].toInt() and BYTE_MASK) == CLOSE_ANGLE
    }

    private fun consumeStreamEol(pdf: ByteArray, pos: Int): Int = when {
        pos < 0 || pos >= pdf.size -> -1
        (pdf[pos].toInt() and BYTE_MASK) == LF -> pos + 1
        pos + 1 < pdf.size && (pdf[pos].toInt() and BYTE_MASK) == CR &&
            (pdf[pos + 1].toInt() and BYTE_MASK) == LF -> pos + 2
        else -> -1
    }

    private fun skipOptionalEol(pdf: ByteArray, pos: Int): Int = when {
        pos < 0 || pos > pdf.size -> -1
        pos + 1 < pdf.size && (pdf[pos].toInt() and BYTE_MASK) == CR &&
            (pdf[pos + 1].toInt() and BYTE_MASK) == LF -> pos + 2
        pos < pdf.size && ((pdf[pos].toInt() and BYTE_MASK) == LF || (pdf[pos].toInt() and BYTE_MASK) == CR) ->
            pos + 1
        else -> pos
    }

    private fun rawPayloadMatches(stream: COSStream, pdf: ByteArray, bodyStart: Int, bodyEnd: Int): Boolean =
        runCatching {
            stream.createRawInputStream().use { input ->
                val buf = ByteArray(STREAM_COMPARE_BUFFER_BYTES)
                var pos = bodyStart
                var mismatch = false
                while (!mismatch) {
                    val read = input.read(buf)
                    if (read < 0) break
                    if (pos + read > bodyEnd || !sliceEquals(pdf, pos, buf, read)) {
                        mismatch = true
                    } else {
                        pos += read
                    }
                }
                !mismatch && pos == bodyEnd
            }
        }.getOrDefault(false)

    private fun sliceEquals(pdf: ByteArray, offset: Int, buf: ByteArray, length: Int): Boolean {
        for (i in 0 until length) {
            if (pdf[offset + i] != buf[i]) return false
        }
        return true
    }
}

private class PdfHistoryEntryReader(
    private val pdf: ByteArray,
    private val verifyCryptography: Boolean,
    private val allowUnsupported: Boolean,
    private val allowLegacySha1: Boolean,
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
                NativePdfSignerAlgorithms.fromOids(
                    signer.digestAlgOID,
                    signer.encryptionAlgOID,
                    allowSha1 = allowLegacySha1,
                ),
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
