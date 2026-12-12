package dev.junta.firmamobile.ui.docintel

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.docintel.DocumentReading
import dev.junta.firmamobile.docintel.OfficialDocumentIntelligence
import dev.junta.firmamobile.docintel.OfficialPdfSource
import dev.junta.firmamobile.docintel.PdfRead
import dev.junta.firmamobile.ui.JuntaFieldShape

/** Expand in the existing secure scroll surface. Do not stack dialogs or persist document state. */
@Composable
internal fun DocumentIntelligenceSheet(source: OfficialPdfSource?) {
    if (source == null) return
    key(source) {
        var expanded by remember { mutableStateOf(false) }
        if (expanded) {
            DocumentReadingPanel(source, onDismiss = { expanded = false })
        } else {
            OutlinedButton(
                modifier = docAction("docintel-entry"),
                onClick = { expanded = true },
                shape = JuntaFieldShape,
            ) {
                Text(stringResource(R.string.docintel_entry))
            }
        }
    }
}

@Composable
private fun DocumentReadingPanel(source: OfficialPdfSource, onDismiss: () -> Unit) {
    var result by remember(source) { mutableStateOf<DocumentReading?>(null) }
    val header = remember { BringIntoViewRequester() }
    LaunchedEffect(source) { result = OfficialDocumentIntelligence.read(source) }
    OutlinedCard(shape = JuntaFieldShape, modifier = Modifier.fillMaxWidth().testTag("docintel-panel")) {
        Column(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.docintel_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.bringIntoViewRequester(header).semantics { heading() },
            )
            TextButton(onClick = onDismiss, modifier = docAction("docintel-close")) {
                Text(stringResource(if (result == null) R.string.docintel_cancel else R.string.docintel_close))
            }
            Text(stringResource(R.string.docintel_privacy), style = MaterialTheme.typography.bodySmall)
            when (val reading = result) {
                null -> DocNotice(R.string.docintel_reading, "docintel-reading")
                is DocumentReading.Unavailable -> DocNotice(refusal(reading.reason), "docintel-unavailable")
                is DocumentReading.Summary -> DocumentFindings(reading)
            }
        }
    }
    LaunchedEffect(header) { header.bringIntoView() }
}

@StringRes
private fun refusal(reason: PdfRead.Refusal): Int = when (reason) {
    PdfRead.Refusal.NO_TEXT -> R.string.docintel_no_text
    PdfRead.Refusal.ENCRYPTED -> R.string.docintel_encrypted
    PdfRead.Refusal.LIMIT -> R.string.docintel_limit
    PdfRead.Refusal.TIMEOUT -> R.string.docintel_timeout
    PdfRead.Refusal.READ_FAILED, PdfRead.Refusal.UNSUPPORTED -> R.string.docintel_unavailable
}

internal fun docAction(tag: String): Modifier =
    Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag)

@Composable
internal fun DocNotice(@StringRes message: Int, tag: String) {
    Text(
        stringResource(message),
        modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium,
    )
}
