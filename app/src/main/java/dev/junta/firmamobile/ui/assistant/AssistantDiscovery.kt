package dev.junta.firmamobile.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.R.string as S
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.LocalFirmaColors
import dev.junta.firmamobile.ui.theme.cobrePress

private val shortcutArt = mapOf(
    S.va_example_pay to R.drawable.cobre_coins,
    S.va_example_benefit to R.drawable.cobre_calendar,
    S.va_example_rent to R.drawable.cobre_key,
    S.va_example_register to R.drawable.cobre_cards,
)

@Composable
internal fun ExampleTasks(choose: (AssistantTool) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(S.cobre_quick_picks)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = LocalDensity.current.fontScale
            val columns = if (maxWidth >= 280.dp * scale) 2 else 1
            val stacked = columns == 2 && maxWidth < 350.dp * scale
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                assistantShortcuts.chunked(columns).forEach { pair ->
                    Row(
                        Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        pair.forEach { (id, label) ->
                            val tool = AssistantToolRegistry.tools.single { it.id == id }
                            val tile = Modifier.weight(1f).fillMaxHeight().testTag("assistant-example-" + id)
                            Shortcut(label, stacked, tile) { choose(tool) }
                        }
                    }
                }
            }
        }
    }
}

internal fun shortcutTitle(label: Int) = when (label) {
    S.va_example_benefit -> S.cobre_benefit
    S.va_example_register -> S.cobre_register
    else -> label
}

@Composable
private fun Shortcut(label: Int, stacked: Boolean, modifier: Modifier, choose: () -> Unit) {
    val colors = LocalFirmaColors.current
    val art = painterResource(shortcutArt.getValue(label))
    val text = stringResource(shortcutTitle(label))
    val style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
    val shape = RoundedCornerShape(22.dp)
    val target = modifier.cobrePress().shadow(2.dp, shape).background(colors.surface)
        .border(1.dp, colors.subtle, shape).clickable(role = Role.Button, onClick = choose)
        .padding(horizontal = 11.dp, vertical = 13.dp)
    if (stacked) {
        Column(
            target, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterVertically),
        ) {
            Image(art, null, Modifier.size(52.dp))
            Text(text, color = JuntaInk, style = style, textAlign = TextAlign.Center)
        }
    } else {
        Row(target, Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            Image(art, null, Modifier.size(52.dp))
            Text(text, Modifier.weight(1f), color = JuntaInk, style = style)
        }
    }
}

@Composable
internal fun CategoryList(choose: (Topic) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(S.va_categories)
        Directory {
            Topic.entries.forEachIndexed { index, topic ->
                if (index != 0) DirectoryDivider()
                DirectoryRow(topic.title, "topic-" + topic.name, topic, topic.hint) { choose(topic) }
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(heading)
        Directory {
            tools.forEachIndexed { index, tool ->
                if (index != 0) DirectoryDivider()
                DirectoryRow(tool.title, tool.id, tool.topic) { choose(tool) }
            }
        }
    }
}

@Composable
private fun Directory(content: @Composable () -> Unit) {
    val colors = LocalFirmaColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(), color = colors.surface, shadowElevation = 2.dp,
        shape = RoundedCornerShape(22.dp), border = BorderStroke(1.dp, colors.subtle),
    ) {
        Column { content() }
    }
}

@Composable
private fun DirectoryDivider() {
    HorizontalDivider(Modifier.padding(start = 62.dp), color = LocalFirmaColors.current.subtle)
}

@Composable
private fun DirectoryRow(title: Int, tag: String, topic: Topic, hint: Int? = null, press: () -> Unit) {
    val colors = LocalFirmaColors.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("assistant-" + tag).cobrePress()
            .clickable(role = Role.Button, onClick = press)
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(topic.icon()), null, tint = colors.accentText,
            modifier = Modifier.size(38.dp).background(colors.accentSoft, RoundedCornerShape(13.dp)).padding(8.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = JuntaInk)
            hint?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = colors.secondary) }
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
