package dev.junta.firmamobile.catalog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.scenarios.ScenarioPicker
import dev.junta.firmamobile.catalog.search.CatalogTopic
import dev.junta.firmamobile.catalog.search.CatalogSuggestions
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.theme.JuntaPaper
import java.net.URI

@Composable
internal fun CatalogDiscoveryTools(
    intent: CatalogIntentPresentation,
    onTopic: (CatalogTopic?) -> Unit,
    open: ((URI) -> Unit)?,
) {
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp).testTag("catalog-topic-tools"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DiscoveryRail {
            for (topic in CatalogTopic.entries) {
                val active = intent.topic == topic
                val label = intent.copy.get(locale, topic.key)
                val removal = intent.copy.get(locale, "remove").replace("{topic}", label)
                FilterChip(
                    selected = active,
                    onClick = { onTopic(if (active) null else topic) },
                    label = { Text(label) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-topic-" + topic.key)
                        .semantics { if (active) contentDescription = removal },
                )
            }
        }
        if (open != null) ScenarioPicker(intent.topic, open)
    }
}

@Composable
internal fun CatalogSegments(state: CatalogFilterPresentation, onSelect: (PortalCatalogFilter) -> Unit) {
    val verified = state.intent?.verifiedOnly == true
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val rail = MaterialTheme.colorScheme.surfaceVariant
        Surface(Modifier.testTag("catalog-segments"), shape = RoundedCornerShape(24.dp), color = rail) {
            DiscoveryRail(Modifier.padding(4.dp), rail) {
                Segment(
                    state.filter == PortalCatalogFilter.ALL && !verified,
                    R.string.catalog_filter_all, "ALL",
                ) { onSelect(PortalCatalogFilter.ALL) }
                Segment(
                    state.filter == PortalCatalogFilter.FAVORITES,
                    R.string.catalog_filter_favorites, "FAVORITES",
                ) { onSelect(PortalCatalogFilter.FAVORITES) }
                Segment(verified, R.string.v15_portal_verified, "VERIFIED", state.onVerified)
            }
        }
        if (verified) {
            Text(
                stringResource(R.string.v15_portal_legend),
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        DiscoveryRail(Modifier.testTag("catalog-scope-row")) {
            if (!state.filter.isPersonal) CatalogScopeChips(state)
            CatalogFilterChip(PortalCatalogFilter.RECENT, state.filter, onSelect)
            catalogServiceFilters.forEach { CatalogFilterChip(it, state.filter, onSelect) }
        }
    }
}

@Composable
private fun Segment(active: Boolean, label: Int, tag: String, onClick: () -> Unit) {
    Surface(
        selected = active,
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-filter-" + tag),
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun CatalogSuggestionRail(
    index: CatalogSuggestions?,
    input: CatalogAddressInput,
    select: (String) -> Unit,
) {
    if (index == null || !input.allowsSuggestions) return
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val labels = remember(index, input.text, locale) {
        index.completions(input.text, locale)
    }
    if (labels.isEmpty()) return
    DiscoveryRail(Modifier.padding(top = 4.dp).testTag("catalog-suggestions"), wrap = false) {
        labels.forEachIndexed { position, label ->
            Surface(
                onClick = { select(label) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-suggestion-$position"),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        label.replaceFirstChar { it.titlecase(locale) },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryRail(
    modifier: Modifier = Modifier,
    surface: Color = JuntaPaper,
    wrap: Boolean = catalogUsesWrappedLayout(),
    content: @Composable () -> Unit,
) {
    val spacing = Arrangement.spacedBy(6.dp)
    if (wrap) {
        FlowRow(
            modifier = modifier.fillMaxWidth(),
            horizontalArrangement = spacing,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) { content() }
    } else {
        val scroll = rememberScrollState()
        Row(
            modifier.fillMaxWidth().drawWithContent {
                drawContent()
                if (scroll.canScrollForward) {
                    val width = 24.dp.toPx()
                    val left = size.width - width
                    val brush = Brush.horizontalGradient(listOf(surface.copy(alpha = 0f), surface), left, size.width)
                    drawRect(brush, Offset(left, 0f), Size(width, size.height))
                }
            }.horizontalScroll(scroll).padding(end = 8.dp),
            horizontalArrangement = spacing,
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}
