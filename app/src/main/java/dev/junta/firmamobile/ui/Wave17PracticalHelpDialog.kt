package dev.junta.firmamobile.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaPaper

private data class HelpTopic(val id: String, val title: Int, val body: Int)

private val practicalHelpTopics = listOf(
    HelpTopic("identify", R.string.wave17_help_identify_title, R.string.wave17_help_identify_body),
    HelpTopic("autofirma", R.string.wave17_help_autofirma_title, R.string.wave17_help_autofirma_body),
    HelpTopic("receipts", R.string.wave17_help_receipts_title, R.string.wave17_help_receipts_body),
    HelpTopic("offline", R.string.wave17_help_offline_title, R.string.wave17_help_offline_body),
)

@Composable
internal fun Wave17PracticalHelpLink() {
    var visible by remember { mutableStateOf(false) }
    if (visible) Wave17PracticalHelpDialog(onDismiss = { visible = false })
    TextButton(
        onClick = { visible = true },
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("home-practical-help-button"),
    ) {
        Text(stringResource(R.string.wave17_help_link), color = JuntaInk)
    }
}

/** Purely local help: the only event is dismissing this window. */
@Composable
internal fun Wave17PracticalHelpDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize().testTag("wave17-practical-help-dialog"), color = JuntaPaper) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(
                    modifier = Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth()
                        .verticalScroll(rememberScrollState()).padding(20.dp)
                        .testTag("wave17-help-scroll"),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Text(
                        stringResource(R.string.wave17_help_link),
                        color = JuntaInk,
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.semantics { heading() },
                    )
                    practicalHelpTopics.forEach { topic -> PracticalHelpTopic(topic) }
                    HorizontalDivider(color = JuntaHairline)
                    Text(
                        stringResource(R.string.wave17_help_disclaimer),
                        color = JuntaMutedInk,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("wave17-help-disclaimer"),
                    )
                }
                HorizontalDivider(color = JuntaHairline)
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp)
                        .heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("wave17-help-close"),
                ) {
                    Text(stringResource(R.string.wave17_help_close), color = JuntaInk)
                }
            }
        }
    }
}

@Composable
private fun PracticalHelpTopic(topic: HelpTopic) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(topic.title),
            color = JuntaInk,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() }.testTag("wave17-help-${topic.id}-title"),
        )
        Text(
            stringResource(topic.body),
            color = JuntaInk,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.testTag("wave17-help-${topic.id}-body"),
        )
    }
}
