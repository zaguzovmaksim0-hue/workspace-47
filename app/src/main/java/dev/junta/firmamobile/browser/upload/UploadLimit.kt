package dev.junta.firmamobile.browser.upload

import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File

private const val SMALL_MB = 2
private const val MEDIUM_MB = 5
private const val LARGE_MB = 10
private const val BYTES_PER_MB = 1_000_000L

/** Decimal megabytes are deliberately conservative even for sites using binary MiB. */
internal enum class UploadLimit(val megabytes: Int) {
    Small(SMALL_MB), Medium(MEDIUM_MB), Large(LARGE_MB);

    val bytes: Long get() = megabytes * BYTES_PER_MB
    fun fits(size: Long): Boolean = size in 1 until bytes
}

private class Encoding(val edge: Int, val quality: Int)

// Never trade legibility for a nominal success below this floor.
private const val ORIGINAL_EDGE = 2200
private const val ORIGINAL_QUALITY = 88
private const val FINE_EDGE = 1800
private const val FINE_QUALITY = 81
private const val BALANCED_EDGE = 1500
private const val BALANCED_QUALITY = 74
private const val COMPACT_EDGE = 1280
private const val COMPACT_QUALITY = 68
private const val MINIMUM_EDGE = 1120
private const val MINIMUM_QUALITY = 62
private val encodings = listOf(
    Encoding(ORIGINAL_EDGE, ORIGINAL_QUALITY),
    Encoding(FINE_EDGE, FINE_QUALITY),
    Encoding(BALANCED_EDGE, BALANCED_QUALITY),
    Encoding(COMPACT_EDGE, COMPACT_QUALITY),
    Encoding(MINIMUM_EDGE, MINIMUM_QUALITY),
)
private const val SCRATCH_BYTES = 16_000_000L
private const val BITS_PER_CHANNEL = 8
private const val PAGE_MARGIN = 12f

/** One decoded page at a time; failed attempts never drop or reorder the remaining pages. */
internal fun renderUploadPdf(
    photos: List<UploadPhoto>,
    limit: UploadLimit,
    directory: File,
    checkpoint: () -> Unit = {},
): File {
    require(photos.size in 1..UPLOAD_PAGE_LIMIT)
    val output = File.createTempFile("draft-", ".pdf", directory)
    var success = false
    return try {
        val attempt = PdfAttempt(directory, output, limit, checkpoint)
        success = encodings.any { attempt.render(photos, it) }
        if (!success) throw UploadFailure(UploadProblem.SizeLimit)
        output
    } finally {
        if (!success) output.delete()
    }
}

private class PdfAttempt(
    private val directory: File,
    private val output: File,
    private val limit: UploadLimit,
    private val checkpoint: () -> Unit,
) {
    fun render(photos: List<UploadPhoto>, encoding: Encoding): Boolean {
        val memory = MemoryUsageSetting.setupTempFileOnly(SCRATCH_BYTES).setTempDir(directory)
        PDDocument(memory).use { document ->
            var bytes = 0L
            for (photo in photos) {
                checkpoint()
                bytes = appendPhoto(document, photo, encoding, bytes)
                if (!limit.fits(bytes)) return false
            }
            checkpoint()
            check(document.numberOfPages == photos.size)
            document.save(output)
        }
        return limit.fits(output.length())
    }

    private fun appendPhoto(document: PDDocument, page: UploadPhoto, encoding: Encoding, used: Long): Long {
        page.requireComplete()
        // The normalized original already has no EXIF. Do not decode and recompress it unnecessarily.
        if (encoding.edge == ORIGINAL_EDGE && page.edits == PhotoEdits()) {
            val size = used + page.storedBytes
            if (limit.fits(size)) document.addPhoto(page.jpeg, page.width, page.height)
            return size
        }
        val image = File.createTempFile("raster-", ".jpg", directory)
        return try {
            val (width, height) = encodePage(page, image, encoding)
            val size = used + image.length()
            if (limit.fits(size)) document.addPhoto(image, width, height)
            size
        } finally {
            image.delete()
        }
    }
}

private fun encodePage(photo: UploadPhoto, file: File, encoding: Encoding): Pair<Int, Int> {
    val source = photo.jpeg.inputStream().buffered().use { BitmapFactory.decodeStream(it) }
        ?: throw UploadFailure(UploadProblem.Unreadable)
    val scaled = try {
        val area = photo.edits.bounds(source.width, source.height)
        val short = minOf(area.width(), area.height())
        val long = maxOf(area.width(), area.height())
        val readableEdge = (MIN_SHORT_SIDE * long + short - 1) / short
        photo.edits.render(source, maxOf(encoding.edge, readableEdge))
    } finally {
        source.recycle()
    }
    return try {
        scaled.saveJpeg(file, encoding.quality)
        scaled.width to scaled.height
    } finally {
        scaled.recycle()
    }
}

private fun PDDocument.addPhoto(jpeg: File, width: Int, height: Int) {
    val image = jpeg.inputStream().buffered().use {
        PDImageXObject(this, it, COSName.DCT_DECODE, width, height, BITS_PER_CHANNEL, PDDeviceRGB.INSTANCE)
    }
    val a4 = PDRectangle.A4
    val box = if (width > height) PDRectangle(a4.height, a4.width) else a4
    val page = PDPage(box)
    addPage(page)
    val scale = minOf((box.width - 2 * PAGE_MARGIN) / width, (box.height - 2 * PAGE_MARGIN) / height)
    val w = width * scale
    val h = height * scale
    PDPageContentStream(this, page).use {
        it.drawImage(image, (box.width - w) / 2, (box.height - h) / 2, w, h)
    }
}
