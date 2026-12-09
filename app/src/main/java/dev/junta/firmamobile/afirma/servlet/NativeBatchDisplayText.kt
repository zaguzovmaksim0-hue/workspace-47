package dev.junta.firmamobile.afirma.servlet

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

internal object NativeBatchDisplayText {
    /**
     * For consent only: expose a readable document name, not an address, token or content reference.
     * An empty label lets the UI supply its localized document number; never invent a filename.
     */
    fun documentLabel(raw: String, maxCodePoints: Int): String {
        val withoutQuery = raw.trim().substringBefore('?')
        // A plain numbered label is not a URI fragment. Keep it reserved for collision handling.
        val source = if (NUMBERED_LABEL.matches(withoutQuery)) withoutQuery else withoutQuery.substringBefore('#')
        val candidate = labelCandidate(source)
        val display = bounded(candidate, maxCodePoints)
        val suffix = documentSuffix(candidate)
        return if (display.endsWith("…") && suffix != null && maxCodePoints > suffix.length) {
            bounded(candidate.dropLast(suffix.length), maxCodePoints - suffix.length) + suffix
        } else {
            display
        }
    }

    /** Duplicate display names receive request-local numbers, never transport identifiers. */
    fun uniqueDocumentLabels(ids: List<String>, maxCodePoints: Int): List<String> {
        val labels = ids.map { documentLabel(it, maxCodePoints) }
        val counts = labels.groupingBy { it }.eachCount()
        val used = labels.toMutableSet()
        return labels.mapIndexed { index, label ->
            if (label.isEmpty() || counts.getValue(label) == 1) label
            else uniqueLabel(ids[index], index, ids.size, maxCodePoints, used)
        }
    }

    private fun uniqueLabel(raw: String, index: Int, batchSize: Int, maxCodePoints: Int,
        used: MutableSet<String>): String =
        generateSequence(index + 1) { it + batchSize }.map { number ->
            val suffix = " [#$number]"
            documentLabel(raw, maxCodePoints - suffix.length) + suffix
        }.first { used.add(it) }

    private fun labelCandidate(source: String): String = when {
        WINDOWS_PATH.containsMatchIn(source) -> fileLeaf(source)
        ADDRESS_SCHEME.containsMatchIn(source) || source.startsWith("//") -> addressLeaf(source)
        source.contains('\\') || (source.contains('/') && !CASE_NUMBER.matches(source)) -> fileLeaf(source)
        OPAQUE_ID.matches(source) -> ""
        else -> source
    }

    private fun addressLeaf(source: String): String {
        val uri = runCatching { URI(source.replace(" ", "%20")) }.getOrNull()?.takeIf {
            !it.isOpaque && it.scheme?.lowercase(Locale.ROOT) in DOCUMENT_SCHEMES
        } ?: return ""
        val leaf = uri.rawPath.orEmpty().substringAfterLast('/').substringBefore(';')
        val name = runCatching { URLDecoder.decode(leaf.replace("+", "%2B"), "UTF-8") }.getOrNull().orEmpty()
        return name.takeIf { value ->
            value.none { it in "/\\?#\uFFFD" } && documentSuffix(value) != null
        }.orEmpty()
    }

    private fun fileLeaf(path: String): String {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        return name.takeIf { documentSuffix(it) != null }.orEmpty()
    }

    private fun documentSuffix(name: String): String? {
        val dot = name.lastIndexOf('.')
        if (dot <= 0) return null
        val suffix = name.substring(dot)
        return suffix.takeIf { it.lowercase(Locale.ROOT) in DOCUMENT_SUFFIXES }
    }

    private val DOCUMENT_SCHEMES = setOf(null, "https", "http", "file", "content")
    private val DOCUMENT_SUFFIXES = setOf(".pdf", ".xml", ".xsig", ".csig", ".p7s", ".p7m", ".asice", ".asics",
        ".odt", ".ods", ".doc", ".docx", ".xls", ".xlsx", ".rtf", ".txt", ".csv", ".zip",
        ".jpg", ".jpeg", ".png", ".tif", ".tiff")
    private val ADDRESS_SCHEME = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:(?!\s)""")
    private val WINDOWS_PATH = Regex("""^[A-Za-z]:[/\\]""")
    private val CASE_NUMBER = Regex("""[^/\\?#]+ \d+/\d+""")
    private val NUMBERED_LABEL = Regex("""[^/\\?#:]+ \[#[0-9]+\]""")
    private val OPAQUE_ID = Regex(
        "(?i)(?:[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}|[a-f0-9]{32}|[a-f0-9]{40}|[a-f0-9]{64})",
    )

    // Display only; never replace wire IDs/statuses or signing inputs with this text.
    fun bounded(raw: String, maxCodePoints: Int): String {
        require(maxCodePoints in 1..512) { "maxCodePoints must be in 1..512" }
        val result = StringBuilder()
        var offset = 0
        var count = 0
        var pendingSpace = false

        while (offset < raw.length) {
            val decoded = Character.codePointAt(raw, offset)
            offset += Character.charCount(decoded)
            val codePoint = if (decoded in 0xD800..0xDFFF) 0xFFFD else decoded

            if (Character.getType(codePoint) == Character.FORMAT.toInt()) continue
            if (Character.isWhitespace(codePoint) ||
                Character.isSpaceChar(codePoint) ||
                Character.isISOControl(codePoint)
            ) {
                pendingSpace = result.isNotEmpty()
                continue
            }

            if (pendingSpace) {
                result.append(' ')
                count++
            }
            result.appendCodePoint(codePoint)
            count++
            pendingSpace = false

            if (count > maxCodePoints) {
                result.setLength(result.offsetByCodePoints(0, maxCodePoints - 1))
                result.append('\u2026')
                return result.toString()
            }
        }
        return result.toString()
    }
}
