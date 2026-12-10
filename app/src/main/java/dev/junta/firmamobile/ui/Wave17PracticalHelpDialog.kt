package dev.junta.firmamobile.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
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
import kotlin.math.roundToInt

private data class HelpTopic(val id: String, val title: Int, val body: Int, val action: Int)

private val practicalHelpTopics = listOf(
    HelpTopic(
        "identify", R.string.wave17_help_identify_title,
        R.string.wave22_help_identify_steps, R.string.wave22_help_identify_action,
    ),
    HelpTopic(
        "autofirma", R.string.wave17_help_autofirma_title,
        R.string.wave22_help_autofirma_steps, R.string.wave22_help_autofirma_action,
    ),
    HelpTopic(
        "receipts", R.string.wave17_help_receipts_title,
        R.string.wave22_help_receipts_steps, R.string.wave22_help_receipts_action,
    ),
    HelpTopic(
        "offline", R.string.wave17_help_offline_title,
        R.string.wave22_help_offline_steps, R.string.wave22_help_offline_action,
    ),
)

@Composable
internal fun Wave17PracticalHelpLink() {
    var visible by rememberSaveable { mutableStateOf(false) }
    var selectedTopic by rememberSaveable { mutableStateOf<String?>(null) }
    if (visible) {
        Wave17PracticalHelpDialog(
            selectedTopic = selectedTopic,
            onSelect = { selectedTopic = it },
            onDismiss = {
                visible = false
                selectedTopic = null
            },
        )
    }
    TextButton(
        onClick = { visible = true },
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag("home-practical-help-button"),
    ) {
        Text(stringResource(R.string.wave17_help_link), color = JuntaInk)
    }
}

/** Purely local help: topic selection only changes the scroll position. */
@Composable
internal fun Wave17PracticalHelpDialog(
    selectedTopic: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize().testTag("wave17-practical-help-dialog"), color = JuntaPaper) {
            Column(Modifier.safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                PracticalHelpContent(
                    Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth(),
                    selectedTopic,
                    onSelect,
                )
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
private fun PracticalHelpContent(modifier: Modifier, selectedTopic: String?, onSelect: (String) -> Unit) {
    // Pixels belong to the current layout, not the saved Activity state.
    val scroll = remember { ScrollState(0) }
    val offsets = remember { mutableStateMapOf<String, Int>() }
    var jumpRequest by remember { mutableIntStateOf(0) }
    val anchor = selectedTopic?.let { offsets[it] }
    LaunchedEffect(selectedTopic, anchor, jumpRequest) {
        if (anchor != null) scroll.scrollTo(anchor)
    }
    Column(
        modifier = modifier.verticalScroll(scroll).padding(20.dp).testTag("wave17-help-scroll"),
    ) {
        // All anchors share this unscrolled content coordinate space, even with large text.
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(
                stringResource(R.string.wave17_help_link),
                color = JuntaInk,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            HelpContents { topic ->
                onSelect(topic.id)
                jumpRequest++
            }
            practicalHelpTopics.forEach { topic ->
                PracticalHelpTopic(
                    topic,
                    Modifier.onGloballyPositioned { offsets[topic.id] = it.positionInParent().y.roundToInt() },
                )
            }
            HorizontalDivider(color = JuntaHairline)
            Text(
                stringResource(R.string.wave17_help_disclaimer),
                color = JuntaMutedInk,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("wave17-help-disclaimer"),
            )
        }
    }
}

@Composable
private fun HelpContents(onSelect: (HelpTopic) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.wave22_help_contents),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() },
        )
        practicalHelpTopics.forEach { topic ->
            TextButton(
                onClick = { onSelect(topic) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .testTag("wave22-help-jump-${topic.id}"),
            ) {
                Text(stringResource(topic.action), color = JuntaInk, modifier = Modifier.fillMaxWidth())
            }
        }
        HorizontalDivider(color = JuntaHairline)
    }
}

@Composable
private fun PracticalHelpTopic(topic: HelpTopic, modifier: Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
