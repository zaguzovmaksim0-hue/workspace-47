package dev.junta.firmamobile.docintel

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBuffer
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.IOException
import java.io.InputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

internal object OfficialPdfReader {
    private val worker = Dispatchers.IO.limitedParallelism(1)

    /**
     * Read local input only. [sink] borrows an ephemeral page on the worker thread. Never retain
     * the page or publish partial findings: commit structured results only after a complete read.
     * Cancellation is cooperative for PDFBox and providers that ignore thread interruption.
     */
    suspend fun inspect(
        source: OfficialPdfSource,
        sink: (Int, CharSequence) -> Unit = { _, _ -> },
    ): PdfRead = withTimeoutOrNull(PdfLimits.TIME_MS) {
        val budget = PdfReadBudget(currentCoroutineContext())
        runInterruptible(worker) { read(source, budget, sink) }
    } ?: PdfRead.Refusal.TIMEOUT

    private fun read(
        source: OfficialPdfSource,
        budget: PdfReadBudget,
        sink: (Int, CharSequence) -> Unit,
    ): PdfRead {
        var bytes: ByteArray? = null
        return try {
            budget.checkpoint()
            source.open().use { bytes = boundedBytes(it, budget) }
            inspectBytes(checkNotNull(bytes), budget, sink).also { budget.checkpoint() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (stop: PdfReadStop) {
            stop.reason
        } catch (_: IOException) {
            PdfRead.Refusal.READ_FAILED
        } catch (_: RuntimeException) {
            // Providers may fail with e.g. a revoked grant. Never expose the provider's message.
            PdfRead.Refusal.READ_FAILED
        } finally {
            bytes?.fill(0)
        }
    }

    private fun inspectBytes(
        bytes: ByteArray,
        budget: PdfReadBudget,
        sink: (Int, CharSequence) -> Unit,
    ): PdfRead = try {
        if (!hasHeader(bytes)) {
            PdfRead.Refusal.UNSUPPORTED
        } else {
            parse(bytes, budget, sink)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (stop: PdfReadStop) {
        throw stop
    } catch (_: InvalidPasswordException) {
        PdfRead.Refusal.ENCRYPTED
    } catch (_: IOException) {
        PdfRead.Refusal.UNSUPPORTED
    } catch (_: RuntimeException) {
        // PDFBox can reject unsupported encodings with an unchecked exception.
        PdfRead.Refusal.UNSUPPORTED
    }

    private fun parse(
        bytes: ByteArray,
        budget: PdfReadBudget,
        sink: (Int, CharSequence) -> Unit,
    ): PdfRead {
        val memory = MemoryUsageSetting.setupMainMemoryOnly(PdfLimits.SCRATCH)
        return ScratchFile(memory).use { scratch ->
            CheckedPdfInput(bytes, budget).use { input ->
                val parser = PDFParser(input, scratch)
                parser.parse()
                parser.pdDocument.use { inspectPages(it, budget, sink) }
            }
        }
    }

    private fun inspectPages(
        document: PDDocument,
        budget: PdfReadBudget,
        sink: (Int, CharSequence) -> Unit,
    ): PdfRead {
        budget.checkpoint()
        if (document.isEncrypted) return PdfRead.Refusal.ENCRYPTED
        val pages = document.numberOfPages
        if (pages !in 1..PdfLimits.PAGES) throw PdfReadStop()
        return BoundedPageWriter(sink).use { writer ->
            BoundedTextStripper(budget, writer).writeText(document, writer)
            if (writer.textPages == 0) PdfRead.Refusal.NO_TEXT else PdfRead.Complete(pages, writer.textPages)
        }
    }

    // Grow from a single read block. The provider never gets a reference to the parser's copy.
    private fun boundedBytes(input: InputStream, budget: PdfReadBudget): ByteArray {
        var buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var used = 0
        try {
            while (used < PdfLimits.BYTES) {
                budget.checkpoint()
                if (used == buffer.size) buffer = grow(buffer)
                val n = readChunk(input, buffer, used)
                if (n < 0) break
                checkHeaderWhenReady(buffer, used, n)
                used += n
            }
            budget.checkpoint()
            if (used == PdfLimits.BYTES && input.read() >= 0) throw PdfReadStop()
            return buffer.copyOf(used)
        } finally {
            buffer.fill(0)
        }
    }

    private fun checkHeaderWhenReady(buffer: ByteArray, used: Int, count: Int) {
        if (used < MAGIC.size && used + count >= MAGIC.size && !hasHeader(buffer)) {
            throw PdfReadStop(PdfRead.Refusal.UNSUPPORTED)
        }
    }

    private fun hasHeader(bytes: ByteArray): Boolean =
        bytes.size >= MAGIC.size && MAGIC.indices.all { bytes[it] == MAGIC[it] }

    private fun grow(buffer: ByteArray): ByteArray =
        buffer.copyOf(minOf(buffer.size * 2, PdfLimits.BYTES)).also { buffer.fill(0) }

    private fun readChunk(input: InputStream, bytes: ByteArray, offset: Int): Int {
        val remaining = minOf(DEFAULT_BUFFER_SIZE, bytes.size - offset)
        val count = input.read(bytes, offset, remaining)
        if (count > remaining) throw IOException()
        if (count != 0) return count
        // Some providers return zero for a positive bulk request. Make progress or stop.
        val byte = input.read()
        return if (byte < 0) -1 else {
            bytes[offset] = byte.toByte()
            1
        }
    }

    private val MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)
}

internal class PdfReadStop(val reason: PdfRead.Refusal = PdfRead.Refusal.LIMIT) : RuntimeException()

internal class PdfReadBudget(
    private val context: CoroutineContext,
    private val now: () -> Long = System::nanoTime,
) {
    private val start = now()

    fun checkpoint() {
        context.ensureActive()
        if (now() - start >= PdfLimits.TIME_MS * NANOS_PER_MS) throw PdfReadStop(PdfRead.Refusal.TIMEOUT)
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000L
    }
}

/** Keep parser seeks and read-ahead inside the same cooperative budget as text stripping. */
private class CheckedPdfInput(bytes: ByteArray, private val budget: PdfReadBudget) : RandomAccessBuffer(bytes) {
    override fun seek(position: Long) {
        budget.checkpoint()
        super.seek(position)
    }

    override fun read(): Int {
        budget.checkpoint()
        return super.read()
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        budget.checkpoint()
        return super.read(bytes, offset, length)
    }

    override fun readFully(length: Int): ByteArray {
        budget.checkpoint()
        if (length !in 0..PdfLimits.BYTES) throw PdfReadStop()
        return super.readFully(length)
    }
}
