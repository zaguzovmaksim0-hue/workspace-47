package dev.junta.firmamobile.browser.upload

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import java.io.File
import java.io.IOException
import java.io.InputStream

internal const val UPLOAD_PAGE_LIMIT = 12
private const val MAX_INPUT_BYTES = 32_000_000
private const val MAX_SIDE = 20_000
private const val MAX_DECODED_PIXELS = 5_000_000L
internal const val MIN_SHORT_SIDE = 320
internal const val MIN_LONG_SIDE = 480
private const val MAX_PAGE_SIDE = 2200
internal const val PREVIEW_SIDE = 192
private const val PAGE_QUALITY = 94

/** Only the metadata-free copy lives until the user approves this particular selection. */
internal class UploadPhoto(
    val jpeg: File,
    val preview: Bitmap,
    val width: Int,
    val height: Int,
    val edits: PhotoEdits = PhotoEdits(),
    val storedBytes: Long = jpeg.length(),
) {
    // A cache entry can be evicted while the page preview is still visible.
    fun requireComplete() {
        if (storedBytes <= 0 || jpeg.length() != storedBytes) throw UploadFailure(UploadProblem.Unreadable)
    }
}

internal enum class UploadProblem {
    Unreadable, TooSmall, InputLimit, PageLimit, PickerUnavailable, SizeLimit, Processing, Timeout, DocumentLimit,
    CameraUnavailable, CameraEmpty,
}

internal class UploadFailure(val problem: UploadProblem) : IOException()

/** Bound bytes even for non-seekable/size-less providers. No provider names become paths. */
internal fun importUploadPhoto(
    source: InputStream,
    directory: File,
    checkpoint: () -> Unit = {},
): UploadPhoto {
    val scratch = File.createTempFile("input-", ".bin", directory)
    return try {
        copyLocalPhoto(source, scratch, checkpoint)
        checkpoint()
        normalizeUploadPhoto(scratch, directory)
    } finally {
        scratch.delete()
    }
}

private fun copyLocalPhoto(source: InputStream, scratch: File, checkpoint: () -> Unit) {
    scratch.outputStream().use { output ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var left = MAX_INPUT_BYTES
        while (true) {
            checkpoint()
            val size = source.read(buffer)
            if (size == -1) break
            if (size <= 0 || size > left) throw UploadFailure(UploadProblem.InputLimit)
            output.write(buffer, 0, size)
            left -= size
        }
    }
}

internal fun uploadSampleSize(width: Int, height: Int): Int {
    var sample = 1
    fun pixels(length: Int) = (length + sample - 1L) / sample
    while (pixels(width) * pixels(height) > MAX_DECODED_PIXELS) sample *= 2
    return sample
}

private fun normalizeUploadPhoto(source: File, directory: File): UploadPhoto {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    source.inputStream().buffered().use { BitmapFactory.decodeStream(it, null, options) }
    val width = options.outWidth
    val height = options.outHeight
    val problem = when {
        width <= 0 || height <= 0 -> UploadProblem.Unreadable
        maxOf(width, height) > MAX_SIDE -> UploadProblem.InputLimit
        minOf(width, height) < MIN_SHORT_SIDE || maxOf(width, height) < MIN_LONG_SIDE -> UploadProblem.TooSmall
        else -> null
    }
    if (problem != null) throw UploadFailure(problem)
    options.inSampleSize = uploadSampleSize(width, height)
    options.inJustDecodeBounds = false
    val orientation = ExifInterface(source.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
    val decoded = source.inputStream().buffered().use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw UploadFailure(UploadProblem.Unreadable)
    val normalized = try {
        orientPhoto(decoded, orientation)
    } finally {
        decoded.recycle()
    }
    return try {
        savePhoto(normalized, directory)
    } finally {
        normalized.recycle()
    }
}

private fun savePhoto(bitmap: Bitmap, directory: File): UploadPhoto {
    if (minOf(bitmap.width, bitmap.height) < MIN_SHORT_SIDE) throw UploadFailure(UploadProblem.TooSmall)
    val preview = bitmap.fitWithin(PREVIEW_SIDE)
    val jpeg = File.createTempFile("page-", ".jpg", directory)
    var complete = false
    return try {
        bitmap.saveJpeg(jpeg, PAGE_QUALITY)
        complete = true
        UploadPhoto(jpeg, preview, bitmap.width, bitmap.height)
    } finally {
        if (!complete) jpeg.delete()
    }
}

internal fun Bitmap.saveJpeg(file: File, quality: Int) {
    val saved = file.outputStream().buffered().use { compress(Bitmap.CompressFormat.JPEG, quality, it) }
    if (!saved || file.length() <= 0) throw UploadFailure(UploadProblem.Processing)
}

internal fun Bitmap.fitWithin(edge: Int): Bitmap {
    val scale = minOf(1f, edge.toFloat() / maxOf(width, height))
    return Bitmap.createScaledBitmap(this, (width * scale).toInt(), (height * scale).toInt(), true)
}

private fun orientPhoto(source: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setScale(-1f, -1f)
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(QUARTER_TURN)
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-QUARTER_TURN)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(QUARTER_TURN); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(QUARTER_TURN); postScale(1f, -1f) }
        }
        val scale = minOf(1f, MAX_PAGE_SIDE.toFloat() / maxOf(source.width, source.height))
        postScale(scale, scale)
    }
    val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
    matrix.mapRect(bounds)
    matrix.postTranslate(-bounds.left, -bounds.top)
    val target = Bitmap.createBitmap(bounds.width().toInt(), bounds.height().toInt(), Bitmap.Config.ARGB_8888)
    Canvas(target).apply {
        drawColor(Color.WHITE)
        drawBitmap(source, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
    }
    return target
}

private const val QUARTER_TURN = 90f
