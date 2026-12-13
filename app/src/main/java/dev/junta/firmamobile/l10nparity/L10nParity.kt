package dev.junta.firmamobile.l10nparity

enum class ResourceLocale(val directory: String) {
    ES("values"), EN("values-en"), CA("values-ca"), EU("values-eu"), GL("values-gl"),
}

enum class Issue {
    MISSING_LOCALE, EMPTY_BASE, XML, LIMIT, INVALID_RESOURCE, DUPLICATE_KEY,
    MISSING_KEY, EXTRA_KEY, MISSING_ITEM, EXTRA_ITEM, ESCAPING, CONTROLS,
    INVALID_FORMAT, FORMAT_MODE, PLACEHOLDERS, XLIFF, EXPANSION,
}

/** Code point count with each format specifier counted once. Not a measurement of rendered width. */
data class LengthChange(val spanish: Int, val localized: Int)

/** Key is type/name. Item is the plural quantity or zero-based array index. Documents are numbered from one. */
data class ParityFinding(
    val locale: ResourceLocale,
    val issue: Issue,
    val key: String? = null,
    val item: String? = null,
    val document: Int? = null,
    val expansion: LengthChange? = null,
)

data class ParityReport(val sourceKeys: Int, val findings: List<ParityFinding>) {
    val valid: Boolean get() = findings.all { it.issue == Issue.EXPANSION }
}

/**
 * Offline check of decoded Android values XML, grouped by directory in stable file order.
 * No file, URI or network access. Tracks string, plurals and string-array by Android identity,
 * not file name. Like the project's translation gate, requires identical quantity keys and
 * literal text (not resource aliases). Non-translatable Spanish entries need no translations.
 *
 * A malformed directory does not generate a cascade of fictitious missing entries.
 * Growth over 140% of the Spanish source is a review hint, not an overflow prediction.
 */
object L10nParity {
    fun inspect(documents: Map<ResourceLocale, List<String>>): ParityReport {
        val findings = mutableListOf<ParityFinding>()
        val base = DirectoryReader(ResourceLocale.ES, findings).load(documents[ResourceLocale.ES].orEmpty())
        if (base != null && base.isEmpty()) findings += ParityFinding(ResourceLocale.ES, Issue.EMPTY_BASE)
        if (!base.isNullOrEmpty()) {
            for (locale in ResourceLocale.entries.filterNot { it == ResourceLocale.ES }) {
                val target = DirectoryReader(locale, findings).load(documents[locale].orEmpty()) ?: continue
                Comparison(locale, findings).compare(base, target)
            }
        }
        return ParityReport(base.orEmpty().size, findings.toList())
    }
}

internal class Entry(val formatted: Boolean) {
    val items = linkedMapOf<String?, MessageShape?>()
}

private class Comparison(private val locale: ResourceLocale, private val findings: MutableList<ParityFinding>) {
    fun compare(base: Map<String, Entry>, target: Map<String, Entry>) {
        (base.keys - target.keys).forEach { findings += ParityFinding(locale, Issue.MISSING_KEY, it) }
        (target.keys - base.keys).forEach { findings += ParityFinding(locale, Issue.EXTRA_KEY, it) }
        for ((key, expected) in base) {
            val actual = target[key] ?: continue
            if (expected.formatted != actual.formatted) {
                findings += ParityFinding(locale, Issue.FORMAT_MODE, key)
            } else {
                compareItems(key, expected.items, actual.items)
            }
        }
    }

    private fun compareItems(key: String, base: Map<String?, MessageShape?>, target: Map<String?, MessageShape?>) {
        (base.keys - target.keys).forEach { findings += ParityFinding(locale, Issue.MISSING_ITEM, key, it) }
        (target.keys - base.keys).forEach { findings += ParityFinding(locale, Issue.EXTRA_ITEM, key, it) }
        for ((item, expected) in base) {
            val actual = target[item] ?: continue
            if (expected != null) compareValue(key, item, expected, actual)
        }
    }

    private fun compareValue(key: String, item: String?, source: MessageShape, actual: MessageShape) {
        if (source.arguments != actual.arguments) findings += ParityFinding(locale, Issue.PLACEHOLDERS, key, item)
        if (source.controls != actual.controls) findings += ParityFinding(locale, Issue.CONTROLS, key, item)
        if (source.groups != actual.groups) findings += ParityFinding(locale, Issue.XLIFF, key, item)
        if (actual.length * PERCENT > source.length * WARNING_PERCENT) {
            val change = LengthChange(source.length, actual.length)
            findings += ParityFinding(locale, Issue.EXPANSION, key, item, expansion = change)
        }
    }

    private companion object {
        const val PERCENT = 100
        const val WARNING_PERCENT = 140
    }
}
