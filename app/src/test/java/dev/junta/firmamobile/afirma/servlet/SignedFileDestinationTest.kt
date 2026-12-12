package dev.junta.firmamobile.afirma.servlet

import dev.junta.firmamobile.signing.LocalSignature
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignedFileDestinationTest {
    @Test fun truncatedTrailingChangedOrFailedWritesDoNotCountAsSavedAndCopiesAreCleared() = runBlocking {
        for (mode in Mode.entries) {
            val target = Target(mode)
            val owned = ByteArray(2 * DEFAULT_BUFFER_SIZE + 1) { (it % 127 + 1).toByte() }
            LocalSignature(owned).use { signature ->
                val expected = if (mode == Mode.MATCH) AfirmaSaveOutcome.SAVED else AfirmaSaveOutcome.FAILED
                assertEquals(mode.name, expected, target.saveVerified(signature))
                assertTrue(owned.all { it > 0 })
                assertTrue(target.copies.isNotEmpty())
                assertTrue(target.copies.all { array -> array.all { it == 0.toByte() } })
            }
            assertTrue(owned.all { it == 0.toByte() })
        }
    }

    private enum class Mode { MATCH, SHORT, EXTRA, DIFFERENT, WRITE, CLOSE }

    private class Target(private val mode: Mode) : SignedFileDestination {
        val copies = mutableListOf<ByteArray>()
        private val storage = object : ByteArrayOutputStream() {
            override fun write(data: ByteArray, offset: Int, len: Int) {
                copies += data
                if (mode == Mode.WRITE) throw IOException()
                super.write(data, offset, len)
            }

            override fun close() {
                if (mode == Mode.CLOSE) throw IOException()
                super.close()
            }
        }

        override fun openOutput() = storage
        override fun openReadback(): ByteArrayInputStream {
            val bytes = storage.toByteArray()
            val readback = when (mode) {
                Mode.SHORT -> bytes.copyOf(bytes.lastIndex)
                Mode.EXTRA -> bytes + 1.toByte()
                Mode.DIFFERENT -> bytes.apply { this[lastIndex] = 0 }
                else -> bytes
            }
            return object : ByteArrayInputStream(readback) {
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    copies += b
                    return super.read(b, off, minOf(len, 4093))
                }
            }
        }
    }
}
