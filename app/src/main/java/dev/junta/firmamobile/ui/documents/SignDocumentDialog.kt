package dev.junta.firmamobile.ui.documents

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.JuntaFirmaApplication
import dev.junta.firmamobile.R
import dev.junta.firmamobile.afirma.servlet.NativePadesVisiblePlacement
import dev.junta.firmamobile.certificate.CertificateSession
import dev.junta.firmamobile.pdfcompress.PdfCompression
import dev.junta.firmamobile.pdfcompress.PdfCompressor
import dev.junta.firmamobile.pdfcompress.PdfUploadLimit
import dev.junta.firmamobile.shareintake.SharedDocument
import dev.junta.firmamobile.signing.share.GrantedShareResolver
import dev.junta.firmamobile.signing.share.ShareSignRequest
import dev.junta.firmamobile.ui.LocalSigningOpenDocument
import dev.junta.firmamobile.ui.localFileSigningEntry
import dev.junta.firmamobile.ui.pdfPreview
import dev.junta.firmamobile.ui.rememberConsentArmed
import kotlinx.coroutines.launch

private val actionSize = Modifier.fillMaxWidth().heightIn(min = 48.dp)

private class SigningDesk(
    val work: DocumentWork,
    val session: CertificateSession,
    val context: Context,
) {
    private val generation = session.currentGeneration()
    var review by mutableStateOf<DocumentApproval?>(null)
    var signed by mutableStateOf<SignedCopy?>(null)
    var placement by mutableStateOf<NativePadesVisiblePlacement?>(null)
    var consumed by mutableStateOf(false)
    var editing by mutableStateOf(false)

    fun prepare(read: suspend () -> DocumentFile) {
        work.run({ reviewFile(read) }) {
            work.release(review)
            placement = null
            review = work.retain(it)
        }
    }

    private suspend fun reviewFile(read: suspend () -> DocumentFile): DocumentApproval {
        val file = read()
        var handedOff = false
        return try {
            val pages = context.reviewPages(file.bytes)
            val snapshot = checkNotNull(session.signingSnapshot())
            try {
                check(snapshot.generation == generation)
                DocumentApproval(session, file, snapshot, pages).also { handedOff = true }
            } finally {
                if (!handedOff) snapshot.close()
            }
        } finally {
            if (!handedOff) file.close()
        }
    }

    fun sign(displayed: DocumentApproval, stamp: NativePadesVisiblePlacement?) {
        val current = review === displayed && placement == stamp && !editing
        if (work.busy || consumed || !current) return
        consumed = true
        work.run({ displayed.sign(stamp) }) {
            displayed.authorize()
            signed = work.retain(it)
        }
    }
}

@Composable
internal fun SignDocumentDialog(
    shared: ShareSignRequest?,
    feedback: DocumentFeedback,
    close: () -> Unit,
    completed: () -> Unit,
) {
    val context = LocalContext.current
    val session = (context.applicationContext as JuntaFirmaApplication).certificateSession
    val work = rememberDocumentWork()
    val desk = remember(work) { SigningDesk(work, session, context) }
    val scope = rememberCoroutineScope()
    DisposableEffect(desk) {
        val observer = session.observeGeneration(session.currentGeneration()) { scope.launch { close() } }
        onDispose {
            desk.review?.revoke()
            observer.close()
        }
    }
    LaunchedEffect(desk.signed) { if (desk.signed != null) completed() }
    DocumentWindow(R.string.dv_sign, work, close, desk.signed ?: desk.review) {
        val reviewed = desk.review
        val signed = desk.signed
        when {
            signed != null && reviewed != null ->
                SignedDocument(signed, reviewed, work, feedback.reduceMotion, feedback.onStamp)
            reviewed != null -> ConfirmDocument(desk, reviewed)
            shared != null -> IncomingDocument(desk, shared)
            else -> SelectDocument(desk)
        }
    }
}

@Composable
private fun SelectDocument(desk: SigningDesk) {
    var pending by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(LocalSigningOpenDocument) { uri ->
        if (pending && uri != null) desk.prepare { selectFiles(desk.context, listOf(uri), 1..1).single() }
        pending = false
    }
    Text(stringResource(R.string.dv_sign_scope))
    Button(
        modifier = actionSize,
        onClick = {
            pending = true
            runCatching { pick.launch(arrayOf(PDF_TYPE)) }.onFailure {
                pending = false
                desk.work.notice = R.string.dv_unavailable
            }
        },
        enabled = !pending && !desk.work.busy,
    ) { Text(stringResource(R.string.dv_pick_pdf)) }
    if (!pending && !desk.work.busy) localFileSigningEntry(unlocked = true)
}

@Composable
private fun IncomingDocument(desk: SigningDesk, request: ShareSignRequest) {
    val resolver = remember(request) { GrantedShareResolver(desk.context) }
    var incoming by remember(request) { mutableStateOf<SharedDocument?>(null) }
    LaunchedEffect(request) {
        desk.work.run({ checkNotNull(request.review(resolver)) }) { incoming = it }
    }
    Text(stringResource(R.string.dv_shared))
    incoming?.let { document ->
        Text(document.name)
        Text(stringResource(R.string.signing_document_bytes, document.size))
        val armed = rememberConsentArmed(document)
        Button(
            modifier = actionSize,
            onClick = {
                desk.prepare {
                    val bytes = checkNotNull(document.readConfirmed(resolver))
                    DocumentFile(Uri.parse(request.uri), document.name, bytes)
                }
            },
            enabled = armed && !desk.work.busy,
        ) { Text(stringResource(R.string.dv_review)) }
    }
}

@Composable
private fun ConfirmDocument(desk: SigningDesk, review: DocumentApproval) {
    val stamp = desk.placement
    val armed = rememberConsentArmed(Triple(review, stamp, desk.editing))
    val active = !desk.work.busy && !desk.consumed
    Text(review.file.name)
    Text(stringResource(R.string.signing_certificate, review.owner))
    Text(stringResource(R.string.signing_document_bytes, review.file.bytes.size))
    Text(stringResource(R.string.signing_document_sha256, review.digest))
    Text(review.pages)
    if (!desk.editing) pdfPreview(review.preview)
    if (review.permittedSize) {
        StampAction(desk, review, active)
        Text(stringResource(R.string.dv_sign_scope))
        Button(
            modifier = actionSize,
            onClick = { desk.sign(review, stamp) },
            enabled = armed && active && !desk.editing,
        ) { Text(stringResource(R.string.signing_confirm)) }
    } else {
        Text(stringResource(R.string.dv_oversize))
    }
    val limit = PdfUploadLimit.MB_2
    if (!limit.fits(review.file.bytes.size)) {
        TextButton(
            modifier = actionSize,
            enabled = active && !desk.editing,
            onClick = {
                desk.prepare {
                    val result = PdfCompressor.compress(review.file.bytes, limit)
                    check(result is PdfCompression.Copy)
                    DocumentFile(review.file.uri, "compacto.pdf", result.bytes)
                }
            },
        ) { Text(stringResource(R.string.dv_prepare)) }
    }
}

@Composable
private fun StampAction(desk: SigningDesk, review: DocumentApproval, enabled: Boolean) {
    TextButton(modifier = actionSize, onClick = { desk.editing = true }, enabled = enabled) {
        Text(stringResource(R.string.dv_stamp))
    }
    desk.placement?.let { stamp ->
        Text(stringResource(R.string.dv_on_page, stamp.page))
        TextButton(modifier = actionSize, enabled = enabled, onClick = { desk.placement = null }) {
            Text(stringResource(R.string.dv_remove))
        }
    }
    if (desk.editing) StampEditor(
        review = review,
        dismiss = { desk.editing = false },
        apply = {
            desk.placement = it
            desk.editing = false
        },
    )
}
