package dev.junta.firmamobile.vaultindex

import java.text.Normalizer
import java.util.Locale

/** Both paths use the same accent folding, word boundaries and Unicode code-point trigrams. */
internal object VaultTerms {
    const val METADATA_LIMIT = 512
    const val QUERY_LIMIT = 128
    private const val GRAM_SIZE = 3

    fun index(tags: VaultTags, text: String): Set<VaultTag> {
        val words = words(text, METADATA_LIMIT)
        require(words.isNotEmpty())
        return buildSet {
            for (word in words) {
                add(tags.word(word))
                addGrams(tags, word)
            }
        }
    }

    fun exact(tags: VaultTags, text: String): Set<VaultTag> =
        words(text, QUERY_LIMIT).mapTo(mutableSetOf(), tags::word)

    fun fragments(tags: VaultTags, text: String): Set<VaultTag> = buildSet {
        for (word in words(text, QUERY_LIMIT)) {
            if (word.codePointCount(0, word.length) < GRAM_SIZE) add(tags.word(word))
            else addGrams(tags, word)
        }
    }

    fun confirms(metadata: String, query: String): Boolean {
        val terms = words(query, QUERY_LIMIT)
        val source = words(metadata, METADATA_LIMIT)
        return terms.isNotEmpty() && terms.all { term ->
            if (term.codePointCount(0, term.length) < GRAM_SIZE) term in source
            else source.any { term in it }
        }
    }

    private fun MutableSet<VaultTag>.addGrams(tags: VaultTags, word: String) {
        var start = 0
        repeat((word.codePointCount(0, word.length) - GRAM_SIZE + 1).coerceAtLeast(0)) {
            val end = word.offsetByCodePoints(start, GRAM_SIZE)
            add(tags.gram(word.substring(start, end)))
            start = word.offsetByCodePoints(start, 1)
        }
    }

    private fun words(text: String, limit: Int): Set<String> {
        require(text.length <= limit)
        val folded = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        val current = StringBuilder()
        val words = mutableSetOf<String>()
        fun endWord() {
            if (current.isNotEmpty()) {
                words += current.toString()
                current.clear()
            }
        }
        var offset = 0
        while (offset < folded.length) {
            val point = folded.codePointAt(offset)
            val type = Character.getType(point)
            require(type != Character.SURROGATE.toInt())
            when {
                Character.isLetterOrDigit(point) -> current.appendCodePoint(point)
                type != Character.NON_SPACING_MARK.toInt() -> endWord()
            }
            offset += Character.charCount(point)
        }
        endWord()
        require(words.sumOf { it.length } <= limit)
        return words
    }
}
