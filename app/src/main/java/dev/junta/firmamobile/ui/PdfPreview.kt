package dev.junta.firmamobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.junta.firmamobile.R
import dev.junta.firmamobile.signing.PdfPreviewLimits
import dev.junta.firmamobile.signing.PdfPreviewSource
import java.io.Closeable
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private val previewRenderer = Semaphore(1)
private class PreviewImage(val bitmap: Bitmap, val pageCount: Int)

@Composable
internal fun pdfPreview(source: PdfPreviewSource?) {
    if (source == null) {
        Text(stringResource(R.string.pdf_preview_unavailable), Modifier.testTag("pdf-preview-unavailable"))
        return
    }
    val context = LocalContext.current
    var requested by remember(source) { mutableStateOf(false) }
    var image by remember(source) { mutableStateOf<PreviewImage?>(null) }
    var failed by remember(source) { mutableStateOf(false) }
    DisposableEffect(source) {
        onDispose { image?.bitmap?.recycle(); image = null }
    }
    if (requested) {
        LaunchedEffect(source) {
            try {
                renderPreview(context, source) { image = it }
            } catch (_: TimeoutCancellationException) {
                failed = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failed = true
            } catch (_: OutOfMemoryError) {
                // The bounded thumbnail is optional, even on a device already under memory pressure.
                failed = true
            }
        }
        val rendered = image
        when {
            failed -> Text(stringResource(R.string.pdf_preview_failed), Modifier.testTag("pdf-preview-failed"))
            rendered == null -> Text(stringResource(R.string.pdf_preview_loading))
            else -> {
                Text(stringResource(R.string.pdf_preview_pages, rendered.pageCount))
                Image(
                    bitmap = rendered.bitmap.asImageBitmap(),
                    contentDescription = stringResource(R.string.pdf_preview_description),
                    modifier = Modifier.fillMaxWidth().testTag("pdf-preview-image"),
                )
            }
        }
    } else {
        TextButton(onClick = { requested = true }, modifier = Modifier.testTag("pdf-preview-show")) {
            Text(stringResource(R.string.pdf_preview_show))
        }
    }
}

private suspend fun renderPreview(context: Context, source: PdfPreviewSource, publish: (PreviewImage) -> Unit) {
    var bitmap: Bitmap? = null
    var published = false
    try {
        val pageCount = withTimeout(PdfPreviewLimits.TIMEOUT_MS) {
            previewRenderer.withPermit {
                withContext(Dispatchers.IO) {
                    renderPreviewFile(context, source) { bitmap = it }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        publish(PreviewImage(checkNotNull(bitmap), pageCount))
        published = true
    } finally { if (!published) bitmap?.recycle() }
}

private suspend fun renderPreviewFile(context: Context, source: PdfPreviewSource, own: (Bitmap) -> Unit): Int {
    currentCoroutineContext().ensureActive()
    val file = File.createTempFile("pdf-preview-", ".tmp", context.cacheDir)
    try {
        source.withBytes { bytes ->
            require(PdfPreviewBudget.acceptsBytes(bytes.size))
            file.outputStream().use { it.write(bytes) }
        }
        currentCoroutineContext().ensureActive()
        return openPrivateRenderer(file).use { renderer ->
            val count = renderer.pageCount
            require(PdfPreviewBudget.acceptsPages(count))
            currentCoroutineContext().ensureActive()
            renderer.openPage(0).use { page ->
                val (width, height) = PdfPreviewBudget.dimensions(page.width, page.height)
                val target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                own(target)
                target.eraseColor(Color.WHITE)
                // Cancellation is checked around native work, not a hard PDFium deadline.
                page.render(target, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
            currentCoroutineContext().ensureActive()
            count
        }
    } finally {
        // Already unlinked on the normal path; best-effort cleanup must not mask cancellation/parser failure.
        file.delete()
    }
}

private fun openPrivateRenderer(file: File): PdfRenderer {
    val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    var transferred = false
    // use() preserves the primary error if closing after a failed construction also fails.
    return Closeable { if (!transferred) descriptor.close() }.use {
        Files.delete(file.toPath())
        PdfRenderer(descriptor).also { transferred = true }
    }
}

/** Limits apply only to the optional preview. Refusing a thumbnail never changes the signed document. */
internal object PdfPreviewBudget {
    const val MAX_INPUT_BYTES = 8 * 1024 * 1024
    const val MAX_PAGES = 2_000
    const val MAX_PAGE_POINTS = 14_400 // 200 inches at 72 points/inch.

    fun acceptsBytes(size: Int): Boolean = size in 1..MAX_INPUT_BYTES

    fun acceptsPages(count: Int): Boolean = count in 1..MAX_PAGES

    fun dimensions(width: Int, height: Int): Pair<Int, Int> {
        require(width in 1..MAX_PAGE_POINTS && height in 1..MAX_PAGE_POINTS)
        val (w, h) = PdfPreviewLimits.dimensions(width, height)
        return minOf(w, width) to minOf(h, height)
    }
}
