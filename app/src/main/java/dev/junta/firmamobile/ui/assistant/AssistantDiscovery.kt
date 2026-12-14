package dev.junta.firmamobile.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.ui.theme.LocalFirmaColors

@Composable
internal fun ExampleTasks(choose: (AssistantTool) -> Unit) {
    val colors = LocalFirmaColors.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth >= 320.dp * LocalDensity.current.fontScale) 2 else 1
        Surface(shape = RoundedCornerShape(20.dp), color = colors.surface) {
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                assistantShortcuts.chunked(columns).forEach { pair ->
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        pair.forEach { (id, label) ->
                            val tool = AssistantToolRegistry.tools.single { it.id == id }
                            Row(
                                Modifier.weight(1f).fillMaxHeight().heightIn(min = 52.dp)
                                    .background(colors.accentSoft).testTag("assistant-example-" + id)
                                    .clickable(role = Role.Button) { choose(tool) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    stringResource(label), Modifier.weight(1f), color = colors.accentText,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                                Icon(
                                    painterResource(R.drawable.ic_ui_arrow_forward), null,
                                    Modifier.size(18.dp), tint = colors.accentText,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CategoryList(choose: (Topic) -> Unit) {
    val colors = LocalFirmaColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() },
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(stringResource(S.va_categories), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(S.va_tool_count, AssistantToolRegistry.tools.size),
                style = MaterialTheme.typography.bodySmall, color = colors.secondary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Directory {
            Topic.entries.forEachIndexed { index, topic ->
                if (index != 0) HorizontalDivider(Modifier.padding(start = 48.dp), color = colors.subtle)
                DirectoryRow(topic.title, "topic-" + topic.name, topic) { choose(topic) }
            }
        }
    }
}

@Composable
internal fun TopicTasks(topic: Topic, choose: (AssistantTool) -> Unit, back: () -> Unit) {
    TextButton(onClick = back, modifier = Modifier.heightIn(min = 48.dp).testTag("assistant-all-topics")) {
        Icon(painterResource(R.drawable.ic_ui_arrow_back), null)
        Text(stringResource(S.va_categories), Modifier.padding(start = 8.dp))
    }
    TaskList(topic.title, AssistantToolRegistry.tools.filter { it.topic == topic }, choose)
}

@Composable
internal fun TaskList(heading: Int, tools: List<AssistantTool>, choose: (AssistantTool) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(heading)
        Directory {
            tools.forEachIndexed { index, tool ->
                if (index != 0) {
                    HorizontalDivider(Modifier.padding(start = 14.dp), color = LocalFirmaColors.current.subtle)
                }
                DirectoryRow(tool.title, tool.id) { choose(tool) }
            }
        }
    }
}

@Composable
private fun Directory(content: @Composable () -> Unit) {
    val colors = LocalFirmaColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(), color = colors.surface,
        shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, colors.border),
    ) {
        Column { content() }
    }
}

@Composable
private fun DirectoryRow(title: Int, tag: String, topic: Topic? = null, press: () -> Unit) {
    val colors = LocalFirmaColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("assistant-" + tag)
            .clickable(role = Role.Button, onClick = press)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (topic != null) {
            Icon(painterResource(topic.icon()), null, Modifier.size(24.dp), tint = colors.accentText)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            if (topic != null) {
                Text(stringResource(topic.hint), style = MaterialTheme.typography.bodySmall, color = colors.secondary)
            }
        }
        Icon(painterResource(R.drawable.ic_ui_chevron_right), null, Modifier.size(18.dp), tint = colors.secondary)
    }
}

private fun Topic.icon() = when (this) {
    Topic.WORK -> R.drawable.ic_ui_document
    Topic.HOME -> R.drawable.ic_ui_v15_shell_home
    Topic.TAX -> R.drawable.ic_ui_certificate
    Topic.RESIDENCE -> R.drawable.ic_ui_location
    Topic.ADMIN -> R.drawable.ic_ui_history
}
