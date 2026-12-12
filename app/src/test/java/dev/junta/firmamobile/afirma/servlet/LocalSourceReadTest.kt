package dev.junta.firmamobile.afirma.servlet

import java.io.ByteArrayInputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSourceReadTest {
    @Test fun shortTrailingUnknownEmptyOversizeAndThrowingSourcesCannotBecomeReviewedContent() = runBlocking {
        val bytes = "synthetic".encodeToByteArray()
        for (size in listOf(-1L, 0L, 3L, 128L, NativeAfirmaLimits.DOCUMENT_BYTES + 1L)) {
            val source = SyntheticDocumentSource(bytes, size)
            var consumed = false
            assertTrue(runCatching { source.readOnce { consumed = true } }.isFailure)
            assertFalse(consumed)
            assertEquals(if (size == 3L || size == 128L) 1 else 0, source.opens)
            assertTrue(source.buffer?.all { it == 0.toByte() } != false)
        }
        val broken = SyntheticDocumentSource(bytes, failClose = true)
        assertTrue(runCatching { broken.readOnce { } }.isFailure)
        assertTrue(broken.buffer!!.all { it == 0.toByte() })
    }

    @Test fun selectionConsumesOnceClearsInputAndDoesNotReinterpretTheFilenameAsAUrl() = runBlocking {
        val parsed = AfirmaServletInvocationParser.parseExternal(localRequest(true), documentRequests = true)
        val request = (parsed as AfirmaServletParseResult.Accepted).invocation
        request.use {
            val plan = checkNotNull(it.input)
            val xml = dev.junta.firmamobile.signing.facturae.SyntheticFacturae.invoice().encodeToByteArray()
            val source = SyntheticDocumentSource(xml)
            source.readOnce(plan::select).use { selected ->
                assertTrue(selected.payloadCopy().contentEquals(xml))
                assertTrue(selected.externalContext === it.externalContext)
                assertEquals("Firma.xsig", selected.output?.fileName)
                assertTrue(source.buffer!!.all { it == 0.toByte() })
                assertEquals(1, source.opens)
                val late = xml.copyOf()
                assertTrue(runCatching { plan.select(late) }.isFailure)
                assertTrue(late.all { it == 0.toByte() })
            }
        }
    }
}

internal class SyntheticDocumentSource(
    private val input: ByteArray,
    private val declared: Long = input.size.toLong(),
    private val failClose: Boolean = false,
) : AfirmaFileSource {
    var opens = 0
    var buffer: ByteArray? = null
    override fun size() = declared
    override fun open(): ByteArrayInputStream {
        opens++
        return object : ByteArrayInputStream(input) {
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                buffer = b
                return super.read(b, off, minOf(17, len))
            }

            override fun close() {
                super.close()
                if (failClose) throw IOException()
            }
        }
    }
}
