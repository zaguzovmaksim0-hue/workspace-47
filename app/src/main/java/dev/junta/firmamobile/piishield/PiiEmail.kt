package dev.junta.firmamobile.piishield

private const val MAX_LOCAL = 64
private const val MAX_ADDRESS = 254
private const val MAX_LABEL = 63
private const val EDGE_PUNCTUATION = "._%+-'"
private const val ACE = "XN--"

/**
 * Common unquoted mailboxes only. Bounds are UTF-16 units, not a claim of SMTP deliverability.
 * Include accented letters and marks. Reject malformed tokens rather than mask only a suffix.
 */
internal fun emailAt(text: CharSequence, at: Int): PiiFinding? {
    var from = at
    while (from > 0 && at - from <= MAX_LOCAL && text[from - 1].isLocalChar()) from--
    var to = at + 1
    while (to < text.length && to - from <= MAX_ADDRESS && text[to].isDomainChar()) to++
    val boundary = text.endsDomain(to)
    while (to > at + 1 && text[to - 1] == '.') to--
    val valid = boundary && text.getOrNull(from - 1) != '@' &&
        text.validMailbox(from, at) && text.validDomain(at + 1, to)
    return PiiFinding(PiiKind.EMAIL, from, to).takeIf { valid && to - from <= MAX_ADDRESS }
}

// Check the raw boundary before trimming: the scan may have hit MAX_ADDRESS inside a domain.
// Of the characters admitted by the domain scan, only periods also end sentences.
private fun CharSequence.endsDomain(index: Int): Boolean {
    val following = getOrNull(index) ?: return true
    return following != '@' && (following == '.' || !following.isDomainChar())
}

private fun Char.isLocalChar(): Boolean = isWordChar() || this in EDGE_PUNCTUATION
private fun Char.isDomainChar(): Boolean = isWordChar() || this == '-' || this == '.' || this == '_'
private fun Char.isWordChar(): Boolean =
    isLetterOrDigit() || category == CharCategory.NON_SPACING_MARK || category == CharCategory.COMBINING_SPACING_MARK

private fun CharSequence.validMailbox(start: Int, end: Int): Boolean =
    end - start in 1..MAX_LOCAL && this[start] != '.' && this[end - 1] != '.' &&
        (start + 1 until end).none { this[it] == '.' && this[it - 1] == '.' }

private fun CharSequence.validDomain(start: Int, end: Int): Boolean {
    var label = start
    for (cursor in start..end) {
        if (cursor == end || this[cursor] == '.') {
            if (!validLabel(label, cursor)) return false
            label = cursor + 1
        }
    }
    val last = lastLabel(start, end)
    return last > start && end - last >= 2 && (
        (last until end).all { this[it].isLetter() } ||
            end - last > ACE.length && ACE.indices.all { this[last + it] == ACE[it] }
        )
}

private fun CharSequence.validLabel(from: Int, to: Int): Boolean =
    to - from in 1..MAX_LABEL && this[from].isLetterOrDigit() && this[to - 1] != '-' &&
        (from until to).none { this[it] == '_' }

private fun CharSequence.lastLabel(start: Int, end: Int): Int {
    var index = end
    while (index > start && this[index - 1] != '.') index--
    return index
}
