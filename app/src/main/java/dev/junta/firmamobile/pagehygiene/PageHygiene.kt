package dev.junta.firmamobile.pagehygiene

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

internal sealed interface PageReview {
    data class Report(val pages: List<PageCheck>) : PageReview
    enum class Failure : PageReview { UNREADABLE, LOCKED, LIMIT }
}

/**
 * Advisory, visible-page review, not OCR, content authentication or permission to discard pages.
 * Does not write, sign or retain the caller's document. Keep its bytes stable until this call returns.
 * Uses the PDFBox resources the application already initializes.
 */
internal object PageHygiene {
    private const val MAX_INPUT_BYTES = 16 * 1024 * 1024
    private const val MAX_SCRATCH_BYTES = 24L * 1024 * 1024
    private const val MAX_OBJECTS = 12_000
    private val renderer = Semaphore(1)

    suspend fun inspect(pdf: ByteArray): PageReview {
        currentCoroutineContext().ensureActive()
        return when {
            pdf.isEmpty() -> PageReview.Failure.UNREADABLE
            pdf.size > MAX_INPUT_BYTES -> PageReview.Failure.LIMIT
            else -> renderer.withPermit {
                withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    read(pdf) { context.ensureActive() }
                }
            }
        }
    }

    private fun read(pdf: ByteArray, active: () -> Unit): PageReview = try {
        active()
        load(pdf, active)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: ReviewLimit) {
        PageReview.Failure.LIMIT
    } catch (_: InvalidPasswordException) {
        PageReview.Failure.LOCKED
    } catch (_: IOException) {
        PageReview.Failure.UNREADABLE
    } catch (_: RuntimeException) {
        // Invalid PDF objects and Android decoders may report failures as unchecked exceptions.
        PageReview.Failure.UNREADABLE
    } catch (_: StackOverflowError) {
        PageReview.Failure.UNREADABLE
    } catch (_: OutOfMemoryError) {
        PageReview.Failure.LIMIT
    }

    private fun load(pdf: ByteArray, active: () -> Unit): PageReview =
        RandomAccessBuffer(pdf).use { source ->
            ScratchFile(MemoryUsageSetting.setupMainMemoryOnly(MAX_SCRATCH_BYTES)).use { scratch ->
                val parser = PDFParser(source, scratch)
                parser.isLenient = false
                parser.parse()
                parser.pdDocument.use { document -> review(document, active) }
            }
        }

    private fun review(document: PDDocument, active: () -> Unit): PageReview {
        if (document.isEncrypted) return PageReview.Failure.LOCKED
        limit(document.document.xrefTable.size <= MAX_OBJECTS && document.document.objects.size <= MAX_OBJECTS)
        val count = document.numberOfPages
        require(count > 0)
        limit(count <= MAX_REVIEW_PAGES)
        // Prevent the document cache from accumulating full-resolution scans across pages.
        document.resourceCache = null
        val budget = PageBudget(active)
        val previews = ReviewRenderer(document, budget)
        val comparison = PageComparison()
        val result = List(count) { index ->
            active()
            previews.inspect(index, comparison)
        }
        active()
        return PageReview.Report(result)
    }
}
