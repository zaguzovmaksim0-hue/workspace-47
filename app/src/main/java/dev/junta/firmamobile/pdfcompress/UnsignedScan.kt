package dev.junta.firmamobile.pdfcompress

import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBuffer
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.IOException

private const val SCRATCH_BYTES = 28_000_000L
private const val MAX_OBJECTS = 8_000
private const val CHECK_INTERVAL = 64 * 1024
private const val MAX_NAME = 16
private const val HEX = 16
private const val ESCAPED_BYTES = 3
private const val SPACE = 32
private const val ASCII_END = 126
private val header = "%PDF-".toByteArray()
private val footer = "%%EOF".toByteArray()
private const val PDF_WHITE = "\u0000\t\n\u000C\r "
private val protectedNames = setOf("Sig", "SigFlags", "ByteRange", "DocTimeStamp", "DocMDP", "FieldMDP")
private val unsupported = setOf("ObjStm", "XRef", "XRefStm", "Encrypt")

internal class SignatureEvidenceException : IOException()

/**
 * Deliberately conservative: even an orphaned signature or a signature hidden by a later catalog is
 * reason not to rewrite. Check escaped PDF names before parsing. A coincidental marker in a stream
 * can cause refusal; it is never a claim that the input has a valid signature.
 */
internal fun ByteArray.requireSingleUnsignedRevision(checkActive: () -> Unit) {
    require(size > header.size && header.indices.all { this[it] == header[it] })
    var end = -1
    for (index in indices) {
        if (index % CHECK_INTERVAL == 0) checkActive()
        when (this[index].toInt()) {
            '/'.code -> checkPdfName(index + 1)
            '%'.code -> if (index <= size - footer.size && footer.indices.all { this[index + it] == footer[it] }) {
                require(end < 0)
                end = index + footer.size
            }
        }
    }
    require(end > 0 && (end until size).all { this[it].toInt().toChar() in PDF_WHITE })
}

private fun ByteArray.checkPdfName(start: Int) {
    if (start == size || this[start].toInt().toChar() !in "SBDFOXE#") return
    val name = StringBuilder()
    var offset = start
    while (offset < size && name.length <= MAX_NAME) {
        val c = this[offset].toInt()
        if (c <= SPACE || c > ASCII_END || c.toChar() in "()<>[]{}/%") break
        if (c == '#'.code && offset <= size - ESCAPED_BYTES) {
            val high = this[offset + 1].toInt().toChar().digitToIntOrNull(HEX)
            val low = this[offset + 2].toInt().toChar().digitToIntOrNull(HEX)
            if (high == null || low == null) return
            name.append((high * HEX + low).toChar())
            offset += ESCAPED_BYTES
        } else {
            name.append(c.toChar())
            offset++
        }
    }
    val value = name.toString()
    if (value in protectedNames) throw SignatureEvidenceException()
    require(value !in unsupported)
}

internal fun <T> readStrictPdf(bytes: ByteArray, block: (PDDocument) -> T): T =
    RandomAccessBuffer(bytes).use { source ->
        ScratchFile(MemoryUsageSetting.setupMainMemoryOnly(SCRATCH_BYTES)).use { memory ->
            val parser = PDFParser(source, memory)
            parser.isLenient = false
            parser.parse()
            parser.pdDocument.use {
                it.requireOrdinaryDocument()
                block(it)
            }
        }
    }

private fun PDDocument.requireOrdinaryDocument() {
    val cos = document
    require(!isEncrypted && !cos.isXRefStream)
    require(!cos.trailer.containsKey(COSName.PREV) && !cos.trailer.containsKey(COSName.XREF_STM))
    require(cos.xrefTable.size in 1..MAX_OBJECTS && cos.objects.size <= MAX_OBJECTS)
    val catalog = documentCatalog.cosObject
    require(!catalog.containsKey(COSName.ACRO_FORM) && !catalog.containsKey(COSName.PERMS))
    require(!catalog.containsKey(COSName.OPEN_ACTION) && !catalog.containsKey(COSName.NAMES))
    if (signatureDictionaries.isNotEmpty() || signatureFields.isNotEmpty()) throw SignatureEvidenceException()
    for (entry in cos.objects) {
        val dictionary = entry.`object` as? COSDictionary ?: continue
        if (dictionary.hasSignatureEvidence()) throw SignatureEvidenceException()
        require(!dictionary.containsKey(COSName.AA) && !dictionary.containsKey(COSName.JS))
    }
}

private fun COSDictionary.hasSignatureEvidence(): Boolean =
    containsKey(COSName.BYTERANGE) || containsKey(COSName.SIG_FLAGS) ||
        getNameAsString(COSName.TYPE) in protectedNames || getNameAsString(COSName.FT) == "Sig"
