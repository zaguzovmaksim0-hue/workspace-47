package dev.junta.firmamobile.ui

import java.text.Normalizer
import java.util.Locale

/** A visible position is a hint, never a certificate identifier or a lookup key. */
internal data class SavedCertificateChoice(val name: String, val number: Int, val count: Int) {
    init {
        require(number in 1..count)
    }

    fun label(pattern: String): String =
        if (count == 1) name else String.format(Locale.ROOT, pattern, name, number, count)
}

/** Group only the labels that the person actually sees, in the current visible order. */
internal fun savedCertificateChoices(names: List<String>, pattern: String): List<SavedCertificateChoice> {
    val keys = names.map(::choiceKey)
    val counts = keys.groupingBy { it }.eachCount()
    val seen = mutableMapOf<String, Int>()
    val proposed = names.mapIndexed { index, name ->
        val key = keys[index]
        val number = seen.getOrDefault(key, 0) + 1
        seen[key] = number
        SavedCertificateChoice(name, number, counts.getValue(key))
    }
    // A real label could already be “Ana (1 de 2)”. If grouping would make two
    // actions identical, number the entire list in its current order instead.
    val distinct = proposed.mapTo(mutableSetOf()) { choiceKey(it.label(pattern)) }
    return if (distinct.size == names.size) proposed else names.mapIndexed { index, name ->
        SavedCertificateChoice(name, index + 1, names.size)
    }
}

private fun choiceKey(name: String): String =
    Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFC)
