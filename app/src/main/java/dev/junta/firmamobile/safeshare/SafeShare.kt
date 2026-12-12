package dev.junta.firmamobile.safeshare

import android.graphics.Bitmap
import android.graphics.Color
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import java.io.IOException
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Local PDF/JPEG/PNG in, new image-only PDF out. No filenames, URI grants, network or disk scratch.
 * Use the same input bytes and displayed orientation used to choose the masks. The caller retains
 * the original, owns the returned bytes, and must discard them when the copy is no longer needed.
 * Unsupported, over-budget or invalid input yields no copy. Cancellation remains cancellation.
 */
internal object SafeShare {
    private val worker = Semaphore(1)
    private const val INPUT_LIMIT = 8 * 1024 * 1024
    private const val PDF_HEADER = "%PDF-"

    suspend fun protect(input: ByteArray, request: SafeShareRequest): ByteArray? {
        currentCoroutineContext().ensureActive()
        if (input.size !in PDF_HEADER.length..INPUT_LIMIT) return null
        return worker.withPermit {
            var result: ByteArray? = null
            var handedOff = false
            try {
                withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    val snapshot = input.copyOf()
                    try {
                        result = generate(snapshot, request) { context.ensureActive() }
                    } finally {
                        snapshot.fill(0)
                    }
                }
                currentCoroutineContext().ensureActive()
                handedOff = true
                result
            } finally {
                // Also covers cancellation between the worker finishing and dispatcher handoff.
                if (!handedOff) result?.fill(0)
            }
        }
    }

    private fun renderSource(bytes: ByteArray, request: SafeShareRequest, writer: ProtectedPages) {
        if (PDF_HEADER.indices.all { bytes[it] == PDF_HEADER[it].code.toByte() }) {
            renderSelectedPdf(bytes, request.pages, writer)
        } else {
            renderSingleImage(bytes, request.pages.single(), writer)
        }
    }

    private fun generate(bytes: ByteArray, request: SafeShareRequest, checkpoint: () -> Unit): ByteArray? = try {
        val receipts = mutableListOf<RasterReceipt>()
        val buffer = ProtectedPdfBuffer()
        try {
            PDDocument(safeShareMemory()).use { document ->
                val writer = ProtectedPages(request, document, checkpoint, receipts)
                renderSource(bytes, request, writer)
                checkpoint()
                require(receipts.size == request.pages.size)
                document.save(buffer)
            }
            buffer.verifiedCopy(receipts, checkpoint)
        } finally {
            buffer.wipe()
            receipts.forEach { it.digest.fill(0) }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // Never return a partial copy, a parser error containing document data, or the input.
        null
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: StackOverflowError) {
        null
    }
}

private const val PDF_SCRATCH = 12L * 1024 * 1024

internal fun safeShareMemory(): MemoryUsageSetting = MemoryUsageSetting.setupMainMemoryOnly(PDF_SCRATCH)

/** Allocate and discard a single visible page at a time, also on parser or cancellation failures. */
internal class ProtectedPages(
    private val request: SafeShareRequest,
    private val document: PDDocument,
    val checkpoint: () -> Unit,
    private val receipts: MutableList<RasterReceipt>,
) {
    private var remaining = MAX_TOTAL_PIXELS

    fun append(page: SafeSharePage, width: Float, height: Float, draw: (Bitmap) -> Unit) {
        checkpoint()
        require(width in MIN_EDGE..MAX_SOURCE_EDGE && height in MIN_EDGE..MAX_SOURCE_EDGE)
        require(maxOf(width, height) <= MAX_ASPECT * minOf(width, height))
        val scale = minOf(MAX_EDGE / maxOf(width, height).toDouble(), sqrt(MAX_AREA / (width.toDouble() * height)))
        val w = (width * scale).toInt()
        val h = (height * scale).toInt()
        val pixels = w.toLong() * h
        require(pixels in 1..MAX_AREA && pixels <= remaining)
        remaining -= pixels
        val target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            target.eraseColor(Color.WHITE)
            draw(target)
            checkpoint()
            target.protectPixels(page, request)
            receipts += document.embedProtectedRaster(target, request.grayscale, checkpoint)
        } finally {
            target.recycle()
        }
    }

    private companion object {
        const val MAX_TOTAL_PIXELS = 12_000_000L
        const val MAX_AREA = 2_000_000L
        const val MAX_EDGE = 1800
        const val MAX_ASPECT = 4f
        const val MAX_SOURCE_EDGE = 12_000f
        const val MIN_EDGE = 24f
    }
}
