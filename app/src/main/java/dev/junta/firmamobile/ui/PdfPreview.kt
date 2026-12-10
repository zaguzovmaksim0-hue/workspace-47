package dev.junta.firmamobile.ui

import androidx.compose.foundation.Image
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.signing.PdfPreviewLimits
import dev.junta.firmamobile.signing.PdfPreviewSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val DEFAULT_PREVIEW_ASPECT = 0.75f
private const val MIN_PREVIEW_ASPECT = 0.5f
private const val MAX_PREVIEW_ASPECT = 2f

@Composable
internal fun pdfPreview(source: PdfPreviewSource?) {
    if (source == null) {
        Text(stringResource(R.string.pdf_preview_unavailable), Modifier.testTag("pdf-preview-unavailable"))
        return
    }
    val context = LocalContext.current
    var requested by remember(source) { mutableStateOf(false) }
    var navigation by remember(source) { mutableStateOf(PdfPreviewPagePolicy.initial()) }
    var aspect by remember(source) { mutableStateOf<Float?>(null) }
    if (requested) {
        val session = remember(source, navigation.attempt) { pdfPreviewSession(context.applicationContext, source) }
        LaunchedEffect(session) {
            try { awaitCancellation() } finally { session.close() }
        }
        Text(stringResource(R.string.pdf_preview_visual_only))
        if (navigation.pageCount > 0) {
            PreviewNavigation(navigation) { navigation = navigation.move(it, session.isClosed) }
            if (navigation.pageCount > 1) {
                key(source) {
                    PdfPreviewJumpControls(navigation.pageCount, navigation.page) { input ->
                        val target = navigation.jumpToPage(input, session.isClosed)
                        if (target != null) navigation = target
                        target != null
                    }
                }
            }
        }
        key(source, navigation.page, navigation.attempt) {
            PreviewPage(
                session, navigation.page, aspect ?: DEFAULT_PREVIEW_ASPECT,
                onImage = {
                    if (aspect == null) {
                        aspect = (it.image.width.toFloat() / it.image.height)
                            .coerceIn(MIN_PREVIEW_ASPECT, MAX_PREVIEW_ASPECT)
                    }
                    navigation = navigation.withPageCount(it.pageCount)
                },
                onRetry = { navigation = navigation.retry() },
            )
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
        Modifier.testTag("pdf-preview-page-indicator").semantics { liveRegion = LiveRegionMode.Polite },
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

/** The keyed request owns only its UI state; the session retains reusable thumbnails. */
@Composable
private fun PreviewPage(
    session: PdfPreviewSession<Bitmap>,
    page: Int,
    aspect: Float,
    onImage: (SessionPage<Bitmap>) -> Unit,
    onRetry: () -> Unit,
) {
    var image by remember { mutableStateOf<SessionPage<Bitmap>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            val rendered = session.read(page)
            currentCoroutineContext().ensureActive()
            image = rendered
            onImage(rendered)
        } catch (_: TimeoutCancellationException) {
            failed = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } catch (_: OutOfMemoryError) {
            failed = true
        }
    }
    if (failed) {
        Text(
            stringResource(R.string.pdf_preview_failed),
            Modifier.testTag("pdf-preview-failed").semantics { liveRegion = LiveRegionMode.Polite },
        )
        TextButton(onClick = onRetry, modifier = Modifier.testTag("pdf-preview-retry")) {
            Text(stringResource(R.string.pdf_preview_retry))
        }
    } else {
        Box(Modifier.fillMaxWidth().aspectRatio(aspect), contentAlignment = Alignment.Center) {
            val rendered = image
            if (rendered == null) {
                Text(stringResource(R.string.pdf_preview_loading))
            } else {
                Image(
                    bitmap = rendered.image.asImageBitmap(),
                    contentDescription = stringResource(R.string.pdf_preview_page_description, page + 1),
                    modifier = Modifier.fillMaxSize().testTag("pdf-preview-image"),
                )
            }
        }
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
