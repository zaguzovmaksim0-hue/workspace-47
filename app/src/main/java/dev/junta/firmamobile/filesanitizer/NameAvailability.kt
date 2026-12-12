package dev.junta.firmamobile.filesanitizer

import dev.junta.firmamobile.browser.download.DownloadFileName
import java.text.BreakIterator
import java.text.Normalizer
import java.util.Locale

private const val MAX_BYTES = 180
private const val MAX_NAMES = 4_096
private const val MAX_EXISTING_LENGTH = 1_024
private const val MAX_SNAPSHOT_LENGTH = 1_048_576

/** Reserve the full suffix first; longer counters may force a shorter prefix on the next try. */
internal fun availableName(stem: String, extension: String, occupied: Collection<String>): String? {
    if (!fitsSnapshot(occupied)) return null
    val taken = occupied.mapTo(mutableSetOf(), ::nameKey)
    val prefixes = mutableMapOf<Int, String>()
    return (0..taken.size).asSequence().map { index ->
        val suffix = if (index == 0) ".$extension" else " ($index).$extension"
        val room = MAX_BYTES - suffix.length // Only ASCII extensions and counters.
        val prefix = prefixes.getOrPut(room) { fit(stem, room) }
        prefix + suffix
    }.firstOrNull { nameKey(it) !in taken }?.takeIf { DownloadFileName.safe(it) == it }
}

private fun fitsSnapshot(names: Collection<String>): Boolean =
    names.size <= MAX_NAMES && names.all { it.length <= MAX_EXISTING_LENGTH } &&
        names.sumOf { it.length } <= MAX_SNAPSHOT_LENGTH

private fun nameKey(name: String): String =
    Normalizer.normalize(name, Normalizer.Form.NFKC)
        .trimEnd { it.isWhitespace() || it == '.' }
        .uppercase(Locale.ROOT).lowercase(Locale.ROOT)

private fun fit(stem: String, room: Int): String {
    val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT)
    boundaries.setText(stem)
    var accepted = boundaries.first()
    var remaining = room
    var end = boundaries.next()
    while (end != BreakIterator.DONE) {
        remaining -= stem.substring(accepted, end).toByteArray().size
        if (remaining < 0) break
        accepted = end
        end = boundaries.next()
    }
    return stem.substring(0, accepted).trimEnd { it.isWhitespace() || it == '.' }
}
