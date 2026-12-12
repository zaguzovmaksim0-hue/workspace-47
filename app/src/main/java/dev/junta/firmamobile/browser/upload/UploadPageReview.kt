package dev.junta.firmamobile.browser.upload

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

private const val REVIEW_EDGE = 1100

internal data class PageReview(
    val photo: UploadPhoto,
    val source: Bitmap,
    val position: Int,
    val edits: PhotoEdits = photo.edits,
) {
    val readable: Boolean get() {
        val area = edits.bounds(photo.width, photo.height)
        return minOf(area.width(), area.height()) >= MIN_SHORT_SIDE &&
            maxOf(area.width(), area.height()) >= MIN_LONG_SIDE
    }
}

/** Stage all changes away from the current draft. Only Apply can invalidate that draft. */
internal class UploadPageReview(private val editor: UploadEditor, private val files: UploadFiles) {
    var current by mutableStateOf<PageReview?>(null)
        private set

    fun open(photo: UploadPhoto) {
        val position = editor.state.pages.indexOf(photo)
        if (editor.ready && position >= 0) {
            editor.run({ readForReview(photo) }) { image -> current = PageReview(photo, image, position) }
        }
    }

    fun turn() {
        current?.let { current = it.copy(edits = it.edits.turned()) }
    }

    fun toggleContrast() {
        current?.let { current = it.copy(edits = it.edits.copy(contrast = !it.edits.contrast)) }
    }

    fun trim(edge: PageEdge, percent: Int) {
        val review = current ?: return
        val adjusted = review.edits.margins.adjusted(edge, percent.coerceIn(0, MAX_TRIM_PERCENT))
        current = review.copy(edits = review.edits.copy(margins = adjusted))
    }

    fun move(position: Int) {
        if (position in editor.state.pages.indices) current = current?.copy(position = position)
    }

    fun reset() {
        current?.let {
            current = it.copy(edits = PhotoEdits(), position = editor.state.pages.indexOf(it.photo))
        }
    }

    fun apply() {
        val review = current ?: return
        val pages = editor.state.pages
        val validPage = review.photo in pages && review.position in pages.indices
        if (review.readable && editor.live && validPage) {
            val edited = review.photo.withEdits(review)
            val updated = pages.toMutableList().apply {
                remove(review.photo)
                add(review.position, edited)
            }
            if (pages != updated) editor.state = editor.state.withPages(updated, files)
            close()
        }
    }

    fun close() {
        current = null
    }
}

private fun UploadPhoto.withEdits(review: PageReview): UploadPhoto =
    if (edits == review.edits) this
    else UploadPhoto(jpeg, review.edits.render(review.source, PREVIEW_SIDE), width, height, review.edits, storedBytes)

private fun readForReview(photo: UploadPhoto): Bitmap {
    photo.requireComplete()
    val options = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (maxOf(photo.width, photo.height) / inSampleSize > REVIEW_EDGE) {
            inSampleSize *= 2
        }
    }
    return photo.jpeg.inputStream().buffered().use { BitmapFactory.decodeStream(it, null, options) }
        ?: throw UploadFailure(UploadProblem.Unreadable)
}
