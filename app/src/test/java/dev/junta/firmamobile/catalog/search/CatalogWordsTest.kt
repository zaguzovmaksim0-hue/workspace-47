package dev.junta.firmamobile.catalog.search

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogWordsTest {
    @Test fun keyboardVariantsKeepWholeCodesAndFoldOnlyText() {
        assertEquals(
            listOf("sollicitud", "generica", "eivissa", "clave", "importass", "060", "pr004a"),
            CatalogWords.tokens("«Sol·licitud» GE\u0300NERICA, d’Eivissa… Cl@ve / Import@ss — 060, PR004A"),
        )
        assertEquals(listOf("a\uD801\uDC28z"), CatalogWords.tokens("A\uD801\uDC00Z"))
        assertEquals(listOf("obres", "publicas"), CatalogWords.tokens("obres\u202Fpu\u0301blicas"))
    }

    @Test fun conservativeStemsCoverTheFiveLanguages() {
        val examples = mapOf(
            "cotizaciones" to "cotización", "cotitzacions" to "cotització",
            "agiriak" to "agiria", "solicitudes" to "solicitude", "benefits" to "benefit",
        )
        for ((plural, singular) in examples) {
            assertEquals(CatalogWords.stem(CatalogWords.tokens(singular).single()), CatalogWords.stem(plural))
        }
    }

    @Test fun noFuzzyNumbersShortCodesAmbiguousResultsOrMultipleCorrections() {
        val dictionary = CatalogLexicon(setOf("303", "060", "pr004a", "clave", "dgt", "sede", "labora", "labore", "trabajo"))
        for (candidate in listOf("300", "60", "PR004B", "06o", "clvae", "dct", "sdee", "laboro")) {
            assertNull(candidate, dictionary.resolve(listOf(candidate.lowercase()), true))
        }
        assertNull(dictionary.resolve(listOf("trabjao", "laboer"), true))
        assertEquals(setOf("trabajo"), dictionary.resolve(listOf("trabjao"), true))
    }

    @Test fun seededBandedDistancesMatchFullMatrixIncludingRowReuse() {
        val rng = Random(723_303)
        repeat(1024) {
            val input = List(rng.nextInt(1, 29)) { "abcdef"[rng.nextInt(6)] }.joinToString("")
            for (limit in 1..2) {
                val matcher = CatalogEditDistance(input, limit)
                repeat(8) {
                    val candidate = StringBuilder(input)
                    repeat(rng.nextInt(0, 5)) {
                        val at = rng.nextInt(candidate.length + 1)
                        when {
                            at == candidate.length -> candidate.append('a')
                            rng.nextBoolean() -> candidate.deleteCharAt(at)
                            rng.nextBoolean() -> candidate.insert(at, 'f')
                            at + 1 < candidate.length -> {
                                val left = candidate[at]
                                candidate[at] = candidate[at + 1]
                                candidate[at + 1] = left
                            }
                            else -> candidate[at] = 'b'
                        }
                    }
                    val word = candidate.toString()
                    assertEquals("$input / $word / $limit", reference(input, word).coerceAtMost(limit + 1), matcher.to(word))
                }
            }
        }
    }

    private fun reference(a: String, b: String): Int {
        val matrix = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> i + j } }
        for (i in 1..a.length) for (j in 1..b.length) {
            matrix[i][j] = minOf(
                matrix[i - 1][j] + 1, matrix[i][j - 1] + 1,
                matrix[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1,
            )
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                matrix[i][j] = minOf(matrix[i][j], matrix[i - 2][j - 2] + 1)
            }
        }
        return matrix.last().last()
    }
}
