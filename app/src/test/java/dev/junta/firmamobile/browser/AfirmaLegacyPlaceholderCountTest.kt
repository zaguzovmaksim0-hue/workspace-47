package dev.junta.firmamobile.browser

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AfirmaLegacyPlaceholderCountTest {
    private fun count(text: String, token: String) = with(AfirmaJavascriptShimLegacy) {
        text.countOccurrences(token)
    }

    @Test
    fun shortOverlappingAndBoundaryMatchesStillCount() {
        assertEquals(0, count("", "x"))
        assertEquals(0, count("x", "xx"))
        assertEquals(1, count("xx", "xx"))
        assertEquals(3, count("aaaa", "aa"))
        assertEquals(2, count("__AA__AA__", "__AA__"))
        assertEquals(2, count("xXx", "x"))
        assertThrows(IllegalArgumentException::class.java) { count("x", "") }
    }

    @Test
    fun referenceCounterKeepsEverySlidingWindowMatch() {
        val random = Random(741901)
        val alphabet = "_AaéXY\uD83D\uDCC4"
        fun sample(size: Int) = buildString { repeat(size) { append(alphabet.random(random)) } }

        repeat(1_024) {
            val token = sample(random.nextInt(1, 20))
            val text = sample(random.nextInt(65)) + token.repeat(random.nextInt(4)) + sample(random.nextInt(65))
            assertEquals(text.windowed(token.length).count { it == token }, count(text, token))
        }
    }
}
