package dev.junta.firmamobile.catalog

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.search.CatalogClearTopic
import dev.junta.firmamobile.catalog.search.CatalogNationalAction
import dev.junta.firmamobile.catalog.search.CatalogNationalEscape
import dev.junta.firmamobile.catalog.search.CatalogTopicBar

internal data class CatalogFilterPresentation(
    val filter: PortalCatalogFilter,
    val regionScope: PortalCatalogRegionScope,
    val selectedRegion: PortalRegionCode,
    val hasText: Boolean,
    val onSelectRegionScope: (PortalCatalogRegionScope) -> Unit,
    val personalCollectionEmpty: Boolean = false,
    val national: CatalogNationalEscape? = null,
    val hasRows: Boolean = false,
    val topics: CatalogTopicControls? = null,
) {
    fun emptyCopy(): CatalogEmptyCopy = when {
        personalCollectionEmpty && filter == PortalCatalogFilter.FAVORITES -> CatalogEmptyCopy(
            R.string.wave21_catalog_no_favorites, R.string.wave21_catalog_no_favorites_hint,
        )
        personalCollectionEmpty && filter == PortalCatalogFilter.RECENT -> CatalogEmptyCopy(
            R.string.wave21_catalog_no_recents, R.string.wave21_catalog_no_recents_hint,
        )
        filter == PortalCatalogFilter.FAVORITES -> CatalogEmptyCopy(
            R.string.catalog_empty_title, R.string.catalog_filter_favorites_empty,
        )
        filter == PortalCatalogFilter.RECENT -> CatalogEmptyCopy(
            R.string.catalog_empty_title, R.string.catalog_filter_recent_empty,
        )
        else -> CatalogEmptyCopy(R.string.catalog_empty_title, R.string.catalog_discovery_empty_hint)
    }

    fun availableEmptyActions(): List<CatalogEmptyAction> {
        val filtered = filter != PortalCatalogFilter.ALL || regionScope != PortalCatalogRegionScope.ALL
        return buildList {
            if (hasText && !personalCollectionEmpty) add(CatalogEmptyAction.CLEAR_SEARCH)
            when {
                filter.isPersonal -> add(CatalogEmptyAction.SHOW_ALL)
                hasText && filtered -> add(CatalogEmptyAction.CLEAR_FILTERS)
                filtered -> add(CatalogEmptyAction.SHOW_ALL)
            }
        }
    }

    fun applyEmptyAction(action: CatalogEmptyAction, actions: CatalogEmptyActions) {
        if (action != CatalogEmptyAction.CLEAR_SEARCH && topics?.facet?.selected != null) {
            topics.onSelect(null)
        }
        action.apply(actions)
    }

    companion object {
        fun from(state: PortalCatalogUiState) = CatalogFilterPresentation(
            state.filter, state.regionScope, state.selectedRegion,
            state.searchText.isNotBlank(), state.onSelectRegionScope,
            personalCollectionEmpty = when (state.filter) {
                PortalCatalogFilter.FAVORITES -> state.favoritePortalIds.isEmpty()
                PortalCatalogFilter.RECENT -> state.recentPortalIds.isEmpty()
                else -> false
            },
            national = if (state.catalogLoading) null else state.intent?.national,
            hasRows = state.sections.isNotEmpty(),
            topics = if (state.catalogLoading) null else state.intent?.topics,
        )
    }
}

@Composable
internal fun CatalogQuickFilters(state: PortalCatalogUiState, onSelect: (PortalCatalogFilter) -> Unit) =
    CatalogQuickFilters(CatalogFilterPresentation.from(state), onSelect)

private const val COMPACT_CATALOG_WIDTH_DP = 360
private const val LARGE_CATALOG_FONT_SCALE = 1.3f

@Composable
internal fun catalogUsesWrappedLayout(): Boolean =
    LocalConfiguration.current.screenWidthDp <= COMPACT_CATALOG_WIDTH_DP ||
        LocalDensity.current.fontScale >= LARGE_CATALOG_FONT_SCALE

@Composable
internal fun CatalogQuickFilters(state: CatalogFilterPresentation, onSelect: (PortalCatalogFilter) -> Unit) {
    state.topics?.let { CatalogTopicBar(it.facet, it.onSelect) }
    if (catalogUsesWrappedLayout()) {
        CatalogWrappedFilters(state, onSelect)
    } else {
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
    // An out-of-area saved card may be visible even when there are no local hits.
    // Otherwise the same action belongs in the empty state, never in both places.
    if (state.hasRows) state.national?.let { CatalogNationalAction(it, state.onSelectRegionScope) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogWrappedFilters(state: CatalogFilterPresentation, onSelect: (PortalCatalogFilter) -> Unit) {
    // In the catalog LazyColumn the height is unbounded: only its parent scrolls.
    // A bounded standalone host can scroll these same choices vertically.
    BoxWithConstraints {
        val scroll = if (constraints.hasBoundedHeight) {
            Modifier.verticalScroll(rememberScrollState())
        } else {
            Modifier
        }
        Column(modifier = scroll.fillMaxWidth().padding(top = 8.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CatalogFilterChip(state.filter, state.filter, onSelect)
                if (!state.filter.isPersonal) CatalogScopeChips(state, selectedFirst = true)
            }
            if (state.filter.isPersonal) {
                Text(stringResource(R.string.wave21_catalog_personal_scope))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                quickCatalogFilters.filterNot { it == state.filter }.forEach {
                    CatalogFilterChip(it, state.filter, onSelect)
                }
            }
        }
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
private fun CatalogScopeChips(state: CatalogFilterPresentation, selectedFirst: Boolean = false) {
    val scopes = if (selectedFirst) {
        PortalCatalogRegionScope.entries.sortedBy { it != state.regionScope }
    } else {
        PortalCatalogRegionScope.entries
    }
    scopes.forEach { scope ->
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CatalogFilterEmptyNotice(state: CatalogFilterPresentation, actions: CatalogEmptyActions) {
    val copy = state.emptyCopy()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (state.national != null) {
            CatalogNationalAction(state.national, state.onSelectRegionScope)
        } else {
            CatalogEmptyNotice(
                title = stringResource(copy.title),
                text = stringResource(copy.hint),
                modifier = Modifier.padding(top = 22.dp),
            )
        }
        state.topics?.let { CatalogClearTopic(it.facet, it.onSelect) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            state.availableEmptyActions().forEach { action ->
                val (label, tag) = when (action) {
                    CatalogEmptyAction.CLEAR_SEARCH -> R.string.catalog_discovery_clear_search to "catalog-clear-search"
                    CatalogEmptyAction.CLEAR_FILTERS ->
                        R.string.catalog_discovery_clear_filters to "catalog-clear-filters"
                    CatalogEmptyAction.SHOW_ALL -> R.string.catalog_filter_reset to "catalog-filter-reset"
                }
                TextButton(onClick = { state.applyEmptyAction(action, actions) }, modifier = Modifier.testTag(tag)) {
                    Text(stringResource(label))
                }
            }
        }
    }
}

internal data class CatalogEmptyCopy(val title: Int, val hint: Int)

internal data class CatalogEmptyActions(val clearText: () -> Unit, val resetFilters: () -> Unit)

internal enum class CatalogEmptyAction {
    CLEAR_SEARCH, CLEAR_FILTERS, SHOW_ALL;

    fun apply(actions: CatalogEmptyActions) {
        when (this) {
            CLEAR_SEARCH -> actions.clearText()
            CLEAR_FILTERS -> actions.resetFilters()
            SHOW_ALL -> {
                actions.resetFilters()
                actions.clearText()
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
            reason = actions.reasons[portal.portalId],
        )
    }
}
