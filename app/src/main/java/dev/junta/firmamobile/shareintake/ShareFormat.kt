package dev.junta.firmamobile.shareintake

import dev.junta.firmamobile.verification.OfflineCmsPrefix
import java.util.Locale

internal enum class ShareRoute { REVIEW_PDF, PREPARE_SCAN, VERIFY_SIGNATURE }

internal enum class ShareKind(val mime: String, val route: ShareRoute, val extensions: List<String>) {
    PDF("application/pdf", ShareRoute.REVIEW_PDF, listOf("pdf")),
    PNG("image/png", ShareRoute.PREPARE_SCAN, listOf("png")),
    JPEG("image/jpeg", ShareRoute.PREPARE_SCAN, listOf("jpg", "jpeg")),
    CMS("application/pkcs7-signature", ShareRoute.VERIFY_SIGNATURE, listOf("csig", "p7s", "p7m")),
}

private const val MIME_LENGTH = 127
private val cmsAliases = setOf("application/x-pkcs7-signature", "application/pkcs7-mime")
private val genericTypes = setOf("*/*", "application/octet-stream")

internal fun matchingFormats(sender: String?, provider: String?): List<ShareKind> {
    val claims = listOfNotNull(sender, provider).map { value ->
        checkIntake(value.length <= MIME_LENGTH && value.none(Char::isISOControl), ShareIssue.MIME_MISMATCH)
        value.trim(' ').lowercase(Locale.ROOT)
    }
    val formats = ShareKind.entries.filter { kind ->
        claims.all { mime ->
            mime == kind.mime || mime in genericTypes || mime == kind.mime.substringBefore('/') + "/*" ||
                kind == ShareKind.CMS && mime in cmsAliases
        }
    }
    checkIntake(formats.isNotEmpty(), ShareIssue.MIME_MISMATCH)
    return formats
}

private const val MIN_PDF = 32
private const val MIN_PNG = 57
private const val MIN_JPEG = 20
private const val MIN_CMS = 32
private const val LONG_FORM = 128
private const val OCTET_MASK = 255
private const val RADIX = 256L

private val pdfHeader = Regex("""^%PDF-(1\.[0-7]|2\.0)[\r\n]""")
private val pdfEnd = Regex("""startxref\s+([0-9]{1,10})\s+%%EOF\s*\z""")
private const val PNG_HEADER = "\u0089PNG\r\n\u001a\n\u0000\u0000\u0000\rIHDR"
private const val PNG_END = "\u0000\u0000\u0000\u0000IEND\u00aeB\u0060\u0082"
private val jpegHeader = Regex("""^\xFF\xD8\xFF[\xC0-\xCF\xDB\xDD\xE0-\xEF\xFE]""")
private const val JPEG_END = "\u00ff\u00d9"

/** Routing, not validation of signatures, page structure or image safety. Keep the real parser's own limits. */
internal fun sniffFormat(prefix: ByteArray, suffix: ByteArray, size: Int): ShareKind {
    val head = prefix.toString(Charsets.ISO_8859_1)
    val tail = suffix.toString(Charsets.ISO_8859_1)
    return when {
        size >= MIN_PDF && pdfHeader.containsMatchIn(head) && validPdfEnd(tail, size) -> ShareKind.PDF
        size >= MIN_PNG && head.startsWith(PNG_HEADER) && tail.endsWith(PNG_END) -> ShareKind.PNG
        size >= MIN_JPEG && jpegHeader.containsMatchIn(head) && tail.trimEnd().endsWith(JPEG_END) -> ShareKind.JPEG
        size >= MIN_CMS && OfflineCmsPrefix.isSignedData(prefix) && cmsSizeMatches(prefix, tail, size) -> ShareKind.CMS
        else -> throw IntakeException(ShareIssue.UNKNOWN_FORMAT)
    }
}

private fun validPdfEnd(tail: String, size: Int): Boolean {
    val offset = pdfEnd.find(tail)?.groupValues?.get(1)?.toLongOrNull() ?: return false
    return offset in 1L until size.toLong()
}

private fun cmsSizeMatches(prefix: ByteArray, tail: String, size: Int): Boolean {
    val length = prefix[1].toInt() and OCTET_MASK
    return when {
        length == LONG_FORM -> tail.endsWith("\u0000\u0000")
        length < LONG_FORM -> length + 2 == size
        else -> {
            val start = 2 + length - LONG_FORM // OfflineCmsPrefix checked the length-of-length bound.
            val bytes = (2 until start).fold(0L) { n, i -> n * RADIX + (prefix[i].toInt() and OCTET_MASK) }
            start + bytes == size.toLong()
        }
    }
}
