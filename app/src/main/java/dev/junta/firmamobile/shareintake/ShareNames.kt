package dev.junta.firmamobile.shareintake

import dev.junta.firmamobile.browser.download.DownloadFileName
import dev.junta.firmamobile.filesanitizer.availableName
import java.text.Normalizer
import java.util.Locale

private const val MAX_NAME = 1024
private val nameCharacters = Regex("""[\p{L}\p{N}\p{M}\p{Zs}.,_()\[\]'-]+""")
private val signedParents = setOf("pdf", "xml")

/** A display label, not a destination. An eventual writer must allocate a fresh file itself. */
internal fun reviewedName(raw: String?, kind: ShareKind, taken: List<String>): String {
    checkIntake(raw == null || raw.length <= MAX_NAME, ShareIssue.UNSAFE_NAME)
    val name = Normalizer.normalize(raw ?: "documento", Normalizer.Form.NFKC).trim(' ')
    checkIntake(nameCharacters.matches(name), ShareIssue.UNSAFE_NAME)
    val pieces = name.split('.')
    checkIntake(pieces.none { it.isBlank() || it.trim() != it }, ShareIssue.UNSAFE_NAME)
    val explicit = pieces.size > 1
    val extension = if (explicit) pieces.last().lowercase(Locale.ROOT) else kind.extensions.first()
    checkIntake(extension in kind.extensions, ShareIssue.MIME_MISMATCH)
    val stem = if (explicit) name.substringBeforeLast('.') else name
    val suffixes = stem.split('.').drop(1)
    val safe = suffixes.all { part -> part.all(Char::isDigit) } ||
        kind == ShareKind.CMS && suffixes.singleOrNull()?.lowercase(Locale.ROOT) in signedParents
    checkIntake(safe && suffixes.none(DownloadFileName::dangerousSuffix), ShareIssue.UNSAFE_NAME)
    return availableName(stem, extension, taken) ?: throw IntakeException(ShareIssue.UNSAFE_NAME)
}
