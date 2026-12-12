package dev.junta.firmamobile.browser.upload

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.roundToInt

internal const val MAX_TRIM_PERCENT = 25
private const val WHOLE_PAGE = 100
private const val TURNS_PER_CIRCLE = 4
private const val QUARTER_DEGREES = 90f
private const val INK_CONTRAST = 3f
private const val MID_GRAY = 128f

internal enum class PageEdge { Left, Top, Right, Bottom }

/** Percentages follow the currently displayed edges, including when the user turns the page. */
internal data class PageMargins(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0) {
    init {
        require(listOf(left, top, right, bottom).all { it in 0..MAX_TRIM_PERCENT })
    }

    fun turned() = PageMargins(bottom, left, top, right)

    operator fun get(edge: PageEdge): Int = when (edge) {
        PageEdge.Left -> left
        PageEdge.Top -> top
        PageEdge.Right -> right
        PageEdge.Bottom -> bottom
    }

    fun adjusted(edge: PageEdge, amount: Int): PageMargins = when (edge) {
        PageEdge.Left -> copy(left = amount)
        PageEdge.Top -> copy(top = amount)
        PageEdge.Right -> copy(right = amount)
        PageEdge.Bottom -> copy(bottom = amount)
    }
}

/** A single transform for the editor, the ordered thumbnails and every PDF encoding attempt. */
internal data class PhotoEdits(
    val turns: Int = 0,
    val margins: PageMargins = PageMargins(),
    val contrast: Boolean = false,
) {
    fun turned() = copy(turns = (turns + 1) % TURNS_PER_CIRCLE, margins = margins.turned())

    fun bounds(width: Int, height: Int): Rect {
        val w = if (turns % 2 == 0) width else height
        val h = if (turns % 2 == 0) height else width
        return Rect(
            w * margins.left / WHOLE_PAGE,
            h * margins.top / WHOLE_PAGE,
            w - w * margins.right / WHOLE_PAGE,
            h - h * margins.bottom / WHOLE_PAGE,
        )
    }

    fun render(source: Bitmap, edge: Int): Bitmap {
        val rect = bounds(source.width, source.height)
        val scale = minOf(1f, edge.toFloat() / maxOf(rect.width(), rect.height()))
        val result = Bitmap.createBitmap(
            (rect.width() * scale).roundToInt(),
            (rect.height() * scale).roundToInt(),
            Bitmap.Config.ARGB_8888,
        )
        draw(Canvas(result), source, result.width.toFloat(), result.height.toFloat())
        return result
    }

    fun draw(canvas: Canvas, source: Bitmap, width: Float, height: Float) {
        val crop = bounds(source.width, source.height)
        val scale = minOf(width / crop.width(), height / crop.height())
        val left = (width - crop.width() * scale) / 2
        val top = (height - crop.height() * scale) / 2
        val transform = Matrix().apply {
            setRotate(turns * QUARTER_DEGREES)
            val rotated = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
            mapRect(rotated)
            postTranslate(-rotated.left - crop.left, -rotated.top - crop.top)
            postScale(scale, scale)
            postTranslate(left, top)
        }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (contrast) paint.colorFilter = blackAndWhite()
        val save = canvas.save()
        canvas.clipRect(left, top, width - left, height - top)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(source, transform, paint)
        canvas.restoreToCount(save)
    }
}

private fun blackAndWhite(): ColorMatrixColorFilter {
    val shift = MID_GRAY * (1f - INK_CONTRAST)
    val matrix = ColorMatrix().apply {
        setSaturation(0f)
        postConcat(ColorMatrix(floatArrayOf(
            INK_CONTRAST, 0f, 0f, 0f, shift,
            0f, INK_CONTRAST, 0f, 0f, shift,
            0f, 0f, INK_CONTRAST, 0f, shift,
            0f, 0f, 0f, 1f, 0f,
        )))
    }
    return ColorMatrixColorFilter(matrix)
}
