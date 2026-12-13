package dev.junta.firmamobile.pdfcompress

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val BITS = 8
private const val POINTS_PER_INCH = 72.0
private const val MAX_SIDE = 8_192
private const val MAX_JPEG_PIXELS = 14_000_000
private const val MAX_BITMAP_PIXELS = 6_000_000
private const val MAX_TARGET_PIXELS = 4_500_000.0
private val simpleImageKeys = setOf(
    "Width", "Height", "Type", "Subtype", "Filter", "ColorSpace", "BitsPerComponent", "Length",
    "Interpolate", "Name", "Intent", "DecodeParms",
)

/** Restrict scans to 8-bit gray or RGB. Never guess at masks, decode maps or specialised colour spaces. */
internal class ScanImage(val stream: COSStream, var pagePoints: Float) {
    private val width = stream.getInt(COSName.WIDTH)
    private val height = stream.getInt(COSName.HEIGHT)
    private val filter = stream.singleEntry(COSName.FILTER)
    private val jpeg = filter == COSName.DCT_DECODE
    private val channels = stream.componentCount()
    private val predictor: Int
    val pixelCount = width.toLong() * height

    init {
        require(stream.keySet().all { it.name in simpleImageKeys })
        require(stream.getInt(COSName.BITS_PER_COMPONENT) == BITS)
        require(width in 1..MAX_SIDE && height in 1..MAX_SIDE)
        require(jpeg || filter == COSName.FLATE_DECODE)
        require(pixelCount <= if (jpeg) MAX_JPEG_PIXELS else MAX_BITMAP_PIXELS)
        predictor = stream.predictorFor(width, channels, jpeg)
        if (jpeg) requireCompleteJpeg()
    }

    fun transcode(profile: ScanProfile, output: UploadBuffer, checkActive: () -> Unit): Boolean {
        val factor = minOf(
            1.0,
            pagePoints * profile.dpi / POINTS_PER_INCH / maxOf(width, height),
            sqrt(MAX_TARGET_PIXELS / pixelCount),
        )
        val source = if (jpeg) decodeJpeg() else {
            FlateRows(width, channels, predictor).decode(stream, height, checkActive)
        }
        return try {
            checkActive()
            val w = (width * factor).roundToInt().coerceIn(1, source.width)
            val h = (height * factor).roundToInt().coerceIn(1, source.height)
            val target = Bitmap.createScaledBitmap(source, w, h, true)
            try {
                output.restart()
                check(target.compress(Bitmap.CompressFormat.JPEG, profile.quality, output))
                checkActive()
                replaceIfSmaller(output, target)
            } finally {
                if (target !== source) target.recycle()
            }
        } finally {
            source.recycle()
        }
    }

    private fun replaceIfSmaller(output: UploadBuffer, bitmap: Bitmap): Boolean {
        if (!output.fits() || output.size >= stream.length) return false
        stream.createRawOutputStream().use { output.transferTo(it) }
        // Bitmap.compress emits a colour JPEG even when its input samples were gray.
        stream.removeItem(COSName.DECODE_PARMS)
        stream.setItem(COSName.COLORSPACE, COSName.DEVICERGB)
        stream.setItem(COSName.FILTER, COSName.DCT_DECODE)
        stream.setInt(COSName.WIDTH, bitmap.width)
        stream.setInt(COSName.HEIGHT, bitmap.height)
        return true
    }

    private fun requireCompleteJpeg() {
        stream.createRawInputStream().use { it.requireSingleJpeg(channels) }
        // Android decodes the JPEG header, not the PDF dictionary. Verify both before allocating pixels.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream.createRawInputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outMimeType == "image/jpeg" && bounds.outWidth == width && bounds.outHeight == height)
    }

    private fun decodeJpeg(): Bitmap {
        val sample = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (ceil(width.toDouble() / inSampleSize) * ceil(height.toDouble() / inSampleSize) > MAX_BITMAP_PIXELS) {
                inSampleSize *= 2
            }
        }
        return stream.createRawInputStream().use { requireNotNull(BitmapFactory.decodeStream(it, null, sample)) }
    }
}
