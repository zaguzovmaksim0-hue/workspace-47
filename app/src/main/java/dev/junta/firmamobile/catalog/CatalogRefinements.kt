package dev.junta.firmamobile.catalog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.scenarios.ScenarioPicker
import dev.junta.firmamobile.catalog.search.CatalogTopic
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.theme.Firma
import java.net.URI

private const val EXPANDED_ANGLE = 180f

/** The disclosure owns one bit of view state, never a copy of the query, region, or filters. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CatalogDiscoveryTools(
    state: CatalogFilterPresentation,
    onSelect: (PortalCatalogFilter) -> Unit,
    open: ((URI) -> Unit)?,
) {
    val intent = state.intent ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RefinementToggle(expanded) {
                focus.clearFocus()
                expanded = !expanded
            }
            if (open != null) ScenarioPicker(intent.topic, open)
        }
        if (expanded) {
            RefinementPanel(state, intent, onSelect)
        } else {
            SelectionSummary(state, intent)
        }
    }
}

@Composable
private fun RefinementToggle(expanded: Boolean, onToggle: () -> Unit) {
    val status = stringResource(if (expanded) R.string.catalog_section_expanded else R.string.catalog_section_collapsed)
    Surface(
        onClick = onToggle,
        modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-toggle-filters")
            .semantics { stateDescription = status },
        color = if (expanded) Firma.accentSoft else Firma.surface,
        contentColor = Firma.accentText,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (expanded) Firma.accentText else Firma.border),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.catalog_refine_filters), style = MaterialTheme.typography.labelLarge)
            Icon(
                painterResource(R.drawable.ic_ui_expand_more),
                contentDescription = null,
                modifier = Modifier.size(18.dp).rotate(if (expanded) EXPANDED_ANGLE else 0f),
            )
        }
    }
}

@Composable
private fun RefinementPanel(
    state: CatalogFilterPresentation,
    intent: CatalogIntentPresentation,
    onSelect: (PortalCatalogFilter) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("catalog-topic-tools"),
        color = Firma.surface,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, Firma.border),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RefinementGroup(R.string.catalog_refine_topic, "catalog-topic-row") {
                CatalogTopic.entries.forEach { topic ->
                    TopicChoice(intent, topic) { state.onTopic(if (topic == intent.topic) null else topic) }
                }
            }
            if (state.filter.isPersonal) {
                Text(stringResource(R.string.wave21_catalog_personal_scope), style = MaterialTheme.typography.bodySmall)
            } else {
                RefinementGroup(R.string.catalog_refine_area, "catalog-scope-row") { CatalogScopeChips(state) }
            }
            RefinementGroup(R.string.catalog_refine_access, "catalog-access-row") {
                catalogServiceFilters.forEach { filter ->
                    CatalogFilterChip(filter, state.filter) {
                        onSelect(if (state.filter == it) PortalCatalogFilter.ALL else it)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RefinementGroup(label: Int, tag: String, choices: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(label),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) { choices() }
    }
}

@Composable
private fun TopicChoice(intent: CatalogIntentPresentation, topic: CatalogTopic, onToggle: () -> Unit) {
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val active = intent.topic == topic
    val label = intent.copy.get(locale, topic.key)
    val removal = intent.copy.get(locale, "remove").replace("{topic}", label)
    FilterChip(
        selected = active,
        onClick = onToggle,
        label = { Text(label) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-topic-" + topic.key)
            .semantics { if (active) contentDescription = removal },
    )
}

/** Saved lists ignore geographic scope. Never suggest a hidden restriction applies to them. */
@Composable
private fun SelectionSummary(state: CatalogFilterPresentation, intent: CatalogIntentPresentation) {
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val topic = intent.topic?.let { intent.copy.get(locale, it.key) }
    val scope = if (!state.filter.isPersonal && state.regionScope != PortalCatalogRegionScope.ALL) {
        stringResource(state.scopeLabel(state.regionScope))
    } else null
    val access = if (state.filter in catalogServiceFilters) stringResource(state.filter.quickLabel()) else null
    val labels = listOfNotNull(topic, scope, access)
    if (labels.isNotEmpty()) {
        Text(
            text = labels.joinToString(" · "),
            modifier = Modifier.fillMaxWidth().testTag("catalog-selection-summary"),
            style = MaterialTheme.typography.labelLarge,
            color = Firma.accentText,
        )
    }
}
