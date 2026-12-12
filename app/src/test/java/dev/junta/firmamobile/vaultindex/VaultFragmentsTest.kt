package dev.junta.firmamobile.vaultindex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class VaultFragmentsTest {
    private val key = newVaultKey()

    @Test
    fun aCounterexampleRequiresLocalConfirmationNotAFalseExactHit() {
        val metadata = "padr adro dros"
        val split = VaultIndex.empty(key).add(key, metadata)
        val exact = split.index.add(key, "Padros")
        assertEquals(listOf(split.id, exact.id), exact.index.fragmentCandidates(key, "adros"))
        assertFalse(VaultIndex.matchesFragments(metadata, "adros"))
        assertTrue(VaultIndex.matchesFragments("Padros", "adros"))
        assertTrue(exact.index.findWords(key, "adr").isEmpty())
    }

    @Test
    fun shortTermsAreWholeWordsAndNoGramCrossesASeparator() {
        val added = VaultIndex.empty(key).add(key, "IVA A 42 resu-men")
        assertEquals(listOf(added.id), added.index.fragmentCandidates(key, "IVA a 42"))
        for (query in listOf("iv", "va", "4", "sum", "ume", "  ", "")) {
            assertTrue(added.index.fragmentCandidates(key, query).isEmpty())
            assertFalse(VaultIndex.matchesFragments("IVA A 42 resu-men", query))
        }
    }

    @Test
    fun supplementaryLettersCountOnceAndLocaleDoesNotAffectLookup() {
        val word = "𐐨𐐩𐐪"
        val added = VaultIndex.empty(key).add(key, "Á${word}b Îndîce")
        assertEquals(listOf(added.id), added.index.fragmentCandidates(key, "$word indi"))
        assertTrue(added.index.fragmentCandidates(key, word.take(4)).isEmpty())
        assertTrue(VaultIndex.matchesFragments("a${word}B ÍNDICE", "$word indi"))
    }

    @Test
    fun seededCandidatesPlusLocalConfirmationEqualIndependentPlaintextSearch() {
        val rng = Random(97613)
        var index = VaultIndex.empty(key)
        fun term() = buildString { repeat(3 + rng.nextInt(9)) { append('a' + rng.nextInt(5)) } }
        val corpus = List(64) {
            val words = List(4) { term() }
            val added = index.add(key, words.joinToString("-"))
            index = added.index
            added.id to words
        }.toMap()
        repeat(512) {
            val document = corpus.values.elementAt(rng.nextInt(corpus.size))
            val fragments = listOf(document.first().take(3), document.last().drop(1))
            val query = fragments.joinToString(" ")
            val expected = corpus.filterValues { words ->
                fragments.all { f -> words.any { if (f.length < 3) f == it else f in it } }
            }.keys.toList()
            val candidates = index.fragmentCandidates(key, query)
            val confirmed = candidates.filter { id ->
                VaultIndex.matchesFragments(corpus.getValue(id).joinToString(" "), query)
            }
            assertEquals(expected, confirmed)
            val wholeWords = listOf(document.first(), document.last())
            val exact = corpus.filterValues { it.containsAll(wholeWords) }.keys.toList()
            assertEquals(exact, index.findWords(key, wholeWords.joinToString(" ")))
        }
    }
}
