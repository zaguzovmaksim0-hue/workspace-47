package dev.junta.firmamobile.ui.documents

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.pdfcompress.PdfUploadLimit
import dev.junta.firmamobile.ui.LocalSigningOpenDocument
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.cobrePress
import java.io.Closeable

private const val MAX_TEXT = 4096

private object PickSeveral : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

private class SelectedFiles(original: List<DocumentFile>) : Closeable {
    var files by mutableStateOf(original)
        private set

    fun earlier(index: Int) {
        if (index in 1..files.lastIndex) {
            files = files.toMutableList().apply { add(index - 1, removeAt(index)) }
        }
    }

    override fun close() = files.forEach(DocumentFile::close)
}

@Composable
internal fun DocumentToolWindow(action: DocumentAction, close: () -> Unit) {
    val context = LocalContext.current
    val work = rememberDocumentWork()
    var selected by remember { mutableStateOf<SelectedFiles?>(null) }
    var text by remember { mutableStateOf("") }
    var limit by remember { mutableStateOf(PdfUploadLimit.MB_2) }
    var report by remember { mutableStateOf<ToolReport?>(null) }
    val files = selected?.files.orEmpty()
    DocumentWindow(action.title, work, close, report) {
        val result = report
        if (result == null) {
            ToolInstructions(action)
            action.field?.let {
                OutlinedTextField(
                    value = text,
                    onValueChange = { value -> if (value.length <= MAX_TEXT) text = value },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !work.busy,
                    label = { Text(stringResource(it)) },
                    singleLine = action != DocumentAction.ACTIVITY,
                )
            }
            if (action == DocumentAction.COMPRESS) LimitPicker(limit, work.busy) { limit = it }
            if (action.slots.last > 0) {
                selected?.let { SelectionOrder(action, it, work.busy) }
                ToolInput(action, work) { replacement ->
                    work.release(selected)
                    selected = work.retain(replacement)
                }
            }
            Button(
                colors = documentButtonColors(),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).cobrePress(),
                enabled = files.size in action.slots && (action.field == null || text.isNotBlank()) && !work.busy,
                onClick = {
                    val task = DocumentTask(action, files, text, limit)
                    work.run({ context.runTool(task) }) { report = work.retain(it) }
                },
            ) { Text(stringResource(R.string.dv_run)) }
        } else {
            DocumentResult(result, files, work) {
                work.release(result)
                report = work.retain(it)
            }
        }
    }
}

@Composable
private fun SelectionOrder(action: DocumentAction, selection: SelectedFiles, busy: Boolean) {
    selection.files.forEachIndexed { index, file ->
        Text("${index + 1} · ${file.name}")
        if (index > 0 && action.slots.first > 1) {
            TextButton(
                enabled = !busy,
                onClick = { selection.earlier(index) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("${index + 1} · ${stringResource(R.string.browser_upload_smart_earlier)}")
            }
        }
    }
}

@Composable
private fun ToolInstructions(action: DocumentAction) {
    val label = when (action) {
        DocumentAction.COORDINATE -> R.string.dv_route_hint
        DocumentAction.COMPARE -> R.string.dv_order
        DocumentAction.TIMESTAMP -> R.string.dv_token_hint
        DocumentAction.PROTECTED_COPY -> R.string.dv_copy_hint
        DocumentAction.ZIP -> R.string.dv_archive_hint
        DocumentAction.FIND -> R.string.dv_find_hint
        DocumentAction.CERTIFICATE -> R.string.dv_cert_hint
        else -> R.string.dv_local
    }
    DocumentNote(stringResource(label))
}

@Composable
private fun ToolInput(action: DocumentAction, work: DocumentWork, ready: (SelectedFiles) -> Unit) {
    val context = LocalContext.current
    var awaiting by remember { mutableStateOf(false) }
    val pick: (List<Uri>) -> Unit = { uris ->
        if (awaiting && uris.isNotEmpty()) {
            val onlyNames = action == DocumentAction.FIND
            work.run({ SelectedFiles(selectFiles(context, uris, action.slots, onlyNames)) }, ready)
        }
        awaiting = false
    }
    val one = rememberLauncherForActivityResult(LocalSigningOpenDocument) { pick(listOfNotNull(it)) }
    val many = rememberLauncherForActivityResult(PickSeveral, pick)
    OutlinedButton(
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).cobrePress(),
        onClick = {
            if (!awaiting && !work.busy) {
                awaiting = true
                runCatching {
                    if (action.slots.last == 1) one.launch(arrayOf(action.mime)) else many.launch(arrayOf(action.mime))
                }.onFailure {
                    awaiting = false
                    work.notice = R.string.dv_unavailable
                }
            }
        },
        enabled = !awaiting && !work.busy,
    ) { Text(stringResource(R.string.dv_select, action.slots.last)) }
}

@Composable
internal fun LimitPicker(selected: PdfUploadLimit, busy: Boolean, onChange: (PdfUploadLimit) -> Unit) {
    PdfUploadLimit.entries.forEach { threshold ->
        FilterChip(
            selected = threshold == selected,
            shape = RoundedCornerShape(16.dp),
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = Firma.accentSoft,
                selectedLabelColor = Firma.accentText,
            ),
            enabled = !busy,
            onClick = { onChange(threshold) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            label = { Text(stringResource(R.string.dv_limit, threshold.exclusiveBytes)) },
        )
    }
}

@Composable
private fun DocumentResult(
    result: ToolReport,
    files: List<DocumentFile>,
    work: DocumentWork,
    updated: (ToolReport) -> Unit,
) {
    Text(result.summary, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    result.output?.let { ExportDocument(it, files.map { file -> file.uri }, work) }
    result.acknowledgements?.let { route ->
        val context = LocalContext.current
        var awaiting by remember(result) { mutableStateOf(false) }
        val pick = rememberLauncherForActivityResult(LocalSigningOpenDocument) { uri ->
            if (awaiting && uri != null) {
                work.run({
                    selectFiles(context, listOf(uri), 1..1).single().use { route.next(context, it.bytes) }
                }, updated)
            }
            awaiting = false
        }
        TextButton(
            onClick = {
                if (!awaiting && !work.busy) {
                    awaiting = true
                    runCatching { pick.launch(arrayOf("*/*")) }.onFailure {
                        awaiting = false
                        work.notice = R.string.dv_unavailable
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = !awaiting && !work.busy,
        ) { Text(stringResource(R.string.dv_reply)) }
    }
}
