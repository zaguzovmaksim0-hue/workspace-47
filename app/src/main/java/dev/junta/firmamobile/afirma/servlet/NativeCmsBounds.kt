package dev.junta.firmamobile.afirma.servlet

/** Non-recursive BER/DER envelope budget before constructing Bouncy Castle
 * objects. It does not interpret signature semantics; the CMS reader does. */
internal object NativeCmsBounds {
    private data class Frame(val end: Int, val indefinite: Boolean)

    private const val MAX_NODES = 12_000
    private const val MAX_DEPTH = 32
    private const val MAX_HIGH_TAG_BYTES = 5
    private const val MAX_LONG_LENGTH_BYTES = 4
    private const val BYTE_MASK = 255
    private const val TAG_NUMBER_MASK = 31
    private const val CONSTRUCTED_MASK = 32
    private const val INDEFINITE_LENGTH = 128
    private const val LENGTH_COUNT_MASK = 127
    private const val RADIX_BYTE = 256
    private const val MIN_ROOT_BYTES = 2
    private const val EOC_BYTES = 2

    fun accepts(bytes: ByteArray, maxBytes: Int): Boolean =
        paddedRootLength(bytes, maxBytes) == bytes.size

    /** Validates the first complete BER/DER root within depth/node budgets and
     * requires any trailing bytes (e.g. PDF /Contents padding) to be zero. */
    fun paddedRootLength(bytes: ByteArray, maxBytes: Int): Int? = runCatching {
        require(bytes.size in MIN_ROOT_BYTES..maxBytes)
        Scanner(bytes).scanPaddedRoot()
    }.getOrNull()

    private class Scanner(private val bytes: ByteArray) {
        private val stack = java.util.ArrayDeque<Frame>()
        private var position = 0
        private var nodes = 0

        fun scanPaddedRoot(): Int {
            parseElement(bytes.size)
            while (stack.isNotEmpty()) {
                stepFrame(stack.last())
            }
            require(position in MIN_ROOT_BYTES..bytes.size)
            for (i in position until bytes.size) {
                require(bytes[i] == 0.toByte())
            }
            return position
        }

        private fun stepFrame(frame: Frame) {
            when {
                !frame.indefinite && position == frame.end -> stack.removeLast()
                isEndOfContent(frame) -> {
                    position += EOC_BYTES
                    stack.removeLast()
                }
                else -> parseElement(frame.end)
            }
        }

        private fun isEndOfContent(frame: Frame): Boolean {
            if (!frame.indefinite || frame.end - position < EOC_BYTES) return false
            return bytes[position] == 0.toByte() && bytes[position + 1] == 0.toByte()
        }

        private fun parseElement(limit: Int) {
            require(position < limit && ++nodes <= MAX_NODES)
            val tag = bytes[position++].toInt() and BYTE_MASK
            require(tag != 0)
            if (tag and TAG_NUMBER_MASK == TAG_NUMBER_MASK) {
                skipHighTag(limit)
            }
            require(position < limit)
            val lengthTag = bytes[position++].toInt() and BYTE_MASK
            val constructed = tag and CONSTRUCTED_MASK != 0
            if (lengthTag == INDEFINITE_LENGTH) {
                require(constructed && stack.size < MAX_DEPTH)
                stack.addLast(Frame(limit, true))
            } else {
                parseDefiniteLength(limit, lengthTag, constructed)
            }
        }

        private fun skipHighTag(limit: Int) {
            var count = 0
            var part: Int
            var tagNumber = 0L
            do {
                require(position < limit && ++count <= MAX_HIGH_TAG_BYTES)
                part = bytes[position++].toInt() and BYTE_MASK
                val digit = part and LENGTH_COUNT_MASK
                require(count != 1 || digit != 0)
                tagNumber = tagNumber * INDEFINITE_LENGTH + digit
            } while (part and INDEFINITE_LENGTH != 0)
            require(tagNumber in TAG_NUMBER_MASK.toLong()..Int.MAX_VALUE.toLong())
        }

        private fun parseDefiniteLength(limit: Int, lengthTag: Int, constructed: Boolean) {
            var length = if (lengthTag < INDEFINITE_LENGTH) lengthTag.toLong() else 0L
            if (lengthTag > INDEFINITE_LENGTH) {
                val count = lengthTag and LENGTH_COUNT_MASK
                require(count in 1..MAX_LONG_LENGTH_BYTES && count <= limit - position)
                repeat(count) {
                    length = length * RADIX_BYTE + (bytes[position++].toInt() and BYTE_MASK)
                }
            }
            require(length <= limit - position)
            val end = position + length.toInt()
            if (constructed) {
                require(stack.size < MAX_DEPTH)
                stack.addLast(Frame(end, false))
            } else {
                position = end
            }
        }
    }
}
