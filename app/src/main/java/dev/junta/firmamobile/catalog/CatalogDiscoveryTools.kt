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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.scenarios.ScenarioPicker
import dev.junta.firmamobile.catalog.search.CatalogTopic
import java.net.URI

@Composable
internal fun CatalogDiscoveryTools(
    intent: CatalogIntentPresentation,
    onTopic: (CatalogTopic?) -> Unit,
    open: ((URI) -> Unit)?,
) {
    val locale = LocalConfiguration.current.locales[0]
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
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
    Column(modifier = Modifier.fillMaxWidth()) {
        Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
            DiscoveryRail {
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
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        DiscoveryRail {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryRail(content: @Composable () -> Unit) {
    val spacing = Arrangement.spacedBy(6.dp)
    if (catalogUsesWrappedLayout()) {
        FlowRow(modifier = Modifier.fillMaxWidth(), horizontalArrangement = spacing) { content() }
    } else {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = spacing,
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}
