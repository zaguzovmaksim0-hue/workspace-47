package dev.junta.firmamobile.ui.documents

import android.net.Uri
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import dev.junta.firmamobile.ui.pdfPreviewSession
import dev.junta.firmamobile.ui.polish.CryptoStampMetadata
import dev.junta.firmamobile.ui.polish.CryptoStampSuccessOverlay
import dev.junta.firmamobile.ui.stamp.NativePlacementResult
import dev.junta.firmamobile.ui.stamp.PdfStampPlacementSheet
import dev.junta.firmamobile.ui.stamp.PdfStampPreviewInfo
import dev.junta.firmamobile.ui.stamp.PdfStampSheetCallbacks
import dev.junta.firmamobile.ui.stamp.StampPageReview
import dev.junta.firmamobile.ui.stamp.stampPage
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext

@Composable
internal fun StampEditor(
    review: DocumentApproval,
    dismiss: () -> Unit,
    apply: (NativePadesVisiblePlacement) -> Unit,
) {
    val context = LocalContext.current
    var page by remember(review) { mutableStateOf(0) }
    var rendered by remember(review, page) { mutableStateOf<StampPageReview?>(null) }
    var failed by remember(review, page) { mutableStateOf(false) }
    LaunchedEffect(review, page) {
        val position = page
        val session = pdfPreviewSession(context, review.preview)
        try {
            val image = session.read(position)
            val info = PdfStampPreviewInfo(review.owner, "", "")
            rendered = withContext(Dispatchers.IO) {
                review.preview.withBytes { stampPage(it, review.digest, position, image, info) }
            }
        } catch (_: TimeoutCancellationException) {
            failed = true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } catch (_: StackOverflowError) {
            failed = true
        } catch (_: OutOfMemoryError) {
            failed = true
        } finally {
            session.close()
        }
    }
    val view = rendered
    if (view == null) {
        Text(stringResource(if (failed) R.string.dv_unavailable else R.string.dv_loading))
        TextButton(onClick = dismiss, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.cancel))
        }
    } else {
        var current by remember(view) { mutableStateOf(view.initial) }
        val callbacks = PdfStampSheetCallbacks(
            onStateChange = { if (it.pageIndex == page) current = it else page = it.pageIndex },
            onConfirm = { state, _ ->
                val result = state.toNativePadesVisiblePlacement()
                if (state == current && result is NativePlacementResult.Valid) apply(result.placement)
            },
            onCancel = dismiss,
            suggestion = view.suggestion,
        )
        PdfStampPlacementSheet(current, view.snapshot, callbacks)
    }
}

private class Receipt(val value: Pair<DocumentArtifact, String>) : Closeable {
    override fun close() = value.first.close()
}

@Composable
internal fun SignedDocument(
    signed: SignedCopy,
    reviewed: DocumentApproval,
    work: DocumentWork,
    reduceMotion: Boolean,
    onStamp: () -> Unit,
) {
    val context = LocalContext.current
    val metadata = remember(signed) {
        with(signed.metadata) { CryptoStampMetadata(signedFileName, signedAtUtcIso, sha256Hex) }
    }
    var receipt by remember(signed) { mutableStateOf<Receipt?>(null) }
    var saved by remember(signed) { mutableStateOf<Uri?>(null) }
    CryptoStampSuccessOverlay(metadata, reduceMotion = reduceMotion, onStamp = onStamp)
    val original = reviewed.file.uri
    if (saved == null) {
        ExportDocument(signed.output, listOf(original), work, authorize = reviewed::authorize) { saved = it }
    } else {
        DocumentNote(stringResource(R.string.dv_receipt_scope))
        val ready = receipt
        if (ready == null) {
            TextButton(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                enabled = !work.busy,
                onClick = {
                    work.run({
                        reviewed.authorize()
                        Receipt(signed.localReceipt(context))
                    }) { receipt = work.retain(it) }
                },
            ) { Text(stringResource(R.string.dv_receipt)) }
        } else {
            Text(stringResource(R.string.signing_document_sha256, ready.value.second))
            ExportDocument(ready.value.first, listOfNotNull(original, saved), work, authorize = reviewed::authorize)
        }
    }
}
