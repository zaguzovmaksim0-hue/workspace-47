package dev.junta.firmamobile.catalog

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.cobrePress
import java.net.URI

private const val EXPANDED_ANGLE = 180f

private val CatalogFilterPresentation.hasRefinements: Boolean
    get() = intent?.topic != null || filter in catalogServiceFilters ||
        (!filter.isPersonal && regionScope != PortalCatalogRegionScope.ALL)

internal fun CatalogFilterPresentation.showGuidePoster(expanded: Boolean, hasDraft: Boolean): Boolean {
    val discovery = intent ?: return false
    val overview = filter == PortalCatalogFilter.ALL && !discovery.verifiedOnly && discovery.topic == null
    return overview && !expanded && !hasDraft
}

/** Search and the compact layout share one disclosure, not a copy of the query or selected filters. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CatalogDiscoveryTools(
    state: CatalogFilterPresentation,
    onSelect: (PortalCatalogFilter) -> Unit,
    open: ((URI) -> Unit)?,
    disclosure: MutableState<Boolean>,
) {
    val intent = state.intent ?: return
    val expanded = disclosure.value
    val wrapped = catalogUsesWrappedLayout()
    val hasControls = wrapped || open != null || expanded || state.hasRefinements
    Column(
        Modifier.fillMaxWidth().padding(
            top = if (hasControls) 12.dp else 4.dp,
            bottom = if (hasControls) 10.dp else 0.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (wrapped || open != null) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (wrapped) RefinementToggle(state, disclosure, iconOnly = false)
                if (open != null) ScenarioPicker(intent.topic, open)
            }
        }
        if (expanded) {
            RefinementPanel(state, intent, onSelect)
        } else {
            SelectionSummary(state, intent)
        }
    }
}

@Composable
internal fun RefinementToggle(state: CatalogFilterPresentation, disclosure: MutableState<Boolean>, iconOnly: Boolean) {
    val focus = LocalFocusManager.current
    val expanded = disclosure.value
    val active = expanded || state.hasRefinements
    val label = stringResource(R.string.catalog_refine_filters)
    val status = stringResource(if (expanded) R.string.catalog_section_expanded else R.string.catalog_section_collapsed)
    val size = if (iconOnly) Modifier.size(56.dp) else Modifier.heightIn(min = 48.dp)
    Surface(
        onClick = {
            focus.clearFocus()
            disclosure.value = !expanded
        },
        modifier = size.cobrePress().testTag("catalog-toggle-filters").semantics {
            stateDescription = status
            if (iconOnly) contentDescription = label
        },
        color = if (active) Firma.keyOrange else JuntaInk,
        contentColor = if (active) Firma.keyOrangeInk else JuntaPaper,
        shape = RoundedCornerShape(20.dp),
        shadowElevation = 2.dp,
    ) {
        if (iconOnly) {
            FilterSliders()
        } else {
            val angle = if (expanded) EXPANDED_ANGLE else 0f
            val rotation = if (LocalReduceMotion.current) angle else animateFloatAsState(angle, label = "filters").value
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(R.drawable.ic_ui_expand_more), null, Modifier.size(18.dp).rotate(rotation))
            }
        }
    }
}

@Composable
private fun FilterSliders() {
    val ink = LocalContentColor.current
    Canvas(Modifier.padding(16.dp).size(24.dp)) {
        val radius = 3.dp.toPx()
        val stroke = 2.dp.toPx()
        val inset = 2.dp.toPx()
        for (direction in -1..1 step 2) {
            val knob = center + Offset(4.dp.toPx(), 5.dp.toPx()) * direction.toFloat()
            drawLine(ink, Offset(inset, knob.y), Offset(knob.x - radius, knob.y), stroke, StrokeCap.Round)
            drawCircle(ink, radius, knob, style = Stroke(stroke))
            drawLine(ink, Offset(knob.x + radius, knob.y), Offset(size.width - inset, knob.y), stroke, StrokeCap.Round)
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
internal fun catalogFilterColors() = FilterChipDefaults.filterChipColors(
    containerColor = Firma.surface,
    labelColor = JuntaInk,
    selectedContainerColor = Firma.keyOrange,
    selectedLabelColor = Firma.keyOrangeInk,
)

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
        shape = RoundedCornerShape(24.dp),
        colors = catalogFilterColors(),
        modifier = Modifier.heightIn(min = 48.dp).cobrePress().testTag("catalog-topic-" + topic.key)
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
