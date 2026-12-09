package dev.junta.firmamobile.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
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
    var navigation by remember(source) { mutableStateOf(PdfPreviewPagePolicy.initial()) }
    if (requested) {
        Text(stringResource(R.string.pdf_preview_visual_only))
        if (navigation.pageCount > 0) {
            PreviewNavigation(navigation) { navigation = navigation.move(it) }
            if (navigation.pageCount > 1) {
                key(source, navigation.page) {
                    PdfPreviewJumpControls(navigation.pageCount) { input ->
                        val target = navigation.jumpToPage(input)
                        if (target != null) navigation = target
                        target != null
                    }
                }
            }
        }
        key(source, navigation.page, navigation.attempt) {
            PreviewPage(context, source, navigation.page, { navigation = navigation.withPageCount(it) }) {
                navigation = navigation.retry()
            }
        }
    } else {
        TextButton(onClick = { requested = true }, modifier = Modifier.testTag("pdf-preview-show")) {
            Text(stringResource(R.string.pdf_preview_show))
        }
    }
}

@Composable
private fun PreviewNavigation(navigation: PdfPreviewPagePolicy, onMove: (PdfPreviewPageAction) -> Unit) {
    Text(
        stringResource(R.string.pdf_preview_page_indicator, navigation.page + 1, navigation.pageCount),
        Modifier.testTag("pdf-preview-page-indicator"),
    )
    if (navigation.pageCount > 1) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            if (navigation.pageCount > 2) {
                PreviewPageButton("«", R.string.pdf_preview_first, navigation.canGoPrev, "pdf-preview-first") {
                    onMove(PdfPreviewPageAction.FIRST)
                }
            }
            PreviewPageButton("‹", R.string.pdf_preview_previous, navigation.canGoPrev, "pdf-preview-prev") {
                onMove(PdfPreviewPageAction.PREVIOUS)
            }
            PreviewPageButton("›", R.string.pdf_preview_next, navigation.canGoNext, "pdf-preview-next") {
                onMove(PdfPreviewPageAction.NEXT)
            }
            if (navigation.pageCount > 2) {
                PreviewPageButton("»", R.string.pdf_preview_last, navigation.canGoNext, "pdf-preview-last") {
                    onMove(PdfPreviewPageAction.LAST)
                }
            }
        }
    }
}

@Composable
private fun PreviewPageButton(symbol: String, label: Int, enabled: Boolean, tag: String, onClick: () -> Unit) {
    val description = stringResource(label)
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(48.dp).testTag(tag).semantics { contentDescription = description },
    ) {
        Text(symbol)
    }
}

/** Each keyed page/attempt owns exactly one thumbnail; leaving composition cancels and disposes it. */
@Composable
private fun PreviewPage(
    context: Context,
    source: PdfPreviewSource,
    page: Int,
    onPageCount: (Int) -> Unit,
    onRetry: () -> Unit,
) {
    var image by remember { mutableStateOf<PreviewImage?>(null) }
    var failed by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        onDispose { image?.bitmap?.recycle(); image = null }
    }
    LaunchedEffect(Unit) {
        try {
            renderPreview(context, source, page) {
                image = it
                onPageCount(it.pageCount)
            }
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
        failed -> {
            Text(stringResource(R.string.pdf_preview_failed), Modifier.testTag("pdf-preview-failed"))
            TextButton(onClick = onRetry, modifier = Modifier.testTag("pdf-preview-retry")) {
                Text(stringResource(R.string.pdf_preview_retry))
            }
        }
        rendered == null -> Text(stringResource(R.string.pdf_preview_loading))
        else -> Image(
            bitmap = rendered.bitmap.asImageBitmap(),
            contentDescription = stringResource(R.string.pdf_preview_page_description, page + 1),
            modifier = Modifier.fillMaxWidth().testTag("pdf-preview-image"),
        )
    }
}

private suspend fun renderPreview(
    context: Context,
    source: PdfPreviewSource,
    page: Int,
    publish: (PreviewImage) -> Unit,
) {
    var bitmap: Bitmap? = null
    var published = false
    try {
        val pageCount = withTimeout(PdfPreviewLimits.TIMEOUT_MS) {
            previewRenderer.withPermit {
                withContext(Dispatchers.IO) {
                    renderPreviewFile(context, source, page) { bitmap = it }
                }
            }
        }
        currentCoroutineContext().ensureActive()
        publish(PreviewImage(checkNotNull(bitmap), pageCount))
        published = true
    } finally { if (!published) bitmap?.recycle() }
}

private suspend fun renderPreviewFile(
    context: Context,
    source: PdfPreviewSource,
    requestedPage: Int,
    own: (Bitmap) -> Unit,
): Int {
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
            renderer.openPage(requestedPage.coerceIn(0, count - 1)).use { page ->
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
