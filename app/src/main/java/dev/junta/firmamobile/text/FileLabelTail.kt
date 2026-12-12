package dev.junta.firmamobile.text

/** Count only the characters the picker will show. A provider can place invisible
 * padding between the useful file number and the extension. Bound the allocation
 * by the label budget, not by the length of the metadata. */
internal inline fun visibleFileTail(value: String, maxUnits: Int, visible: (Int) -> Boolean): String {
    require(maxUnits > 0)
    val tail = StringBuilder(minOf(value.length, maxUnits))
    var offset = value.length
    while (offset > 0 && tail.length < maxUnits) {
        val point = value.codePointBefore(offset)
        val width = Character.charCount(point)
        offset -= width
        if (visible(point)) {
            if (tail.length + width > maxUnits) break
            tail.appendCodePoint(point)
        }
    }
    // StringBuilder.reverse keeps complete surrogate pairs together.
    return tail.reverse().toString()
}
