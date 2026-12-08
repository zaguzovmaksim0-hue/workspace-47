package dev.junta.firmamobile.browser.download

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DataUrlDocumentPropertyTest {
    @Test
    fun encodedBytesAndReceiptRoundTrip() {
        val random = Random(0x47_C0DE)
        repeat(80) {
            val bytes = random.nextBytes(random.nextInt(1, 257))
            val base64 = Base64.getEncoder().encodeToString(bytes).replace("=", "%3D")
            val escaped = bytes.joinToString("") { "%" + it.toUByte().toString(16).padStart(2, '0') }
            for (url in listOf("data:application/pdf;base64,$base64", "DATA:application/pdf,$escaped#ignored")) {
                val out = ByteArrayOutputStream()
                val receipt = DataUrlDocument.write(url, out, bytes.size.toLong())
                assertEquals("application/pdf", receipt.mimeType)
                assertEquals(bytes.size.toLong(), receipt.receipt.bytes)
                assertArrayEquals(bytes, out.toByteArray())
                val expectedHash = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { it.toUByte().toString(16).padStart(2, '0') }
                assertEquals(expectedHash, receipt.receipt.sha256)
            }
        }
    }

    @Test
    fun malformedBase64AndEscapesCannotProduceAReceipt() {
        val random = Random(0x47_C0DF)
        repeat(64) {
            val valid = Base64.getEncoder().encodeToString(random.nextBytes(3 * random.nextInt(1, 24)))
            for (bad in listOf("!", "%GG", "%G", "%00", "%FF")) {
                val offset = random.nextInt(valid.length)
                val raw = valid.substring(0, offset) + bad + valid.substring(offset + 1)
                val out = ByteArrayOutputStream()
                assertThrows(IOException::class.java) {
                    DataUrlDocument.write("data:;base64,$raw", out, 256)
                }
                assertTrue(out.size() <= 256)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            DataUrlDocument.write("data:;base64,YQ==YQ==", ByteArrayOutputStream())
        }
        for (suffix in listOf("%", "%0")) {
            assertThrows(IOException::class.java) {
                DataUrlDocument.write("data:;base64,QUJD$suffix", ByteArrayOutputStream())
            }
        }
        val out = ByteArrayOutputStream()
        DataUrlDocument.write("data:,a%GG%0%", out, 16)
        assertArrayEquals("a%GG%0%".toByteArray(), out.toByteArray())
    }

    @Test
    fun configuredLimitNeverWritesExtraBytes() {
        val random = Random(0x47_C0E0)
        repeat(32) {
            val limit = random.nextInt(1, 512)
            for (size in limit - 1..limit + 1) {
                val out = ByteArrayOutputStream()
                val raw = "data:," + "a".repeat(size)
                if (size > limit) {
                    assertThrows(IOException::class.java) { DataUrlDocument.write(raw, out, limit.toLong()) }
                } else {
                    assertEquals(size.toLong(), DataUrlDocument.write(raw, out, limit.toLong()).receipt.bytes)
                    assertEquals(size, out.size())
                }
                assertTrue(out.size() <= limit)
            }
        }
    }

    @Test
    fun productionDataUrlCapWipesScratchEvenOnOverflow() {
        val cap = DocumentDownloadPlan.MAX_BYTES
        for (size in cap - 1..cap + 1) {
            val out = CountingOutput()
            val raw = "data:," + "a".repeat(size.toInt())
            if (size > cap) {
                assertThrows(IOException::class.java) { DataUrlDocument.write(raw, out) }
                assertEquals(0L, out.count)
                assertEquals(null, out.scratch)
            } else {
                assertEquals(size, DataUrlDocument.write(raw, out).receipt.bytes)
                assertEquals(size, out.count)
                assertTrue(out.scratch!!.all { it == 0.toByte() })
            }
            assertTrue(out.count <= cap)
        }
    }

    private class CountingOutput : OutputStream() {
        var count = 0L
        var scratch: ByteArray? = null
        override fun write(value: Int) { count++ }
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            scratch = bytes
            count += length
        }
    }
}
