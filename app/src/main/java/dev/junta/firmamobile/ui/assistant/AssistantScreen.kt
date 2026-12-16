package dev.junta.firmamobile.ui.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.LocalFirmaColors

/** Only a catalog ID crosses the tab boundary, never an entered value or a destination URL. */
@Composable
internal fun AssistantScreen(onOpenPortal: (String) -> Unit, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf<Topic?>(null) }
    var selected by remember { mutableStateOf<AssistantTool?>(null) }
    var recent by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val focus = LocalFocusManager.current
    val choose: (AssistantTool) -> Unit = { tool ->
        focus.clearFocus()
        recent = rememberTaskId(recent, tool.id)
        selected = tool
    }
    val tools = AssistantToolRegistry.tools
    Box(modifier.fillMaxWidth().imePadding().testTag("assistant"), contentAlignment = Alignment.TopCenter) {
        val scroll = rememberScrollState()
        val search = remember { BringIntoViewRequester() }
        LaunchedEffect(topic, query) {
            if (query.isEmpty()) scroll.scrollTo(0) else search.bringIntoView()
        }
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(S.v15_shell_assistant), Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineLarge, color = JuntaInk,
            )
            AssistantHero {
                TaskSearch(query, Modifier.bringIntoViewRequester(search)) { query = it; topic = null }
            }
            when {
                query.isNotBlank() -> TaskMatches(query, tools, choose) {
                    focus.clearFocus()
                    query = ""
                }
                topic != null -> TopicTasks(requireNotNull(topic), choose) { topic = null }
                else -> {
                    val items = recent.mapNotNull { id -> tools.find { it.id == id } }
                    if (items.isNotEmpty()) TaskList(S.va_recent, items, choose)
                    ExampleTasks(choose)
                    CategoryList {
                        focus.clearFocus()
                        topic = it
                    }
                }
            }
            PrivacyNote()
        }
    }
    selected?.let { tool ->
        key(tool.id) {
            AssistantWizard(tool, onDismiss = { selected = null }) {
                selected = null
                query = ""
                onOpenPortal(tool.portal)
            }
        }
    }
}

@Composable
private fun PrivacyNote() {
    val colors = LocalFirmaColors.current
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_ui_shield), null, Modifier.size(18.dp), tint = colors.statusText)
        Text(stringResource(S.va_private), style = MaterialTheme.typography.bodySmall, color = colors.secondary)
    }
}

@Composable
internal fun SectionTitle(label: Int) {
    Text(
        stringResource(label), Modifier.semantics { heading() }, color = JuntaInk,
        style = MaterialTheme.typography.titleLarge,
    )
}

@Composable
internal fun Muted(label: Int) {
    Text(
        stringResource(label), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
