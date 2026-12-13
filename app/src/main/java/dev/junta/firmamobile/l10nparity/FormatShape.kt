package dev.junta.firmamobile.l10nparity

internal data class Placeholder(val index: Int, val conversion: String)

/**
 * Formatter argument contracts, not a formatting engine. Don't execute the format or allocate
 * for user-provided widths. Preserve conversion and multiplicity; ignore order/width/precision.
 * https://developer.android.com/reference/java/util/Formatter
 */
internal class FormatShape(private val text: String) {
    private var ordinary = 0
    private var previous = 0
    private val counts = mutableMapOf<Placeholder, Int>()
    val arguments: Map<Placeholder, Int> get() = counts
    var length = text.codePointCount(0, text.length)
        private set

    fun scan() {
        var offset = text.indexOf('%')
        var total = 0
        while (offset >= 0) {
            enforce(++total <= MAX_PER_MESSAGE, Issue.LIMIT)
            val token = TOKEN.matchAt(text, offset) ?: throw RejectedInput(Issue.INVALID_FORMAT)
            val groups = token.groupValues
            val conversion = groups[CONVERSION]
            validate(groups[FLAGS], groups[WIDTH], groups[PRECISION], conversion)
            val use = Placeholder(argument(groups[INDEX], groups[FLAGS], conversion), conversion)
            counts[use] = counts.getOrDefault(use, 0) + 1
            length -= token.value.length - 1
            offset = text.indexOf('%', token.range.last + 1)
        }
    }

    private fun argument(index: String, flags: String, conversion: String): Int {
        val requested = if (index.isEmpty()) null else number(index)
        enforce(requested == null || requested > 0, Issue.INVALID_FORMAT)
        // Neither %% nor %n consumes an argument or replaces the relative cursor.
        if (conversion == "%" || conversion == "n") return 0
        previous = when {
            '<' in flags -> previous
            requested != null -> requested
            else -> ++ordinary
        }
        enforce(previous > 0, Issue.INVALID_FORMAT)
        return previous
    }

    private fun validate(flags: String, width: String, precision: String, conversion: String) {
        val kind = conversion.first()
        if (width.isNotEmpty()) number(width)
        enforce(flags.toSet().size == flags.length, Issue.INVALID_FORMAT)
        enforce(flags.all { it in allowedFlags(kind) }, Issue.INVALID_FORMAT)
        enforce(width.isNotEmpty() || flags.none { it == '0' || it == '-' }, Issue.INVALID_FORMAT)
        enforce(!('+' in flags && ' ' in flags) && !('-' in flags && '0' in flags), Issue.INVALID_FORMAT)
        enforce(kind != 'n' || width.isEmpty(), Issue.INVALID_FORMAT)
        if (precision.isNotEmpty()) {
            number(precision)
            enforce(kind in "bBhHsSeEfgGaA", Issue.INVALID_FORMAT)
        }
    }

    private fun number(digits: String): Int = digits.toIntOrNull() ?: throw RejectedInput(Issue.INVALID_FORMAT)

    private fun allowedFlags(kind: Char): String = when (kind) {
        'n' -> ""
        '%' -> "-"
        's', 'S' -> "-<#"
        'd', 'g', 'G' -> "-<+ 0,("
        'f' -> "-<#+ 0,("
        'a', 'A' -> "-<#+ 0"
        'o', 'x', 'X', 'e', 'E' -> "-<#+ 0("
        else -> "-<"
    }

    private companion object {
        const val MAX_PER_MESSAGE = 256
        const val INDEX = 1
        const val FLAGS = 2
        const val WIDTH = 3
        const val PRECISION = 4
        const val CONVERSION = 5

        // Possessive digits/flags: never reconsider a run of zeroes as width on failure.
        val TOKEN = Regex(
            "%(?:([0-9]++)\\$)?([-#+ 0,(<]*+)([0-9]*+)(?:\\.([0-9]++))?" +
                "([tT][HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc]|[bBhHsScCdoxXeEfgGaA%n])",
        )
    }
}
