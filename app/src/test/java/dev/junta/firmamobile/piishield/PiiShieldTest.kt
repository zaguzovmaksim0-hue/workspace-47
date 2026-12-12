package dev.junta.firmamobile.piishield

import java.io.IOException
import java.io.Reader
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiiShieldTest {
    @Test
    fun outgoingTextHasSafeOffsetsAndFullyMaskedPreviewWithoutLoggingContext() {
        val values = listOf("12.345.678-Z", "X-0000000-T", "69" + "0 00 00 00", "buzón+gestión@example.invalid")
        val prefix = "📨 Sólo gestor: "
        val text = prefix + values.joinToString(";\n") + "."
        val review = inspect(text)
        val kinds = listOf(PiiKind.DNI, PiiKind.NIE, PiiKind.PHONE, PiiKind.EMAIL)
        assertEquals(kinds, review.findings.map { it.kind })
        assertEquals(values, review.findings.map { text.substring(it.start, it.endExclusive) })
        assertEquals(prefix + values.joinToString(";\n") { "•".repeat(it.length) } + ".", review.maskedPreview)
        assertEquals(text.length, review.maskedPreview.length)
        assertFalse(review.toString().contains("gestor"))
        assertTrue(values.none { review.toString().contains(it) || review.findings.toString().contains(it) })
    }

    @Test
    fun plainTextIsNotAWarningAndCantLeakThroughToString() {
        val text = "🧾 Mañana llevo el expediente al registro"
        val review = inspect(text)
        assertTrue(review.findings.isEmpty())
        assertEquals(text, review.maskedPreview)
        assertFalse(review.toString().contains(text))
    }

    @Test
    fun splitAtAnyUtf16BoundaryIncludingAnEmojiMatchesTheStringScan() {
        val input = "🌏 \"niña+info@example.test\", Y\u00a00000000-Z; +34 612 00 00 00"
        val expected = inspect(input)
        assertEquals(3, expected.findings.size)
        for (size in 1..input.length) {
            val reader = TinyReader(input, size)
            val actual = PiiShield.inspect(reader) as PiiReview.Complete
            assertEquals(expected.findings, actual.findings)
            assertEquals(expected.maskedPreview, actual.maskedPreview)
            assertFalse(reader.closed)
        }
    }

    @Test
    fun exactInputLimitCompletesAndLongerInputNeverReleasesAPartialPreview() {
        val max = PiiShield.MAX_UNITS
        val exact = "a".repeat(max - 10) + " 12345678Z"
        assertEquals(1, inspect(exact).findings.size)
        assertEquals(1, (PiiShield.inspect(StringReader(exact)) as PiiReview.Complete).findings.size)
        assertEquals(PiiReview.TooLong, PiiShield.inspect(exact + "!"))
        val longer = TinyReader(exact + "a".repeat(256), 73)
        assertEquals(PiiReview.TooLong, PiiShield.inspect(longer))
        assertEquals(max + 1, longer.readCount)
    }

    @Test
    fun aFailedOrStalledReaderNeverReportsCleanOrLeaksText() {
        val broken = object : StringReader("buzón@example.invalid") {
            var first = true
            override fun read(buffer: CharArray, offset: Int, length: Int): Int {
                if (!first) throw IOException("private text")
                first = false
                return super.read(buffer, offset, length)
            }
        }
        assertEquals(PiiReview.Unreadable, PiiShield.inspect(broken))
        assertEquals(PiiReview.Unreadable, PiiShield.inspect(TinyReader("text", 0)))
    }

    @Test
    fun cancellationWorksDuringReadAndScan() {
        val reader = TinyReader("12345678Z ".repeat(300), 10)
        assertEquals(PiiReview.Cancelled, PiiShield.inspect(reader) { reader.readCount >= 10 })
        assertEquals(10, reader.readCount)
        var calls = 0
        val input = "normal ".repeat(5000)
        assertEquals(PiiReview.Cancelled, PiiShield.inspect(input) { ++calls > 4 })
        assertEquals(PiiReview.Cancelled, PiiShield.inspect("") { true })
    }

    @Test
    fun tooManyMatchesNeverReturnAPartiallyMaskedMessage() {
        val row = "12345678Z "
        val boundary = row.repeat(PiiShield.MAX_FINDINGS)
        assertEquals(PiiShield.MAX_FINDINGS, inspect(boundary).findings.size)
        assertEquals(PiiReview.TooManyFindings, PiiShield.inspect(boundary + row))
    }
}

internal fun inspect(text: String) = PiiShield.inspect(text) as PiiReview.Complete

private class TinyReader(input: String, private val chunkSize: Int) : Reader() {
    private val source = StringReader(input)
    var closed = false
        private set
    var readCount = 0
        private set

    override fun read(buffer: CharArray, offset: Int, length: Int): Int =
        source.read(buffer, offset, minOf(chunkSize, length)).also { if (it > 0) readCount += it }

    override fun close() {
        closed = true
        source.close()
    }
}
