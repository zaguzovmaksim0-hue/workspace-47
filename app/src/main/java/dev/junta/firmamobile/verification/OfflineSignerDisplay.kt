package dev.junta.firmamobile.verification

private const val MAX_DISPLAY_CHARACTERS = 256

private val nonPrintingTypes = setOf(
    Character.CONTROL.toInt(),
    Character.FORMAT.toInt(),
    Character.SURROGATE.toInt(),
)

/** Display only: a certificate name cannot add lines or direction overrides to the result card.
 * Preserve complete supplementary characters and the original 256 UTF-16 unit input budget.
 */
internal fun offlineDisplayText(value: String): String {
    val source = value.take(MAX_DISPLAY_CHARACTERS)
    return buildString(source.length) {
        var index = 0
        var pendingSpace = false
        while (index < source.length) {
            val point = source.codePointAt(index)
            if (Character.isSpaceChar(point) || Character.getType(point) in nonPrintingTypes) {
                pendingSpace = isNotEmpty()
            } else {
                if (pendingSpace) append(' ')
                appendCodePoint(point)
                pendingSpace = false
            }
            index += Character.charCount(point)
        }
    }
}
