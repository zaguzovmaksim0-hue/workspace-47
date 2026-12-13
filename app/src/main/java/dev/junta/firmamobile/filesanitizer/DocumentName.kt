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
private val wrappableDocuments = setOf("pdf", "xml")
private val envelopes = setOf("csig", "p7s", "p7m", "xsig", "zip")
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
    if (tokens.dropLast(ending.size).any { it in knownSuffixes }) return null
    val stem = parts.dropLast(ending.size).joinToString(".")
    return documentExtension(ending, media)?.let { availableName(stem, it, occupied) }
}

// Only a direct document + envelope pair is meaningful. Check MIME against the outer file
// and reserve both suffixes together, even when truncating or adding a collision counter.
private fun documentExtension(ending: List<String>, media: String): String? {
    val suffixes = ending.filter { it in knownSuffixes }.distinct()
    return when {
        suffixes.size <= 1 -> selectExtension(suffixes.firstOrNull().orEmpty(), media)
        ending.size == 2 && ending.first() in wrappableDocuments && ending.last() in envelopes ->
            selectExtension(ending.last(), media)?.let { "${ending.first()}.$it" }
        else -> null
    }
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
    val raw = when {
        header == null -> GENERIC_STEM
        header.length > MAX_HEADER || '\\' in header -> null
        else -> ContentDispositionFileName.parse(repairLegacySpanish(header)) ?: metadataOnlyName(header)
    }
    return raw?.takeIf { it.length <= MAX_SOURCE }
        ?.let { Normalizer.normalize(it, Normalizer.Form.NFC) }
        ?.trimStart { it.category == CharCategory.SPACE_SEPARATOR }
        ?.takeIf(::permittedName)
}

// The shared parser returns null for both missing and invalid names. Seed both keys so that its
// duplicate check still rejects a broken or empty filename/filename* instead of silently replacing it.
private fun metadataOnlyName(header: String): String? {
    val kind = header.substringBefore(';').trim(' ', '\t').lowercase(Locale.ROOT)
    if (kind != "attachment" && kind != "inline") return null
    val parameters = header.substringAfter(';', "")
    return ContentDispositionFileName.parse("inline;filename=$GENERIC_STEM;filename*=UTF-8''$GENERIC_STEM;$parameters")
}

private fun permittedName(name: String): Boolean {
    val folded = Normalizer.normalize(name, Normalizer.Form.NFKC)
    val parts = folded.split('.')
    return !forbidden.containsMatchIn(folded) &&
        name.count { it == '.' } == parts.lastIndex &&
        parts.none { it.isBlank() || it.trimEnd() != it } &&
        parts.drop(1).none(DownloadFileName::dangerousSuffix)
}

// One reversible Latin-1 decoding mistake, limited to Iberian words and ordinal abbreviations.
// A declared charset, mixed spellings, replacement characters or an isolated pair are not evidence.
private const val ACCENTED = "áéíóúüñçàèòï"
private const val ASCII_END = 127
private const val LATIN1_END = 255

private fun repairLegacySpanish(header: String): String {
    val hasLegacyLead = 'Ã' in header || 'Â' in header
    if (!hasLegacyLead || '*' in header || header.any { it.code > LATIN1_END }) return header
    val bytes = header.toByteArray(Charsets.ISO_8859_1)
    val decoded = bytes.decodeToString()
    val credible = decoded.indices.all { isSpanishText(decoded, it) }
    return if (credible && bytes.contentEquals(decoded.toByteArray())) decoded else header
}

private fun isSpanishText(text: String, index: Int): Boolean {
    val char = text[index]
    val previous = text.getOrNull(index - 1)
    return when {
        char.code <= ASCII_END -> true
        char in "ºª" -> previous?.isLetterOrDigit() == true
        char.lowercaseChar() in ACCENTED ->
            previous?.isLetter() == true || text.getOrNull(index + 1)?.isLetter() == true
        else -> false
    }
}
