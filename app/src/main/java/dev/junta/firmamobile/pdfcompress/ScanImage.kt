package dev.junta.firmamobile.pdfcompress

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import java.io.DataInputStream
import java.util.zip.InflaterInputStream
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val BITS = 8
private const val JPEG_HEADER = 0xFFD8
private const val JPEG_END = 0xFFD9
private const val JPEG_MARKERS = 4
private const val MASK = 255
private const val RGB = 3
private const val POINTS_PER_INCH = 72.0
private const val MAX_SIDE = 8_192
private const val MAX_JPEG_PIXELS = 14_000_000
private const val MAX_BITMAP_PIXELS = 6_000_000
private const val MAX_TARGET_PIXELS = 4_500_000.0
private const val BATCH_ROWS = 32
private val simpleImageKeys = setOf(
    "Width", "Height", "Type", "Subtype", "Filter", "ColorSpace", "BitsPerComponent", "Length",
    "Interpolate", "Name", "Intent",
)

/** Only plain RGB JPEG/Flate scans. Masks, decode maps, predictors and specialised spaces need a different codec. */
internal class ScanImage(val stream: COSStream, var pagePoints: Float) {
    private val width = stream.getInt(COSName.WIDTH)
    private val height = stream.getInt(COSName.HEIGHT)
    private val jpeg = stream.getDictionaryObject(COSName.FILTER) == COSName.DCT_DECODE
    val pixelCount = width.toLong() * height

    init {
        require(stream.keySet().all { it.name in simpleImageKeys })
        require(stream.getDictionaryObject(COSName.COLORSPACE) == COSName.DEVICERGB)
        require(stream.getInt(COSName.BITS_PER_COMPONENT) == BITS)
        require(width in 1..MAX_SIDE && height in 1..MAX_SIDE)
        require(jpeg || stream.getDictionaryObject(COSName.FILTER) == COSName.FLATE_DECODE)
        require(pixelCount <= if (jpeg) MAX_JPEG_PIXELS else MAX_BITMAP_PIXELS)
        if (jpeg) requireCompleteJpeg()
    }

    fun transcode(profile: ScanProfile, output: UploadBuffer, checkActive: () -> Unit): Boolean {
        val factor = minOf(
            1.0,
            pagePoints * profile.dpi / POINTS_PER_INCH / maxOf(width, height),
            sqrt(MAX_TARGET_PIXELS / pixelCount),
        )
        val source = if (jpeg) decodeJpeg() else decodePixels(checkActive)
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
        stream.setItem(COSName.FILTER, COSName.DCT_DECODE)
        stream.setInt(COSName.WIDTH, bitmap.width)
        stream.setInt(COSName.HEIGHT, bitmap.height)
        return true
    }

    private fun requireCompleteJpeg() {
        // BitmapFactory may return a bitmap even when it ran out of input before the end marker.
        val middle = stream.length - JPEG_MARKERS
        require(middle in 1..Int.MAX_VALUE.toLong())
        DataInputStream(stream.createRawInputStream()).use {
            require(it.readUnsignedShort() == JPEG_HEADER)
            require(it.skipBytes(middle.toInt()) == middle.toInt())
            require(it.readUnsignedShort() == JPEG_END && it.read() == -1)
        }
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

    private fun decodePixels(checkActive: () -> Unit): Bitmap {
        val target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val colors = IntArray(width)
        val rgb = ByteArray(width * RGB)
        var ready = false
        try {
            DataInputStream(InflaterInputStream(stream.createRawInputStream())).use { input ->
                input.readRows(target, colors, rgb, checkActive)
            }
            ready = true
            return target
        } finally {
            colors.fill(0)
            rgb.fill(0)
            if (!ready) target.recycle()
        }
    }

    private fun DataInputStream.readRows(
        target: Bitmap,
        colors: IntArray,
        rgb: ByteArray,
        checkActive: () -> Unit,
    ) {
        for (y in 0 until height) {
            if (y % BATCH_ROWS == 0) checkActive()
            readFully(rgb)
            rgb.decodeRow(colors)
            target.setPixels(colors, 0, width, 0, y, width, 1)
        }
        require(read() == -1)
    }
}

private fun ByteArray.decodeRow(colors: IntArray) {
    for (x in colors.indices) colors[x] = colorAt(x * RGB)
}

private fun ByteArray.colorAt(index: Int): Int =
    Color.rgb(this[index].toInt() and MASK, this[index + 1].toInt() and MASK, this[index + 2].toInt() and MASK)
