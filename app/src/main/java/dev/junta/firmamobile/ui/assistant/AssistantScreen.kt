package dev.junta.firmamobile.ui.assistant

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.R.string as S

private const val SEARCH_LIMIT = 96
private const val RESULTS_PAGE = 5

private val searchWords = mapOf(
    "nominacheck" to S.va_salary_words,
    "finiquito" to S.va_settlement_words,
    "parocalc" to S.va_unemployment_words,
    "bajamedica" to S.va_illness_words,
    "alquilerlau" to S.va_rent_words,
    "tietimeline" to S.va_residence_words,
    "aeatmodelos" to S.va_tax_words,
    "padronkit" to S.va_housing_words,
    "puntosdgt" to S.va_licence_words,
    "recursos" to S.va_appeal_words,
    "dehu" to S.va_notice_words,
    "spainid" to S.va_id_words,
)

/** Only a catalog ID crosses the tab boundary, never an entered value or a destination URL. */
@Composable
internal fun AssistantScreen(onOpenPortal: (String) -> Unit, modifier: Modifier = Modifier) {
    var query by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf<Topic?>(null) }
    var selected by remember { mutableStateOf<AssistantTool?>(null) }
    var recent by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val choose: (AssistantTool) -> Unit = { tool ->
        recent = rememberTaskId(recent, tool.id)
        selected = tool
    }
    val tools = AssistantToolRegistry.tools

    Box(modifier.fillMaxWidth().imePadding().testTag("assistant"), contentAlignment = Alignment.TopCenter) {
        val scroll = rememberScrollState()
        LaunchedEffect(topic, query.isNotBlank()) { scroll.scrollTo(0) }
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Search(query) { query = it; topic = null }
            when {
                query.isNotBlank() -> Matches(query, tools, choose)
                topic != null -> TopicTasks(requireNotNull(topic), choose) { topic = null }
                else -> {
                    ExampleTasks(choose)
                    val items = recent.mapNotNull { id -> tools.find { it.id == id } }
                    if (items.isNotEmpty()) TaskList(S.va_recent, items, choose)
                    CategoryList { topic = it }
                }
            }
            Muted(S.va_private)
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
private fun Search(text: String, edit: (String) -> Unit) {
    Text(
        stringResource(S.va_search_prompt), Modifier.semantics { heading() },
        style = MaterialTheme.typography.headlineSmall,
    )
    OutlinedTextField(
        value = text,
        onValueChange = { if (it.length <= SEARCH_LIMIT) edit(it) },
        singleLine = true,
        leadingIcon = { Icon(painterResource(R.drawable.ic_ui_search), null) },
        trailingIcon = if (text.isNotEmpty()) {
            {
                IconButton({ edit("") }) {
                    Icon(painterResource(R.drawable.ic_ui_close), stringResource(S.va_clear))
                }
            }
        } else {
            null
        },
        placeholder = { Text(stringResource(S.va_search)) },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
        shape = RoundedCornerShape(22.dp),
        modifier = Modifier.fillMaxWidth().testTag("assistant-search"),
    )
}

@Composable
private fun Matches(query: String, tools: List<AssistantTool>, choose: (AssistantTool) -> Unit) {
    var limit by remember(query) { mutableStateOf(RESULTS_PAGE) }
    val matches = tools.filter { tool ->
        val title = stringResource(tool.title)
        val category = stringResource(tool.topic.title)
        val terms = searchWords[tool.id]?.let { stringResource(it) }.orEmpty()
        matchesTask(query, listOf(title, category, terms).joinToString(" "))
    }
    if (matches.isEmpty()) Muted(S.va_no_results) else TaskList(S.va_matches, matches.take(limit), choose)
    if (matches.size > limit) {
        TextButton(onClick = { limit += RESULTS_PAGE }, modifier = action("more")) {
            Text(stringResource(S.va_more))
        }
    }
}

@Composable
private fun TopicTasks(topic: Topic, choose: (AssistantTool) -> Unit, back: () -> Unit) {
    TextButton(onClick = back, modifier = Modifier.heightIn(min = 48.dp)) {
        Icon(painterResource(R.drawable.ic_ui_arrow_back), null)
        Text(stringResource(S.va_categories), Modifier.padding(start = 8.dp))
    }
    TaskList(topic.title, AssistantToolRegistry.tools.filter { it.topic == topic }, choose)
}

@Composable
private fun ExampleTasks(choose: (AssistantTool) -> Unit) {
    val examples = remember {
        listOf(
            "nominacheck" to S.va_example_pay,
            "parocalc" to S.va_example_benefit,
            "alquilerlau" to S.va_example_rent,
            "padronkit" to S.va_example_register,
        ).map { (id, label) -> AssistantToolRegistry.tools.single { it.id == id } to label }
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        examples.forEach { (tool, label) ->
            Surface(
                onClick = { choose(tool) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("assistant-example-" + tool.id),
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(18.dp),
            ) {
                Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun Topic.examples(): Int = when (this) {
    Topic.WORK -> S.va_work_hint
    Topic.HOME -> S.va_home_hint
    Topic.TAX -> S.va_tax_hint
    Topic.RESIDENCE -> S.va_residence_hint
    Topic.ADMIN -> S.va_admin_hint
}

@Composable
private fun CategoryList(choose: (Topic) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(S.va_categories)
        Topic.entries.forEachIndexed { index, topic ->
            TaskRow(topic.title, Modifier.testTag("assistant-topic-" + topic.name), index + 1, topic.examples()) {
                choose(topic)
            }
        }
    }
}

@Composable
private fun TaskList(heading: Int, tools: List<AssistantTool>, choose: (AssistantTool) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle(heading)
        tools.forEach { tool ->
            TaskRow(tool.title, Modifier.testTag("assistant-" + tool.id)) { choose(tool) }
        }
    }
}

@Composable
private fun TaskRow(title: Int, modifier: Modifier, index: Int? = null, hint: Int? = null, press: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = press, modifier = modifier.fillMaxWidth().heightIn(min = 56.dp),
        shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = if (hint != null) 10.dp else 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            index?.let {
                Text(
                    it.toString().padStart(2, '0'), style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
                if (hint != null) {
                    Text(
                        stringResource(hint), style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(painterResource(R.drawable.ic_ui_chevron_right), null, tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SectionTitle(label: Int) {
    Text(
        stringResource(label), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
internal fun Muted(label: Int) {
    Text(
        stringResource(label), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
