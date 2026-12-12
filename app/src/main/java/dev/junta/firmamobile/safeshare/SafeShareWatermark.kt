package dev.junta.firmamobile.safeshare

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Replace the pixels first, on the private raster itself. The subsequent mark can cross even
 * a full-page mask: its halo and ink blend with black, never with the discarded pixels.
 */
internal fun Bitmap.protectPixels(page: SafeSharePage, request: SafeShareRequest) {
    val canvas = Canvas(this)
    canvas.eraseRegions(page, width, height)
    canvas.drawCopyLabel(request)
}

internal fun Canvas.eraseRegions(page: SafeSharePage, rasterWidth: Int, rasterHeight: Int) {
    val mask = Paint().apply { color = Color.BLACK }
    for (region in page.masks) {
        val bounds = region.cover(rasterWidth, rasterHeight)
        drawRect(
            bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), mask,
        )
    }
}

private const val MAX_LINE_CHARS = 26
private const val REFERENCE_SIZE = 100f
private const val WIDTH_FRACTION = 0.78f
private const val HEIGHT_FRACTION = 0.64f
private const val MAX_SIZE_FRACTION = 0.05f
private const val LEADING = 1.22f
private const val OUTLINE = 0.10f
private const val WHITE_HALO = 0xC8FFFFFF
private const val DARK_INK = 0xAA202020

private fun Canvas.drawCopyLabel(request: SafeShareRequest) {
    val lines = listOf("SOLO PARA " + request.recipient, "${request.date} · COPIA NO FIRMADA")
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = REFERENCE_SIZE
        strokeJoin = Paint.Join.ROUND
    }
    val dx = width * WIDTH_FRACTION
    val dy = height * HEIGHT_FRACTION
    val available = hypot(dx, dy)
    val label = if (request.recipient.length <= MAX_LINE_CHARS) lines else {
        listOf("SOLO PARA", request.recipient, lines.last())
    }
    val fitted = REFERENCE_SIZE * available / label.maxOf { paint.measureText(it) }
    paint.textSize = minOf(fitted, minOf(width, height) * MAX_SIZE_FRACTION)
    rotate(-Math.toDegrees(atan2(dy, dx).toDouble()).toFloat(), width / 2f, height / 2f)
    val baseline = (height - paint.ascent() - paint.descent()) / 2f
    val lineHeight = LEADING * paint.textSize
    label.forEachIndexed { i, text ->
        val y = baseline + (i - (label.size - 1) / 2f) * lineHeight
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = paint.textSize * OUTLINE
        paint.color = WHITE_HALO.toInt()
        drawText(text, width / 2f, y, paint)
        paint.style = Paint.Style.FILL
        paint.color = DARK_INK.toInt()
        drawText(text, width / 2f, y, paint)
    }
}
