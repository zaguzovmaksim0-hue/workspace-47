package dev.junta.firmamobile.docfiling

import java.text.Normalizer
import java.util.Locale

// Reserve suffix space up front: 10 date + 3 dividers + 48 agency + 10 ID + 96 title +
// 5 version + 5 extension = at most 177 UTF-8 bytes, even for the last duplicate.
private const val MAX_LABEL_CHARS = 512
private const val MAX_DIRECTORY_BYTES = 48
private const val MAX_TITLE_BYTES = 96
private val reserved = Regex("""CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]""")
private val forbidden = Regex("""[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}\uFFFD/\\:]""")
private val separators = Regex("""[^\p{L}\p{Nd}]+""")

internal fun archiveFolder(raw: String, truncate: Boolean = true): String {
    val label = slug(raw)
    val folder = label.limitUtf8(MAX_DIRECTORY_BYTES)
    require(truncate || folder == label)
    require(!reserved.matches(folder.uppercase(Locale.ROOT)))
    return folder
}

internal fun archiveTitle(raw: String): String = slug(raw).limitUtf8(MAX_TITLE_BYTES)

private fun slug(raw: String): String {
    require(raw.length in 1..MAX_LABEL_CHARS)
    val text = Normalizer.normalize(raw, Normalizer.Form.NFKC)
    require(!forbidden.containsMatchIn(text))
    val result = separators.replace(foldLatin(text), "-").trim('-')
    require(result.isNotEmpty())
    return result
}

// Remove Latin diacritics only. Blindly dropping all combining marks also changes letters like й.
private fun foldLatin(text: String): String {
    val decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
    var latin = false
    val clean = buildString {
        decomposed.codePoints().forEach { point ->
            val mark = Character.getType(point) == Character.NON_SPACING_MARK.toInt()
            if (!mark) latin = Character.UnicodeScript.of(point) == Character.UnicodeScript.LATIN
            if (!latin || !mark) appendCodePoint(point)
        }
    }
    return Normalizer.normalize(clean, Normalizer.Form.NFC)
}

private fun String.limitUtf8(limit: Int): String = buildString {
    val points = this@limitUtf8.codePoints().iterator()
    var remaining = limit
    while (points.hasNext()) {
        val point = points.nextInt()
        remaining -= String(Character.toChars(point)).toByteArray(Charsets.UTF_8).size
        if (remaining < 0) break
        appendCodePoint(point)
    }
}.trimEnd('-')
