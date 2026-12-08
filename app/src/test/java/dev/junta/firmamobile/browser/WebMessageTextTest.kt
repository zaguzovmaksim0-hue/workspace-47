package dev.junta.firmamobile.browser

import androidx.webkit.WebMessageCompat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class WebMessageTextTest {
    @Test
    fun arrayBuffersAreRejectedBeforeAccessingStringData() {
        val random = Random(20261207)
        repeat(64) {
            val bytes = random.nextBytes(it + 1)
            assertNull(WebMessageCompat(bytes).stringDataOrNull())
        }
    }

    @Test
    fun stringsArePreservedWithoutTransformation() {
        for (text in listOf("", "hello", "firma ñ", "{\"type\":\"test\"}")) {
            assertEquals(text, WebMessageCompat(text).stringDataOrNull())
        }
    }
}
