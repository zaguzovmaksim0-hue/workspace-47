package dev.junta.firmamobile.catalog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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

@Composable
internal fun CatalogQuickFilters(selected: PortalCatalogFilter, onSelect: (PortalCatalogFilter) -> Unit) {
    Row(
        modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        quickCatalogFilters.forEach { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(filter.quickLabel())) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("catalog-filter-${filter.name}"),
            )
        }
    }
}

private fun PortalCatalogFilter.quickLabel(): Int = when (this) {
    PortalCatalogFilter.FAVORITES -> R.string.catalog_filter_favorites
    PortalCatalogFilter.RECENT -> R.string.catalog_filter_recent
    else -> R.string.catalog_filter_all
}

@Composable
internal fun CatalogFilterEmptyNotice(filter: PortalCatalogFilter, onReset: () -> Unit) {
    val copy = when (filter) {
        PortalCatalogFilter.FAVORITES -> R.string.catalog_filter_favorites_empty
        PortalCatalogFilter.RECENT -> R.string.catalog_filter_recent_empty
        else -> R.string.catalog_empty_copy
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        CatalogEmptyNotice(
            title = stringResource(R.string.catalog_empty_title),
            text = stringResource(copy),
            modifier = Modifier.padding(top = 22.dp),
        )
        if (filter != PortalCatalogFilter.ALL) {
            TextButton(onClick = onReset, modifier = Modifier.testTag("catalog-filter-reset")) {
                Text(stringResource(R.string.catalog_filter_reset))
            }
        }
    }
}

internal fun LazyListScope.catalogFlatRows(state: PortalCatalogUiState, actions: CatalogSectionActions) {
    items(
        items = state.sections.flatMap { it.items },
        key = { portal -> "filtered-portal-${portal.portalId.value}" },
        contentType = { "portal-card" },
    ) { portal ->
        CatalogPortalCard(
            portal = portal,
            isFavorite = portal.portalId in state.favoritePortalIds,
            onOpen = actions.onOpenPortal,
            onOptions = actions.onShowPortalOptions,
            onToggleFavorite = { actions.onToggleFavorite(it.portalId) },
        )
    }
}
