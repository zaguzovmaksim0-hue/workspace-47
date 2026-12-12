package dev.junta.firmamobile.filesanitizer

import dev.junta.firmamobile.browser.download.ContentDispositionFileName
import dev.junta.firmamobile.browser.download.DownloadFileName
import dev.junta.firmamobile.browser.download.DownloadMimePolicy
import java.text.Normalizer
import java.util.Locale

private const val MAX_HEADER = 16_384
private const val MAX_SOURCE = 4_096
private const val GENERIC_STEM = "documento"
private val extensions = mapOf(
    "application/pdf" to listOf("pdf"),
    "application/xml" to listOf("xml", "xsig"),
    "text/xml" to listOf("xml", "xsig"),
    "application/pkcs7-signature" to listOf("csig", "p7s", "p7m"),
    "application/x-pkcs7-signature" to listOf("csig", "p7s", "p7m"),
    "application/pkcs7-mime" to listOf("p7m"),
    "application/zip" to listOf("zip"),
    "image/jpeg" to listOf("jpg", "jpeg"),
    "image/png" to listOf("png"),
    "text/plain" to listOf("txt"),
    "text/csv" to listOf("csv"),
)
private val knownSuffixes = extensions.values.flatten().toSet()
private val placeholders = setOf("bin", "dat", "tmp")
private val forbidden = Regex("""[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}\uFFFD/\\:*?"<>|]""")

/**
 * Suggest a single display name, never a path. Supply the final media type, not one inferred from
 * the filename. This does not inspect the bytes. Null means unsafe, ambiguous or outside policy.
 * [occupied] is a complete snapshot; the writer must still create exclusively and retry a race.
 */
internal fun suggestDocumentName(
    header: String?,
    mime: String?,
    occupied: Collection<String> = emptyList(),
): String? {
    val source = advisoryName(header) ?: return null
    val type = if (mime == null) DownloadMimePolicy.FALLBACK else DownloadMimePolicy.parse(mime)
    return type?.takeUnless(DownloadMimePolicy::isActive)?.let { media ->
        resolveName(source, media, occupied)
    }
}

// Compare the same spelling families used by the name guard. Do not turn an inconsistent
// chain into a trusted extension just because an intermediate download ended in ".tmp".
private fun resolveName(source: String, media: String, occupied: Collection<String>): String? {
    val parts = source.split('.')
    val tokens = parts.drop(1).map { Normalizer.normalize(it, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT) }
    val ending = tokens.takeLastWhile { it in knownSuffixes || it in placeholders }
    val suffixes = ending.filter { it in knownSuffixes }.distinct()
    if (suffixes.size > 1 || tokens.dropLast(ending.size).any { it in knownSuffixes }) return null
    val stem = parts.dropLast(ending.size).joinToString(".")
    return selectExtension(suffixes.firstOrNull().orEmpty(), media)?.let { availableName(stem, it, occupied) }
}

private fun selectExtension(suffix: String, mime: String): String? {
    val options = extensions[mime]
    return when {
        mime == DownloadMimePolicy.FALLBACK -> suffix.takeIf { it in knownSuffixes } ?: "bin"
        options == null -> null
        suffix in options -> suffix
        suffix in knownSuffixes -> null
        else -> options.first()
    }
}

// RFC 6266 §4.3: prefer filename*, treat the name as advisory. Do not unescape legacy '%'.
// Reject raw backslashes rather than allowing a quoted-pair to hide a path separator.
private fun advisoryName(header: String?): String? {
    if (header == null) return GENERIC_STEM
    val raw = when {
        header.length > MAX_HEADER || '\\' in header -> null
        header.trim(' ', '\t').lowercase(Locale.ROOT) in setOf("attachment", "inline") -> GENERIC_STEM
        else -> ContentDispositionFileName.parse(repairLegacySpanish(header))
    }
    return raw?.takeIf { it.length <= MAX_SOURCE }
        ?.let { Normalizer.normalize(it, Normalizer.Form.NFC) }
        ?.takeIf(::permittedName)
}

private fun permittedName(name: String): Boolean {
    val folded = Normalizer.normalize(name, Normalizer.Form.NFKC)
    val parts = folded.split('.')
    return !forbidden.containsMatchIn(folded) &&
        name.count { it == '.' } == parts.lastIndex &&
        parts.none { it.isBlank() || it.trimEnd() != it } &&
        parts.drop(1).none(DownloadFileName::dangerousSuffix)
}

// A single reversible Latin-1 decoding mistake, limited to adjacent letters in Iberian words.
// A declared charset, mixed spellings, replacement characters or an isolated pair are not evidence.
private const val ACCENTED = "áéíóúüñçàèòï"
private const val ASCII_END = 127
private const val LATIN1_END = 255

private fun repairLegacySpanish(header: String): String {
    if ('*' in header || 'Ã' !in header || header.any { it.code > LATIN1_END }) return header
    val bytes = header.toByteArray(Charsets.ISO_8859_1)
    val decoded = bytes.decodeToString()
    val credible = decoded.indices.all { index ->
        val char = decoded[index]
        char.code <= ASCII_END || char in ACCENTED &&
            (decoded.getOrNull(index - 1)?.isLetter() == true || decoded.getOrNull(index + 1)?.isLetter() == true)
    }
    return if (credible && bytes.contentEquals(decoded.toByteArray())) decoded else header
}
