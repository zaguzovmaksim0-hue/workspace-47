package dev.junta.firmamobile.safeshare

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import java.nio.ByteBuffer

private const val MAX_ENCODED_PIXELS = 36_000_000L
private const val MAX_DECODED_PIXELS = 3_000_000L
private const val MAX_DECODED_BYTES = MAX_DECODED_PIXELS * 4
private const val MAX_SIDE = 12_000
private const val MAX_DECODED_SIDE = 3072
private const val PNG_HEADER_BYTES = 8
private const val CHUNK_HEADER_CRC = 12
private const val TYPE_EXIF = 0x65584966
private const val TYPE_ANIMATION = 0x6163544C
private const val TYPE_END = 0x49454E44
private const val CRC_SIZE = 4
private const val QUARTER_TURN = 90f
private const val HALF_TURN = 180f
private val mirroredOrientations = setOf(
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL, ExifInterface.ORIENTATION_FLIP_VERTICAL,
    ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_TRANSVERSE,
)

internal fun renderSingleImage(bytes: ByteArray, plan: SafeSharePage, writer: ProtectedPages) {
    require(plan.index == 0)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val w = bounds.outWidth
    val h = bounds.outHeight
    require(w in 1..MAX_SIDE && h in 1..MAX_SIDE && w.toLong() * h <= MAX_ENCODED_PIXELS)
    val orientation = when (bounds.outMimeType) {
        "image/jpeg" -> jpegOrientation(bytes)
        "image/png" -> plainPngOrientation(bytes)
        else -> error("Unsupported image")
    }
    val swap = orientation >= ExifInterface.ORIENTATION_TRANSPOSE
    writer.append(plan, (if (swap) h else w).toFloat(), (if (swap) w else h).toFloat()) { target ->
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
            inMutable = true
            inSampleSize = sampleSize(w, h)
        }
        val source = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
        try {
            require(source.allocationByteCount.toLong() in 1..MAX_DECODED_BYTES)
            val transform = source.transformFor(orientation, target)
            if (plan.masks.isNotEmpty()) {
                // A resampling filter can otherwise bleed selected pixels out of the rectangle.
                // Mask the private decode first, then cover the final oriented raster again.
                val inverse = Matrix()
                require(transform.invert(inverse))
                Canvas(source).apply {
                    concat(inverse)
                    eraseRegions(plan, target.width, target.height)
                }
            }
            Canvas(target).drawBitmap(source, transform, Paint(Paint.FILTER_BITMAP_FLAG))
        } finally {
            source.recycle()
        }
    }
}

private fun sampleSize(width: Int, height: Int): Int {
    var factor = 1
    var w = width
    var h = height
    while (maxOf(w, h) > MAX_DECODED_SIDE || w.toLong() * h > MAX_DECODED_PIXELS) {
        factor *= 2
        w = (w + 1) / 2
        h = (h + 1) / 2
    }
    return factor
}

private fun jpegOrientation(bytes: ByteArray): Int {
    val exif = bytes.inputStream().use { ExifInterface(it) }
    val orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    // Framework ExifInterface can synthesize UNDEFINED when no orientation tag is present.
    if (orientation == ExifInterface.ORIENTATION_UNDEFINED) return ExifInterface.ORIENTATION_NORMAL
    require(orientation in ExifInterface.ORIENTATION_NORMAL..ExifInterface.ORIENTATION_ROTATE_270)
    return orientation
}

/** Older platforms disagree on eXIf in PNG. Reject ambiguous orientation or animation instead of guessing. */
private fun plainPngOrientation(bytes: ByteArray): Int {
    val chunks = ByteBuffer.wrap(bytes)
    chunks.position(PNG_HEADER_BYTES)
    while (chunks.remaining() >= CHUNK_HEADER_CRC) {
        val length = chunks.int
        val type = chunks.int
        require(length in 0..chunks.remaining() - CRC_SIZE)
        require(type != TYPE_EXIF && type != TYPE_ANIMATION)
        if (type == TYPE_END) {
            require(length == 0 && chunks.remaining() == CRC_SIZE)
            return ExifInterface.ORIENTATION_NORMAL
        }
        chunks.position(chunks.position() + length + CRC_SIZE)
    }
    error("Incomplete PNG")
}

private fun Bitmap.transformFor(orientation: Int, target: Bitmap): Matrix {
    val matrix = Matrix()
    if (orientation in mirroredOrientations) matrix.setScale(-1f, 1f)
    val turn = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_180, ExifInterface.ORIENTATION_FLIP_VERTICAL -> HALF_TURN
        ExifInterface.ORIENTATION_TRANSPOSE, ExifInterface.ORIENTATION_ROTATE_270 -> -QUARTER_TURN
        ExifInterface.ORIENTATION_TRANSVERSE, ExifInterface.ORIENTATION_ROTATE_90 -> QUARTER_TURN
        else -> 0f
    }
    matrix.postRotate(turn)
    val bounds = RectF(0f, 0f, width.toFloat(), height.toFloat())
    matrix.mapRect(bounds)
    matrix.postTranslate(-bounds.left, -bounds.top)
    matrix.postScale(target.width / bounds.width(), target.height / bounds.height())
    return matrix
}
