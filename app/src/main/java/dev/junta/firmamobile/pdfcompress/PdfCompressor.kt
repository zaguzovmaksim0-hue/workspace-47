package dev.junta.firmamobile.pdfcompress

import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val TWO_MB = 2_000_000
private const val FIVE_MB = 5_000_000
private const val TEN_MB = 10_000_000

/** Spanish portals use exclusive decimal byte ceilings. The PDF envelope counts too. */
internal enum class PdfUploadLimit(val exclusiveBytes: Int) {
    MB_2(TWO_MB),
    MB_5(FIVE_MB),
    MB_10(TEN_MB);

    fun fits(bytes: Int): Boolean = bytes in 1 until exclusiveBytes
}

internal sealed interface PdfCompression {
    /** Keep the original; no duplicate, no assertion that the portal will accept it. */
    data object AlreadyFits : PdfCompression

    /** A separate lossy copy; let the user review it. The caller owns and eventually clears [bytes]. */
    class Copy internal constructor(val bytes: ByteArray, val targetDpi: Int, val jpegQuality: Int) : PdfCompression

    /** SIGNATURE includes uncertain evidence; it says nothing about signature validity. */
    enum class Rejected : PdfCompression { SIGNATURE, UNSUPPORTED, BUDGET, SIZE }
}

internal class ScanProfile(val dpi: Int, val quality: Int)

/**
 * Offline optimiser for ordinary unsigned scans, not a PDF repair tool or data sanitiser.
 * Only the image streams change. Text, vectors and page geometry are not rasterised.
 * No output path, file handle or in-place operation: a failed attempt cannot overwrite a receipt.
 */
internal object PdfCompressor {
    private const val MAX_SOURCE = 24_000_000
    private const val FINE_DPI = 180
    private const val FINE_QUALITY = 86
    private const val STANDARD_DPI = 150
    private const val STANDARD_QUALITY = 78
    private const val COMPACT_DPI = 120
    private const val COMPACT_QUALITY = 70
    private const val MINIMUM_DPI = 96
    private const val MINIMUM_QUALITY = 60
    private val worker = Semaphore(1)
    private val profiles = listOf(
        ScanProfile(FINE_DPI, FINE_QUALITY),
        ScanProfile(STANDARD_DPI, STANDARD_QUALITY),
        ScanProfile(COMPACT_DPI, COMPACT_QUALITY),
        ScanProfile(MINIMUM_DPI, MINIMUM_QUALITY),
    )

    suspend fun compress(input: ByteArray, limit: PdfUploadLimit): PdfCompression {
        currentCoroutineContext().ensureActive()
        if (input.size !in 1..MAX_SOURCE) return PdfCompression.Rejected.SIZE
        return worker.withPermit {
            var result: PdfCompression? = null
            var delivered = false
            try {
                withContext(Dispatchers.Default) {
                    val context = currentCoroutineContext()
                    val snapshot = input.copyOf()
                    try {
                        result = attempt(snapshot, limit) { context.ensureActive() }
                    } finally {
                        snapshot.fill(0)
                    }
                }
                currentCoroutineContext().ensureActive()
                delivered = true
                checkNotNull(result)
            } finally {
                if (!delivered) (result as? PdfCompression.Copy)?.bytes?.fill(0)
            }
        }
    }

    private fun attempt(pdf: ByteArray, limit: PdfUploadLimit, checkActive: () -> Unit): PdfCompression = try {
        pdf.requireSingleUnsignedRevision(checkActive)
        if (limit.fits(pdf.size)) {
            // Do not recommend even a small file before checking for signatures and unsupported features.
            readStrictPdf(pdf) { it.scanPlan() }
            PdfCompression.AlreadyFits
        } else {
            shrink(pdf, limit, checkActive)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: SignatureEvidenceException) {
        PdfCompression.Rejected.SIGNATURE
    } catch (_: IOException) {
        PdfCompression.Rejected.UNSUPPORTED
    } catch (_: RuntimeException) {
        // Android decoders and PDFBox can also signal malformed inputs through unchecked exceptions.
        PdfCompression.Rejected.UNSUPPORTED
    } catch (_: StackOverflowError) {
        PdfCompression.Rejected.UNSUPPORTED
    } catch (_: OutOfMemoryError) {
        PdfCompression.Rejected.UNSUPPORTED
    }

    private fun shrink(pdf: ByteArray, limit: PdfUploadLimit, checkActive: () -> Unit): PdfCompression {
        val buffer = UploadBuffer(limit)
        try {
            for (profile in profiles) {
                checkActive()
                // Reopen the same immutable snapshot. Never repeatedly recompress a previous JPEG.
                val expected = readStrictPdf(pdf) { document ->
                    val plan = document.scanPlan()
                    var changed = false
                    for (scan in plan.scans) {
                        checkActive()
                        if (scan.transcode(profile, buffer, checkActive)) changed = true
                    }
                    buffer.restart()
                    if (changed) document.save(buffer)
                    if (buffer.fits()) plan.receipt() else null
                }
                checkActive()
                val copy = expected?.let { buffer.verify(it, checkActive) }
                if (copy != null) return PdfCompression.Copy(copy, profile.dpi, profile.quality)
            }
            return PdfCompression.Rejected.BUDGET
        } finally {
            buffer.wipe()
        }
    }
}

/** One fixed allocation shared by successive JPEGs and the final PDF. Overflow never yields a prefix. */
internal class UploadBuffer(private val limit: PdfUploadLimit) : OutputStream() {
    private val data = ByteArray(limit.exclusiveBytes)
    var size = 0
        private set

    override fun write(value: Int) {
        if (size < data.size) data[size++] = value.toByte()
    }

    override fun write(source: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset <= source.size - length)
        val accepted = minOf(length, data.size - size)
        source.copyInto(data, size, offset, offset + accepted)
        size += accepted
    }

    fun restart() { size = 0 }

    fun wipe() = data.fill(0)

    fun fits(): Boolean = limit.fits(size)

    fun transferTo(destination: OutputStream) {
        check(fits())
        destination.write(data, 0, size)
    }

    fun verify(expected: ScanReceipt, checkActive: () -> Unit): ByteArray? {
        if (!fits()) return null
        val copy = data.copyOf(size)
        var verified = false
        try {
            copy.requireSingleUnsignedRevision(checkActive)
            readStrictPdf(copy) { document -> check(expected == document.scanPlan().receipt()) }
            checkActive()
            verified = true
            return copy
        } finally {
            if (!verified) copy.fill(0)
        }
    }
}
