package dev.junta.firmamobile.filesanitizer

import dev.junta.firmamobile.browser.download.DownloadFileName
import java.text.Normalizer
import java.util.Locale
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentNamePropertyTest {
    @Test
    fun realSpanishLettersSurviveLegacyAndUtf8HeadersInBothOrders() {
        val random = Random(24_6266)
        val words = listOf("Resolución", "año", "padrón", "emisión", "actuació", "bilingüe", "música", "día")
        repeat(512) { index ->
            val text = List(random.nextInt(1, 7)) { words.random(random) }.joinToString(" + ") + " $index.pdf"
            val misread = text.toByteArray().toString(Charsets.ISO_8859_1)
            val encoded = text.toByteArray().joinToString("") { "%%%02X".format(Locale.ROOT, it) }
            val params = listOf("filename=\"otro.pdf\"", "filename*=UTF-8'es'$encoded").shuffled(random)
            val legacy = "attachment; filename=\"$misread\""
            val modern = "inline; " + params.joinToString("; ")
            assertEquals(text, suggestDocumentName(legacy, "application/pdf"))
            assertEquals(text, suggestDocumentName(modern, "application/pdf"))
        }
    }

    @Test
    fun distinctInputsThatShareOneTruncatedPrefixRemainUniqueWithinTheSnapshot() {
        val random = Random(24_8187)
        val chunks = listOf("ñ", "ç", "a", "€", "📄", "í", "o\u0301", "長", "q\u0307")
        repeat(64) { batch ->
            val prefix = List(150) { chunks.random(random) }.joinToString("")
            val names = mutableSetOf<String>()
            repeat(16) { i ->
                val header = "inline; filename=\"$prefix $batch - $i.xsig\""
                val next = checkNotNull(suggestDocumentName(header, "application/xml", names))
                assertTrue(next.endsWith(".xsig"))
                assertTrue(next.toByteArray().size <= 180)
                assertEquals(next, next.toByteArray().decodeToString(throwOnInvalidSequence = true))
                assertTrue(Normalizer.isNormalized(next, Normalizer.Form.NFC))
                assertEquals(next, DownloadFileName.safe(next))
                assertFalse(next.endsWith("q.xsig"))
                assertTrue(names.add(next.lowercase(Locale.ROOT)))
            }
        }
    }
}
