package dev.junta.firmamobile.browser.download

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class DataUrlDocumentTest {
    @Test
    fun parsesHeadersCaseInsensitivelyAndEnforcesHeaderBounds() {
        val out = ByteArrayOutputStream()
        val result = DataUrlDocument.write("DATA: Application/PDF ; charset=utf-8 ; BASE64,SGVsbG8=", out)
        assertEquals("application/pdf", result.mimeType)
        assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), out.toByteArray())
        assertEquals(HELLO_BYTES.toLong(), result.receipt.bytes)

        val noMimeOut = ByteArrayOutputStream()
        val noMime = DataUrlDocument.write("data:base64,abc", noMimeOut)
        assertNull(noMime.mimeType)
        assertArrayEquals("abc".toByteArray(Charsets.UTF_8), noMimeOut.toByteArray())

        val exactHeader = "data:" + "a".repeat(EXACT_HEADER_FILLER) + ",ok"
        val exactOut = ByteArrayOutputStream()
        DataUrlDocument.write(exactHeader, exactOut)
        assertArrayEquals("ok".toByteArray(Charsets.UTF_8), exactOut.toByteArray())

        val tooLongHeader = "data:" + "a".repeat(EXACT_HEADER_FILLER + 1) + ",ok"
        assertThrows(IllegalArgumentException::class.java) {
            DataUrlDocument.write(tooLongHeader, ByteArrayOutputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            DataUrlDocument.write("data:text/plain", ByteArrayOutputStream())
        }
        assertThrows(IllegalArgumentException::class.java) {
            DataUrlDocument.write("https://example.invalid/doc.pdf", ByteArrayOutputStream())
        }
    }

    @Test
    fun decodesPercentEscapesFragmentsUtf8AndLoneSurrogates() {
        val out = ByteArrayOutputStream()
        val url = "data:text/plain,A%20%2f%2F%ZZ%2%#ignored-fragment"
        val result = DataUrlDocument.write(url, out)
        assertEquals("text/plain", result.mimeType)
        assertArrayEquals("A //%ZZ%2%".toByteArray(Charsets.UTF_8), out.toByteArray())

        val nonAsciiHexOut = ByteArrayOutputStream()
        DataUrlDocument.write("data:,%\u0661\u0662", nonAsciiHexOut)
        assertArrayEquals("%\u0661\u0662".toByteArray(Charsets.UTF_8), nonAsciiHexOut.toByteArray())

        val unicodeOut = ByteArrayOutputStream()
        val sample = "espa\u00f1a \u20ac \uD83D\uDE00"
        DataUrlDocument.write("data:text/plain,$sample", unicodeOut)
        assertArrayEquals(sample.toByteArray(Charsets.UTF_8), unicodeOut.toByteArray())

        val surrogateOut = ByteArrayOutputStream()
        DataUrlDocument.write("data:,x\uD800y\uDC00z", surrogateOut)
        assertArrayEquals("x?y?z".toByteArray(Charsets.UTF_8), surrogateOut.toByteArray())
    }

    @Test
    fun decodesBase64WithWhitespacePercentEscapesAndRejectsMalformedTrailers() {
        val out = ByteArrayOutputStream()
        val padded = "data:application/octet-stream;base64, \t\n\r\u000c SGVs \n bG8%3D #frag"
        val result = DataUrlDocument.write(padded, out)
        assertEquals("application/octet-stream", result.mimeType)
        assertArrayEquals("Hello".toByteArray(Charsets.UTF_8), out.toByteArray())
        assertEquals(sha256Hex("Hello".toByteArray(Charsets.UTF_8)), result.receipt.sha256)

        assertThrows(IllegalArgumentException::class.java) {
            DataUrlDocument.write("data:;base64,SGVsbG8=AAAA", ByteArrayOutputStream())
        }
        assertThrows(IOException::class.java) {
            DataUrlDocument.write("data:;base64,SGVs*G8=", ByteArrayOutputStream())
        }
    }

    @Test
    fun enforcesExactSizeLimitsWithoutWritingOversizedPayloads() {
        assertThrows(IllegalArgumentException::class.java) {
            DataUrlDocument.write("data:,a", ByteArrayOutputStream(), limit = -1L)
        }

        val emptyOut = ByteArrayOutputStream()
        val emptyResult = DataUrlDocument.write("data:,", emptyOut, limit = 0L)
        assertEquals(0L, emptyResult.receipt.bytes)
        assertEquals(0, emptyOut.size())

        val overZeroOut = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            DataUrlDocument.write("data:;base64,QQ==", overZeroOut, limit = 0L)
        }
        assertEquals(0, overZeroOut.size())

        val paddedFitOut = ByteArrayOutputStream()
        val paddedFit = DataUrlDocument.write("data:;base64,  QQ==  \n\t ", paddedFitOut, limit = 1L)
        assertEquals(1L, paddedFit.receipt.bytes)
        assertArrayEquals(byteArrayOf('A'.code.toByte()), paddedFitOut.toByteArray())

        val overLimitOut = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            DataUrlDocument.write("data:,abcdef", overLimitOut, limit = HELLO_BYTES.toLong())
        }
        assertEquals(0, overLimitOut.size())
    }

    @Test
    fun honorsCancellationCallbackBeforeAndDuringLargePayload() {
        val immediateOut = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            DataUrlDocument.write("data:,hello", immediateOut, active = { false })
        }
        assertEquals(0, immediateOut.size())

        var checks = 0
        val largePayload = "data:text/plain," + "x".repeat(LARGE_PAYLOAD_CHARS)
        assertThrows(IOException::class.java) {
            DataUrlDocument.write(
                largePayload,
                ByteArrayOutputStream(),
                limit = LARGE_LIMIT_BYTES,
                active = { ++checks <= 1 },
            )
        }
    }

    @Test
    fun propertyBase64RoundTripPreservesBytesAndSha256() {
        val random = Random(SEED)
        val spaces = charArrayOf(' ', '\t', '\n', '\r', '\u000c')
        repeat(PROPERTY_ITERATIONS) {
            val payload = random.nextBytes(random.nextInt(0, MAX_BASE64_BYTES + 1))
            val encoded = Base64.getEncoder().encodeToString(payload)
            val withWhitespace = buildString {
                append("data:application/pdf;base64,")
                for (ch in encoded) {
                    if (random.nextInt(WHITESPACE_RATE) == 0) {
                        append(spaces[random.nextInt(spaces.size)])
                    }
                    append(ch)
                }
                if (random.nextBoolean()) append("#fragment")
            }
            val out = ByteArrayOutputStream()
            val result = DataUrlDocument.write(withWhitespace, out, limit = payload.size.toLong())
            assertEquals("application/pdf", result.mimeType)
            assertArrayEquals(payload, out.toByteArray())
            assertEquals(payload.size.toLong(), result.receipt.bytes)
            assertEquals(sha256Hex(payload), result.receipt.sha256)
        }
    }

    @Test
    fun propertyPercentEncodedRoundTripPreservesArbitraryBytes() {
        val random = Random(SEED)
        repeat(PROPERTY_ITERATIONS) {
            val payload = random.nextBytes(random.nextInt(0, MAX_PERCENT_BYTES + 1))
            val encoded = buildString {
                append("data:application/octet-stream,")
                for (b in payload) {
                    val value = b.toInt() and BYTE_MASK
                    val safeAscii = value in 'a'.code..'z'.code || value in 'A'.code..'Z'.code ||
                        value in '0'.code..'9'.code
                    if (safeAscii && random.nextBoolean()) {
                        append(value.toChar())
                    } else {
                        val pattern = if (random.nextBoolean()) "%%%02x" else "%%%02X"
                        append(pattern.format(value))
                    }
                }
                if (random.nextBoolean()) append("#tail")
            }
            val out = ByteArrayOutputStream()
            val result = DataUrlDocument.write(encoded, out, limit = payload.size.toLong())
            assertArrayEquals(payload, out.toByteArray())
            assertEquals(payload.size.toLong(), result.receipt.bytes)
            assertEquals(sha256Hex(payload), result.receipt.sha256)
        }
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        const val SEED = 13035
        const val PROPERTY_ITERATIONS = 150
        const val MAX_BASE64_BYTES = 192
        const val MAX_PERCENT_BYTES = 128
        const val WHITESPACE_RATE = 5
        const val HELLO_BYTES = 5
        const val EXACT_HEADER_FILLER = 1019
        const val LARGE_PAYLOAD_CHARS = 9000
        const val LARGE_LIMIT_BYTES = 16_384L
        const val BYTE_MASK = 0xff
    }
}
