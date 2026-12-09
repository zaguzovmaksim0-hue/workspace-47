package dev.junta.firmamobile.catalog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R

internal data class CatalogFilterPresentation(
    val filter: PortalCatalogFilter,
    val regionScope: PortalCatalogRegionScope,
    val selectedRegion: PortalRegionCode,
    val hasText: Boolean,
    val onSelectRegionScope: (PortalCatalogRegionScope) -> Unit,
) {
    companion object {
        fun from(state: PortalCatalogUiState) = CatalogFilterPresentation(
            state.filter, state.regionScope, state.selectedRegion,
            state.searchText.isNotBlank(), state.onSelectRegionScope,
        )
    }
}

@Composable
internal fun CatalogQuickFilters(state: PortalCatalogUiState, onSelect: (PortalCatalogFilter) -> Unit) =
    CatalogQuickFilters(CatalogFilterPresentation.from(state), onSelect)

@Composable
internal fun CatalogQuickFilters(state: CatalogFilterPresentation, onSelect: (PortalCatalogFilter) -> Unit) {
    // One scrollable row leaves the first result and its favorite action within reach on a phone.
    Row(
        modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        catalogCollectionFilters.forEach { CatalogFilterChip(it, state.filter, onSelect) }
        if (!state.filter.isPersonal) CatalogScopeChips(state)
        catalogServiceFilters.forEach { CatalogFilterChip(it, state.filter, onSelect) }
    }
}

@Composable
private fun CatalogFilterChip(
    filter: PortalCatalogFilter,
    selected: PortalCatalogFilter,
    onSelect: (PortalCatalogFilter) -> Unit,
) {
    FilterChip(
        selected = filter == selected,
        onClick = { onSelect(filter) },
        label = { Text(stringResource(filter.quickLabel())) },
        modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-filter-${filter.name}"),
    )
}

@Composable
private fun CatalogScopeChips(state: CatalogFilterPresentation) {
    PortalCatalogRegionScope.entries.forEach { scope ->
        val label = when {
            scope == PortalCatalogRegionScope.ALL -> R.string.catalog_discovery_all_regions
            state.selectedRegion == PortalRegionCode.SPAIN -> R.string.catalog_discovery_national_only
            else -> R.string.catalog_discovery_my_region
        }
        FilterChip(
            selected = state.regionScope == scope,
            onClick = { state.onSelectRegionScope(scope) },
            label = { Text(stringResource(label)) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-scope-${scope.name}"),
        )
    }
}

private fun PortalCatalogFilter.quickLabel(): Int = when (this) {
    PortalCatalogFilter.FAVORITES -> R.string.catalog_filter_favorites
    PortalCatalogFilter.RECENT -> R.string.catalog_filter_recent
    PortalCatalogFilter.CERTIFICATE_ACCESS -> R.string.catalog_discovery_certificate
    PortalCatalogFilter.ELECTRONIC_SIGNATURE -> R.string.catalog_discovery_signature
    else -> R.string.catalog_filter_all
}

@Composable
internal fun CatalogFilterEmptyNotice(state: PortalCatalogUiState, actions: CatalogEmptyActions) =
    CatalogFilterEmptyNotice(CatalogFilterPresentation.from(state), actions)

@Composable
internal fun CatalogFilterEmptyNotice(state: CatalogFilterPresentation, actions: CatalogEmptyActions) {
    val copy = when (state.filter) {
        PortalCatalogFilter.FAVORITES -> R.string.catalog_filter_favorites_empty
        PortalCatalogFilter.RECENT -> R.string.catalog_filter_recent_empty
        else -> R.string.catalog_discovery_empty_hint
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CatalogEmptyNotice(
            title = stringResource(R.string.catalog_empty_title),
            text = stringResource(copy),
            modifier = Modifier.padding(top = 22.dp),
        )
        CatalogEmptyButtons(state, actions)
    }
}

internal data class CatalogEmptyActions(val clearText: () -> Unit, val resetFilters: () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogEmptyButtons(state: CatalogFilterPresentation, actions: CatalogEmptyActions) {
    val hasText = state.hasText
    val filtered = state.filter != PortalCatalogFilter.ALL || state.regionScope != PortalCatalogRegionScope.ALL
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (hasText) {
            TextButton(onClick = actions.clearText, modifier = Modifier.testTag("catalog-clear-search")) {
                Text(stringResource(R.string.catalog_discovery_clear_search))
            }
        }
        if (hasText && filtered) {
            TextButton(onClick = actions.resetFilters, modifier = Modifier.testTag("catalog-clear-filters")) {
                Text(stringResource(R.string.catalog_discovery_clear_filters))
            }
        }
        if (filtered) {
            TextButton(
                onClick = { actions.resetFilters(); actions.clearText() },
                modifier = Modifier.testTag("catalog-filter-reset"),
            ) {
                Text(stringResource(R.string.catalog_filter_reset))
            }
        }
    }
}

internal fun LazyListScope.catalogFlatRows(
    sections: List<PortalCatalogSection>,
    favoritePortalIds: Set<PortalId>,
    actions: CatalogSectionActions,
) {
    items(
        items = sections.flatMap { it.items },
        key = { portal -> "filtered-portal-${portal.portalId.value}" },
        contentType = { "portal-card" },
    ) { portal ->
        CatalogPortalCard(
            portal = portal,
            isFavorite = portal.portalId in favoritePortalIds,
            onOpen = actions.onOpenPortal,
            onToggleFavorite = actions.onToggleFavorite,
        )
    }
}
