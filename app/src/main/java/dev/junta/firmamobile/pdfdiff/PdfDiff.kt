package dev.junta.firmamobile.pdfdiff

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.RandomAccessBuffer
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal sealed interface PdfDiffResult {
    class Compared(val pages: List<PageDelta>) : PdfDiffResult
    enum class Unavailable : PdfDiffResult { LIMIT_EXCEEDED, UNSUPPORTED, UNREADABLE }
}

internal const val MAX_PAGES = 24

internal class ComparisonFailure(val reason: PdfDiffResult.Unavailable) : RuntimeException()

internal fun withinLimit(allowed: Boolean) {
    if (!allowed) throw ComparisonFailure(PdfDiffResult.Unavailable.LIMIT_EXCEEDED)
}

internal fun supported(allowed: Boolean) {
    if (!allowed) throw ComparisonFailure(PdfDiffResult.Unavailable.UNSUPPORTED)
}

/**
 * Local reading aid for static pages, not a forensic equality test, OCR or signature verification.
 * Compares extracted words and sampled display pixels only. Tiny marks, optional layers, metadata,
 * non-rendering annotations and attachment changes may not be detected. Inspect originals to confirm.
 * Requires the application's PDFBox resource initialization. Neither original is mutated.
 */
internal object PdfDiff {
    private const val MAX_BYTES = 12_000_000
    private const val SCRATCH = 16L * 1024 * 1024
    private const val MAX_OBJECTS = 12_000
    private val permits = Semaphore(1)

    suspend fun compare(before: ByteArray, after: ByteArray): PdfDiffResult = permits.withPermit {
        withContext(Dispatchers.Default) {
            val context = currentCoroutineContext()
            checkedComparison(before, after) { context.ensureActive() }
        }
    }

    private fun checkedComparison(before: ByteArray, after: ByteArray, poll: () -> Unit): PdfDiffResult = try {
        poll()
        withinLimit(maxOf(before.size, after.size) <= MAX_BYTES)
        val old = read(before, poll)
        val new = read(after, poll)
        poll()
        PdfDiffResult.Compared(comparePages(old, new))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: ComparisonFailure) {
        failure.reason
    } catch (_: InvalidPasswordException) {
        PdfDiffResult.Unavailable.UNSUPPORTED
    } catch (_: IOException) {
        PdfDiffResult.Unavailable.UNREADABLE
    } catch (_: RuntimeException) {
        PdfDiffResult.Unavailable.UNREADABLE
    } catch (_: StackOverflowError) {
        PdfDiffResult.Unavailable.LIMIT_EXCEEDED
    } catch (_: OutOfMemoryError) {
        PdfDiffResult.Unavailable.LIMIT_EXCEEDED
    }

    private fun read(input: ByteArray, poll: () -> Unit): List<PageSample> {
        val snapshot = input.copyOf()
        try {
            return parse(snapshot, poll)
        } finally {
            snapshot.fill(0)
        }
    }

    private fun parse(snapshot: ByteArray, poll: () -> Unit): List<PageSample> =
        RandomAccessBuffer(snapshot).use { source ->
            ScratchFile(MemoryUsageSetting.setupMainMemoryOnly(SCRATCH)).use { scratch ->
                val parser = PDFParser(source, scratch)
                parser.isLenient = false
                parser.parse()
                parser.pdDocument.use { it.samplePages(poll) }
            }
        }

    private fun PDDocument.samplePages(poll: () -> Unit): List<PageSample> {
        withinLimit(document.xrefTable.size <= MAX_OBJECTS && numberOfPages <= MAX_PAGES)
        supported(!isEncrypted && numberOfPages > 0 && !documentCatalog.cosObject.containsKey(COSName.ACRO_FORM))
        supported(pages.asSequence().take(MAX_PAGES + 1).count() == numberOfPages)
        val budget = ReadingBudget(poll)
        val text = PageWords(numberOfPages, budget).extract(this)
        val renderer = PageSampler(this, budget)
        return List(numberOfPages) { i ->
            poll()
            renderer.capture(i, text[i])
        }
    }
}
