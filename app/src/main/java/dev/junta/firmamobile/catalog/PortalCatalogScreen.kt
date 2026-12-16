package dev.junta.firmamobile.catalog

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.collect
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.JuntaBackdrop
import dev.junta.firmamobile.ui.JuntaFieldShape
import dev.junta.firmamobile.ui.JuntaIconBubble
import dev.junta.firmamobile.ui.JuntaMonogram
import dev.junta.firmamobile.ui.JuntaPrimaryButton
import dev.junta.firmamobile.ui.JuntaTone
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import dev.junta.firmamobile.ui.theme.JuntaTealDark
import dev.junta.firmamobile.ui.theme.cobrePress
import dev.junta.firmamobile.catalog.scenarios.ScenarioPicker
import dev.junta.firmamobile.catalog.search.CatalogMatchReason
import dev.junta.firmamobile.catalog.search.CatalogSuggestions
import dev.junta.firmamobile.ui.shell.LocalShellSlots

@Suppress("LongParameterList", "FunctionNaming")
@Composable
fun PortalCatalogScreen(
    state: PortalCatalogUiState,
    onSearchTextChange: (String) -> Unit,
    onSelectRegion: (PortalRegionCode) -> Unit,
    onUseLocation: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onDismissLocationMessage: () -> Unit,
    onToggleFavorite: (PortalId) -> Unit,
    onOpenPortal: (PortalCatalogItem) -> Unit,
    onBackToCertificate: () -> Unit,
    onUserMessageShown: () -> Unit,
    onOpenPublicWeb: ((java.net.URI) -> Unit)? = null,
    onSelectFilter: (PortalCatalogFilter) -> Unit = {},
) {
    var regionPickerVisible by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(onBack = onBackToCertificate)
    if (state.viewport == null) {
        DisposableEffect(Unit) {
            onDispose { onSearchTextChange("") }
        }
    }
    CatalogUserMessageEffect(state.userMessage, snackbarHostState, onUserMessageShown)

    Box(modifier = Modifier.fillMaxSize().background(JuntaPaper)) {
        CatalogBackgroundArt()
        CatalogScreenContent(
            state = state,
            onSearchTextChange = onSearchTextChange,
            onOpenPublicWeb = onOpenPublicWeb,
            onToggleFavorite = onToggleFavorite,
            onOpenPortal = onOpenPortal,
            onBackToCertificate = onBackToCertificate,
            onChangeRegion = { regionPickerVisible = true },
            onSelectFilter = onSelectFilter,
        )
        CatalogSnackbarHost(
            snackbarHostState,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }

    CatalogOverlays(
        selectedRegion = state.selectedRegion,
        locationLoading = state.locationState == CatalogLocationState.LOADING,
        regionPickerVisible = regionPickerVisible,
        onSelectRegion = onSelectRegion,
        onUseLocation = onUseLocation,
        onDismissRegionPicker = { regionPickerVisible = false },
    )

    LocationResultDialog(
        state = state.locationState,
        onDismiss = onDismissLocationMessage,
        onChooseManually = {
            onDismissLocationMessage()
            regionPickerVisible = true
        },
        onOpenSettings = {
            onDismissLocationMessage()
            onOpenLocationSettings()
        },
        onOpenAppSettings = {
            onDismissLocationMessage()
            onOpenAppSettings()
        },
    )
}

@Suppress("LongParameterList", "FunctionNaming")
@Composable
private fun CatalogOverlays(
    selectedRegion: PortalRegionCode,
    locationLoading: Boolean,
    regionPickerVisible: Boolean,
    onSelectRegion: (PortalRegionCode) -> Unit,
    onUseLocation: () -> Unit,
    onDismissRegionPicker: () -> Unit,
) {
    if (regionPickerVisible) {
        RegionPickerSheet(
            selectedRegion = selectedRegion,
            locationLoading = locationLoading,
            onUseLocation = { onDismissRegionPicker(); onUseLocation() },
            onDismiss = onDismissRegionPicker,
            onSelect = { region ->
                onSelectRegion(region)
                onDismissRegionPicker()
            },
        )
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Suppress("FunctionNaming")
@Composable
private fun RegionPickerSheet(
    selectedRegion: PortalRegionCode,
    locationLoading: Boolean,
    onUseLocation: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (PortalRegionCode) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val configuration = LocalConfiguration.current
    val pickerLayout = RegionPickerLayout.resolve(
        isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
        screenWidthDp = configuration.screenWidthDp,
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = JuntaPaper,
        contentColor = JuntaInk,
        // Keep the handle in portrait; reclaim its height in the short landscape viewport.
        dragHandle = if (pickerLayout.showDragHandle) ({ BottomSheetDefaults.DragHandle() }) else null,
    ) {
        RegionPickerContent(selectedRegion, locationLoading, onUseLocation, onSelect)
    }
}

@Suppress("FunctionNaming")
@Composable
private fun RegionPickerContent(
    selectedRegion: PortalRegionCode,
    locationLoading: Boolean,
    onUseLocation: () -> Unit,
    onSelect: (PortalRegionCode) -> Unit,
) {
    RegionPickerSearchContent(
        selectedRegion = selectedRegion,
        nameResources = regionNameResources,
        heading = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                JuntaIconBubble(
                    iconRes = R.drawable.ic_ui_location, tone = JuntaTone.CORAL, size = 40.dp, iconSize = 20.dp,
                )
                Text(
                    text = stringResource(R.string.catalog_choose_region),
                    color = JuntaInk,
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
            }
        },
        location = {
            JuntaPrimaryButton(
                text = stringResource(
                    if (locationLoading) R.string.catalog_locating else R.string.catalog_use_location,
                ),
                onClick = onUseLocation,
                enabled = !locationLoading,
                iconRes = R.drawable.ic_ui_location,
            )
        },
        option = { region, name ->
            RegionPickerOption(
                name = name,
                selected = region == selectedRegion,
                onClick = { onSelect(region) },
            )
        },
    )
}

@Suppress("FunctionNaming")
@Composable
private fun RegionPickerOption(name: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .cobrePress()
            .clip(JuntaFieldShape)
            .background(if (selected) Firma.accentSoft else Firma.surface)
            .semantics { this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        JuntaMonogram(name = name, size = 36.dp)
        Text(
            text = name,
            color = if (selected) Firma.accentText else JuntaInk,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_ui_check_circle),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Suppress("FunctionNaming", "ReturnCount")
@Composable
private fun LocationResultDialog(
    state: CatalogLocationState,
    onDismiss: () -> Unit,
    onChooseManually: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    if (state == CatalogLocationState.IDLE || state == CatalogLocationState.LOADING) return
    val title = locationDialogTitle(state) ?: return
    val copy = locationDialogCopy(state) ?: return
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = CatalogShape,
        containerColor = JuntaPaperElevated,
        titleContentColor = JuntaTealDark,
        textContentColor = JuntaInk,
        title = { Text(stringResource(title), modifier = Modifier.semantics { heading() }) },
        text = { Text(stringResource(copy), modifier = Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            locationDialogConfirmButton(state, onChooseManually, onOpenSettings, onOpenAppSettings)
        },
        dismissButton = {
            locationDialogDismissButton(state, onChooseManually, onDismiss)
        },
    )
}

@StringRes
private fun locationDialogTitle(state: CatalogLocationState): Int? = when (state) {
    CatalogLocationState.PERMISSION_DENIED -> R.string.catalog_location_permission_title
    CatalogLocationState.LOCATION_DISABLED -> R.string.catalog_location_disabled_title
    CatalogLocationState.UNAVAILABLE -> R.string.catalog_location_unavailable_title
    CatalogLocationState.GEOCODING_FAILED -> R.string.catalog_geocoding_failed_title
    CatalogLocationState.LOCATION_TIMEOUT -> R.string.catalog_location_timeout_title
    CatalogLocationState.OUTSIDE_SPAIN -> R.string.catalog_location_outside_title
    CatalogLocationState.IDLE, CatalogLocationState.LOADING -> null
}

@StringRes
private fun locationDialogCopy(state: CatalogLocationState): Int? = when (state) {
    CatalogLocationState.PERMISSION_DENIED -> R.string.catalog_location_permission_copy
    CatalogLocationState.LOCATION_DISABLED -> R.string.catalog_location_disabled_copy
    CatalogLocationState.UNAVAILABLE -> R.string.catalog_location_unavailable_copy
    CatalogLocationState.GEOCODING_FAILED -> R.string.catalog_geocoding_failed_copy
    CatalogLocationState.LOCATION_TIMEOUT -> R.string.catalog_location_timeout_copy
    CatalogLocationState.OUTSIDE_SPAIN -> R.string.catalog_location_outside_copy
    CatalogLocationState.IDLE, CatalogLocationState.LOADING -> null
}

@Suppress("FunctionNaming")
@Composable
private fun locationDialogConfirmButton(
    state: CatalogLocationState,
    onChooseManually: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    when (state) {
        CatalogLocationState.LOCATION_DISABLED -> {
            Button(onClick = onOpenSettings, shape = CatalogShape) {
                Text(stringResource(R.string.catalog_open_location_settings))
            }
        }
        CatalogLocationState.PERMISSION_DENIED -> {
            Button(onClick = onOpenAppSettings, shape = CatalogShape) {
                Text(stringResource(R.string.catalog_open_permissions))
            }
        }
        else -> {
            Button(onClick = onChooseManually, shape = CatalogShape) {
                Text(stringResource(R.string.catalog_choose_manually))
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun locationDialogDismissButton(
    state: CatalogLocationState,
    onChooseManually: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (
        state == CatalogLocationState.LOCATION_DISABLED ||
        state == CatalogLocationState.PERMISSION_DENIED
    ) {
        OutlinedButton(onClick = onChooseManually, shape = CatalogShape) {
            Text(stringResource(R.string.catalog_choose_manually))
        }
    } else {
        OutlinedButton(onClick = onDismiss, shape = CatalogShape) {
            Text(stringResource(R.string.close))
        }
    }
}

private val CatalogShape = RoundedCornerShape(16.dp)

private val SearchShape = RoundedCornerShape(20.dp)
private const val COMPACT_SEARCH_WIDTH_DP = 360
private const val COMPACT_SEARCH_FONT_SCALE = 1.5f

@Composable
private fun PortalCatalogSection.localizedTitle(): String = when (kind) {
    PortalCatalogSectionKind.FAVORITES -> stringResource(R.string.catalog_section_favorites)
    PortalCatalogSectionKind.RECENT -> stringResource(R.string.catalog_section_recent)
    PortalCatalogSectionKind.SELECTED_REGION -> stringResource(
        R.string.catalog_section_selected_region,
        requireNotNull(regionCode).localizedName(),
    )
    PortalCatalogSectionKind.NATIONAL -> stringResource(R.string.catalog_section_spain)
    PortalCatalogSectionKind.REGION -> requireNotNull(regionCode).localizedName()
    PortalCatalogSectionKind.OTHER_REGIONS -> stringResource(R.string.catalog_section_other_regions)
}

@Composable
private fun PortalRegionCode.localizedName(): String = stringResource(
    regionNameResources.getValue(this),
)

private val regionNameResources = mapOf(
    PortalRegionCode.SPAIN to R.string.region_spain,
    PortalRegionCode.ANDALUSIA to R.string.region_andalusia,
    PortalRegionCode.ARAGON to R.string.region_aragon,
    PortalRegionCode.ASTURIAS to R.string.region_asturias,
    PortalRegionCode.CANTABRIA to R.string.region_cantabria,
    PortalRegionCode.CASTILE_AND_LEON to R.string.region_castile_and_leon,
    PortalRegionCode.CASTILE_LA_MANCHA to R.string.region_castile_la_mancha,
    PortalRegionCode.CANARY_ISLANDS to R.string.region_canary_islands,
    PortalRegionCode.CATALONIA to R.string.region_catalonia,
    PortalRegionCode.EXTREMADURA to R.string.region_extremadura,
    PortalRegionCode.GALICIA to R.string.region_galicia,
    PortalRegionCode.BALEARIC_ISLANDS to R.string.region_balearic_islands,
    PortalRegionCode.MURCIA to R.string.region_murcia,
    PortalRegionCode.MADRID to R.string.region_madrid,
    PortalRegionCode.NAVARRE to R.string.region_navarre,
    PortalRegionCode.BASQUE_COUNTRY to R.string.region_basque_country,
    PortalRegionCode.LA_RIOJA to R.string.region_la_rioja,
    PortalRegionCode.VALENCIAN_COMMUNITY to R.string.region_valencian_community,
    PortalRegionCode.CEUTA to R.string.region_ceuta,
    PortalRegionCode.MELILLA to R.string.region_melilla,
)

@Suppress("FunctionNaming")
@Composable
private fun CatalogUserMessageEffect(
    userMessage: CatalogUserMessage?,
    snackbarHostState: SnackbarHostState,
    onUserMessageShown: () -> Unit,
) {
    val openFailureMessage = stringResource(R.string.catalog_open_failed)
    val locationDetectedMessage = stringResource(R.string.catalog_location_detected)
    val preferencesSaveFailedMessage = stringResource(R.string.catalog_preferences_save_failed)

    LaunchedEffect(userMessage) {
        val message = when (userMessage) {
            CatalogUserMessage.OPEN_FAILED -> openFailureMessage
            CatalogUserMessage.LOCATION_DETECTED -> locationDetectedMessage
            CatalogUserMessage.PREFERENCES_SAVE_FAILED -> preferencesSaveFailedMessage
            null -> null
        }
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            onUserMessageShown()
        }
    }
}

@Suppress("LongParameterList", "FunctionNaming")
@Composable
private fun CatalogScreenContent(
    state: PortalCatalogUiState,
    onSearchTextChange: (String) -> Unit,
    onOpenPublicWeb: ((java.net.URI) -> Unit)?,
    onToggleFavorite: (PortalId) -> Unit,
    onOpenPortal: (PortalCatalogItem) -> Unit,
    onBackToCertificate: () -> Unit,
    onChangeRegion: () -> Unit,
    onSelectFilter: (PortalCatalogFilter) -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val listState = rememberLazyListState()
    val snapshot = CatalogListSnapshot.from(state)
    val expandedSections = rememberCatalogViewport(state, snapshot, listState)
    val syncedAddress = rememberSyncedCatalogAddressInput(state, onSearchTextChange)
    val reasons = state.intent?.reasons.orEmpty()
    val actions = remember(expandedSections, onToggleFavorite, onOpenPortal, reasons) {
        CatalogSectionActions(
            onToggleSection = { key ->
                val expanded = expandedSections.value
                expandedSections.value = when {
                    key in expanded -> expanded - key
                    key.startsWith("REGION-") -> expanded.filterNot { it.startsWith("REGION-") }.toSet() + key
                    else -> expanded + key
                }
            },
            onToggleFavorite = { onToggleFavorite(it.portalId) },
            onOpenPortal = onOpenPortal,
            reasons = reasons,
        )
    }
    val scopeSelector = state.onSelectRegionScope
    val onTopic = state.onTopic
    val emptyActions = remember(syncedAddress, onSelectFilter, scopeSelector, onTopic) {
        CatalogEmptyActions(
            clearText = syncedAddress::resetSearch,
            resetFilters = {
                onTopic(null)
                onSelectFilter(PortalCatalogFilter.ALL)
                scopeSelector(PortalCatalogRegionScope.ALL)
            },
        )
    }
    val filtersExpanded = rememberSaveable { mutableStateOf(false) }
    val expandedSectionKeys = expandedSections.value
    val listContent: LazyListScope.() -> Unit = remember(
        snapshot, expandedSectionKeys, actions, emptyActions, syncedAddress, focusManager, filtersExpanded,
        onOpenPublicWeb, onBackToCertificate, onChangeRegion, onSelectFilter,
    ) {
        {
            CatalogTopItems(
                snapshot = snapshot, address = syncedAddress, filtersExpanded = filtersExpanded,
                onOpenPublicWeb = onOpenPublicWeb,
                onHideKeyboard = { focusManager.clearFocus() },
                onBackToCertificate = onBackToCertificate,
                onChangeRegion = onChangeRegion,
                onSelectFilter = onSelectFilter,
            )
            CatalogResults(snapshot, expandedSectionKeys, actions, emptyActions)
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding().catalogViewportPosition(listState),
        contentPadding = PaddingValues(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 88.dp),
        content = listContent,
    )
}

@Composable
private fun rememberCatalogViewport(
    state: PortalCatalogUiState,
    snapshot: CatalogListSnapshot,
    listState: LazyListState,
): androidx.compose.runtime.MutableState<Set<String>> {
    val context = CatalogViewportState.Context(
        state.searchText.takeUnless(::looksLikeCatalogAddress).orEmpty(),
        state.filter, state.regionScope, state.selectedRegion,
        state.intent?.topic, state.intent?.verifiedOnly == true,
    )
    val viewport = state.viewport
    val expanded = if (viewport == null) {
        rememberSaveable(state.selectedRegion.wireValue, snapshot.searching) { mutableStateOf(setOf<String>()) }
    } else {
        remember(viewport, context) { mutableStateOf(viewport.peek(context)?.expanded.orEmpty()) }
    }
    CatalogViewportEffect(viewport.takeUnless { snapshot.catalogLoading }, context, expanded, listState) {
        snapshot.viewportKeys(expanded.value)
    }
    return expanded
}

private fun PortalCatalogSection.viewportKey(): String =
    kind.name + (regionCode?.let { "-${it.wireValue}" } ?: "")

private fun CatalogListSnapshot.viewportKeys(expanded: Set<String>): List<String> = buildList {
    addAll(listOf("catalog-header", "catalog-search"))
    if (filters.intent != null) add("catalog-discovery")
    add("catalog-filters")
    when {
        catalogLoading -> add("catalog-loading")
        sections.isEmpty() -> add("catalog-empty")
        filters.filter != PortalCatalogFilter.ALL -> sections.forEach { section ->
            section.items.forEach { add("filtered-portal-${it.portalId.value}") }
        }
        else -> sections.forEach { section ->
            val key = section.viewportKey()
            add("section-$key")
            val count = window(section, expanded).visibleCount
            section.items.subList(0, count).forEach { add("portal-$key-${it.portalId.value}") }
        }
    }
    add("catalog-footer-copy")
}

private class CatalogViewportCapture {
    var session: CatalogViewportState.Session? = null
    var ready = false
}

private fun catalogViewportSnapshot(
    listState: LazyListState,
    expanded: State<Set<String>>,
): CatalogViewportState.Snapshot? {
    val first = listState.firstVisibleItemIndex
    val key = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key as? String
    return key?.let {
        CatalogViewportState.Snapshot(
            CatalogViewportState.Anchor(it, listState.firstVisibleItemScrollOffset), expanded.value,
        )
    }
}

@Composable
internal fun CatalogViewportEffect(
    viewport: CatalogViewportState?,
    context: CatalogViewportState.Context,
    expanded: State<Set<String>>,
    listState: LazyListState,
    restoreKeys: () -> List<String>,
) {
    val capture = remember(viewport, context, listState, expanded) { CatalogViewportCapture() }
    DisposableEffect(capture) {
        onDispose {
            // The collector can be cancelled before processing the last expansion/scroll.
            // record() rejects stale sessions, even if the next composition has already begun.
            capture.session?.let { session ->
                val current = if (capture.ready) catalogViewportSnapshot(listState, expanded) else session.restore
                if (current != null) viewport?.record(session, current.anchor, current.expanded)
            }
        }
    }
    LaunchedEffect(capture) {
        if (viewport == null) return@LaunchedEffect
        val session = viewport.begin(context)
        capture.session = session
        session.restore?.anchor?.resolve(restoreKeys())?.let { position ->
            listState.scrollToItem(position.index, position.offset)
        }
        capture.ready = true
        snapshotFlow { catalogViewportSnapshot(listState, expanded) }.collect { current ->
            if (current != null) viewport.record(session, current.anchor, current.expanded)
        }
    }
}

private data class CatalogListSnapshot(
    val sections: List<PortalCatalogSection>,
    val favoritePortalIds: Set<PortalId>,
    val catalogLoading: Boolean,
    val searching: Boolean,
    val filters: CatalogFilterPresentation,
) {
    fun window(section: PortalCatalogSection, expanded: Set<String>) = catalogSectionWindow(
        kind = section.kind,
        total = section.items.size,
        searching = searching,
        previewFirst = filters.intent != null && section === sections.firstOrNull(),
        opened = section.viewportKey() in expanded,
    )

    companion object {
        fun from(state: PortalCatalogUiState) = CatalogListSnapshot(
            sections = state.sections,
            favoritePortalIds = state.favoritePortalIds,
            catalogLoading = state.catalogLoading,
            searching = canonicalCatalogSearch(state.searchText).isNotEmpty(),
            filters = CatalogFilterPresentation.from(state),
        )
    }
}

@Suppress("LongParameterList", "FunctionNaming")
private fun LazyListScope.CatalogTopItems(
    snapshot: CatalogListSnapshot,
    address: CatalogAddressController,
    filtersExpanded: MutableState<Boolean>,
    onOpenPublicWeb: ((java.net.URI) -> Unit)?,
    onHideKeyboard: () -> Unit,
    onBackToCertificate: () -> Unit,
    onChangeRegion: () -> Unit,
    onSelectFilter: (PortalCatalogFilter) -> Unit,
) {
    item(key = "catalog-header", contentType = "catalog-header") {
        val sections = snapshot.sections
        val serviceCount = remember(sections) {
            sections.flatMapTo(HashSet()) { section -> section.items.map { it.portalId } }.size
        }
        CatalogHero(
            regionName = snapshot.filters.selectedRegion.localizedName(),
            serviceCount = serviceCount.takeUnless { snapshot.catalogLoading },
            onBack = onBackToCertificate,
            onChangeRegion = onChangeRegion,
        )
    }
    item(key = "catalog-search", contentType = "catalog-search") {
        CatalogSearchAddressField(
            address = address,
            actions = CatalogAddressFieldActions(
                onOpenPublicWeb = onOpenPublicWeb,
                onHideKeyboard = onHideKeyboard,
                suggestions = snapshot.filters.intent?.suggestions,
                filters = snapshot.filters,
                filtersExpanded = filtersExpanded,
            ),
            modifier = Modifier.padding(top = 14.dp),
        )
    }
    // The search mirror deliberately omits typed URLs. Read the live draft in both lazy items instead.
    fun showPoster() = snapshot.filters.showGuidePoster(filtersExpanded.value, address.input.text.isNotBlank())
    if (snapshot.filters.intent != null) {
        item(key = "catalog-discovery", contentType = "catalog-discovery") {
            val compactGuides = if (showPoster()) null else onOpenPublicWeb
            CatalogDiscoveryTools(snapshot.filters, onSelectFilter, compactGuides, filtersExpanded)
        }
    }
    item(key = "catalog-filters", contentType = "catalog-filters") {
        CatalogQuickFilters(snapshot.filters, onSelectFilter)
        if (onOpenPublicWeb != null && showPoster()) {
            Box(Modifier.padding(top = 12.dp)) {
                ScenarioPicker(topic = null, open = onOpenPublicWeb, poster = true)
            }
        }
    }
}

@Suppress("FunctionNaming")
private fun LazyListScope.CatalogResults(
    snapshot: CatalogListSnapshot,
    expandedSectionKeys: Set<String>,
    actions: CatalogSectionActions,
    emptyActions: CatalogEmptyActions,
) {
    when {
        snapshot.catalogLoading -> CatalogLoadingItem()
        snapshot.sections.isEmpty() -> CatalogEmptyItem(snapshot.filters, emptyActions)
        snapshot.filters.filter != PortalCatalogFilter.ALL ->
            catalogFlatRows(snapshot.sections, snapshot.favoritePortalIds, actions)
        else -> CatalogSections(
            snapshot = snapshot,
            expandedSectionKeys = expandedSectionKeys,
            actions = actions,
        )
    }
    CatalogFooterCopyItem()
}

@Suppress("FunctionNaming")
private fun LazyListScope.CatalogLoadingItem() {
    item(key = "catalog-loading", contentType = "notice") {
        CatalogLoadingNotice(modifier = Modifier.padding(top = 22.dp))
    }
}

@Suppress("FunctionNaming")
private fun LazyListScope.CatalogEmptyItem(filters: CatalogFilterPresentation, actions: CatalogEmptyActions) {
    item(key = "catalog-empty", contentType = "catalog-empty") {
        CatalogFilterEmptyNotice(filters, actions)
    }
}

@Suppress("FunctionNaming")
private fun LazyListScope.CatalogFooterCopyItem() {
    item(key = "catalog-footer-copy", contentType = "notice") {
        CatalogFooterTips(modifier = Modifier.padding(top = 22.dp))
    }
}

@Suppress("FunctionNaming")
private fun LazyListScope.CatalogSections(
    snapshot: CatalogListSnapshot,
    expandedSectionKeys: Set<String>,
    actions: CatalogSectionActions,
) {
    snapshot.sections.forEach { section ->
        CatalogSection(
            section = section,
            window = snapshot.window(section, expandedSectionKeys),
            favoritePortalIds = snapshot.favoritePortalIds,
            actions = actions,
        )
    }
}

@Suppress("FunctionNaming")
private fun LazyListScope.CatalogSection(
    section: PortalCatalogSection,
    window: CatalogSectionWindow,
    favoritePortalIds: Set<PortalId>,
    actions: CatalogSectionActions,
) {
    val sectionKey = section.viewportKey()

    item(key = "section-$sectionKey", contentType = "section-header") {
        CatalogSectionHeader(
            section = section,
            title = section.localizedTitle(),
            expanded = window.expanded,
            previewCount = window.previewCount,
            onToggle = if (window.canToggle) {
                { actions.onToggleSection(sectionKey) }
            } else {
                null
            },
        )
    }
    if (window.visibleCount > 0) {
        items(
            items = section.items.subList(0, window.visibleCount),
            key = { portal -> "portal-$sectionKey-${portal.portalId.value}" },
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
}

internal data class CatalogSectionActions(
    val onToggleSection: (String) -> Unit,
    val onToggleFavorite: (PortalCatalogItem) -> Unit,
    val onOpenPortal: (PortalCatalogItem) -> Unit,
    val reasons: Map<PortalId, CatalogMatchReason> = emptyMap(),
)

@Suppress("FunctionNaming")
@Composable
private fun CatalogSnackbarHost(
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    SnackbarHost(
        hostState = snackbarHostState,
        modifier = modifier.safeDrawingPadding()
            .padding(horizontal = 18.dp, vertical = 8.dp),
    ) { snackbarData ->
        Snackbar(
            snackbarData = snackbarData,
            shape = CatalogShape,
            containerColor = JuntaInk,
            contentColor = JuntaPaperElevated,
        )
    }
}

private data class CatalogAddressFieldActions(
    val onOpenPublicWeb: ((java.net.URI) -> Unit)?,
    val onHideKeyboard: () -> Unit,
    val suggestions: CatalogSuggestions?,
    val filters: CatalogFilterPresentation,
    val filtersExpanded: MutableState<Boolean>,
)

@Suppress("FunctionNaming")
@Composable
private fun CatalogSearchAddressField(
    address: CatalogAddressController,
    actions: CatalogAddressFieldActions,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val addressInput = address.input
    var focused by remember { mutableStateOf(false) }
    val canOpenAddress = actions.onOpenPublicWeb != null
    val compact = LocalConfiguration.current.screenWidthDp <= COMPACT_SEARCH_WIDTH_DP ||
        LocalDensity.current.fontScale >= COMPACT_SEARCH_FONT_SCALE
    val onPaste = { address.paste(readCatalogClipboardText(context)) }

    fun openTypedAddress() {
        if (actions.onOpenPublicWeb == null) return
        address.submit()?.let { destination ->
            actions.onHideKeyboard()
            actions.onOpenPublicWeb(destination)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (compact) {
            val hint = stringResource(R.string.catalog_search_or_address)
            val example = stringResource(R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST)
            Text(
                AnnotatedString("$hint\n$example"),
                modifier = Modifier.fillMaxWidth().testTag("catalog-address-hint"),
                style = MaterialTheme.typography.bodyMedium,
                color = JuntaInk,
            )
        }
        val textActions = CatalogSearchTextActions(
            onSearchTextChange = address::edit,
            onFocus = { focused = it },
            onPaste = onPaste,
            onClear = address::clear,
            onOpenAddress = ::openTypedAddress,
            onHideKeyboard = actions.onHideKeyboard,
        )
        CatalogSearchFieldLayout.Content(addressInput, compact, textActions, actions)
        if (focused && !address.suppressAddressOpening) {
            CatalogSuggestionRail(actions.suggestions, addressInput) { phrase ->
                address.edit(phrase)
                actions.onHideKeyboard()
            }
        }
        dev.junta.firmamobile.ui.browseraddons.LookupHint(addressInput.text)
        val addressIntent = looksLikeCatalogAddress(addressInput.text)
        val canShowOpenButton = !address.suppressAddressOpening &&
            addressInput.canSubmit &&
            (addressInput.destination != null || addressIntent)
        if (canOpenAddress && canShowOpenButton) {
            addressInput.destination?.let {
                dev.junta.firmamobile.ui.browseraddons.AddressDirectoryHint(it)
            }
            CatalogOpenAddressButton(onClick = ::openTypedAddress)
        }
    }
}

private data class CatalogSearchTextActions(
    val onSearchTextChange: (String) -> Unit,
    val onFocus: (Boolean) -> Unit,
    val onPaste: () -> Unit,
    val onClear: () -> Unit,
    val onOpenAddress: () -> Unit,
    val onHideKeyboard: () -> Unit,
)

internal data class CatalogSearchSlotLayout(
    val showTrailingActions: Boolean,
    val showSiblingClear: Boolean,
    val showCompactPaste: Boolean,
) {
    init {
        require(!(showTrailingActions && showSiblingClear)) {
            "Catalog address clear action cannot appear in both trailingIcon and sibling row."
        }
        require(!(showTrailingActions && showCompactPaste)) {
            "Compact paste button cannot coexist with expanded trailing actions."
        }
    }

    companion object {
        fun resolve(compact: Boolean, hasText: Boolean, hasError: Boolean): CatalogSearchSlotLayout =
            CatalogSearchSlotLayout(
                showTrailingActions = !compact,
                showSiblingClear = compact && (hasText || hasError),
                showCompactPaste = compact && !hasText,
            )
    }
}

private object CatalogSearchFieldLayout {
    @Composable
    fun Content(
        addressInput: CatalogAddressInput,
        compact: Boolean,
        textActions: CatalogSearchTextActions,
        actions: CatalogAddressFieldActions,
    ) {
        val slots = CatalogSearchSlotLayout.resolve(
            compact = compact,
            hasText = addressInput.text.isNotEmpty(),
            hasError = addressInput.error != null,
        )
        // Material's trailing-icon slot is constrained by the single-line field.
        // In compact mode the clear action has its own measured, independent target.
        Row(verticalAlignment = Alignment.Top) {
            CatalogSearchTextField(
                addressInput = addressInput,
                compact = compact,
                canOpenAddress = actions.onOpenPublicWeb != null,
                actions = textActions,
                modifier = Modifier.weight(1f),
            )
            if (slots.showSiblingClear) {
                CatalogClearAddressButton(onClear = textActions.onClear)
            }
            if (actions.filters.intent != null && !catalogUsesWrappedLayout()) {
                Box(Modifier.padding(start = 10.dp)) {
                    RefinementToggle(actions.filters, actions.filtersExpanded, iconOnly = true)
                }
            }
        }
        if (slots.showCompactPaste) {
            OutlinedButton(
                onClick = textActions.onPaste,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("catalog-address-paste"),
            ) {
                Text(AnnotatedString(stringResource(R.string.catalog_address_paste)))
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun CatalogSearchTextField(
    addressInput: CatalogAddressInput,
    compact: Boolean,
    canOpenAddress: Boolean,
    actions: CatalogSearchTextActions,
    modifier: Modifier = Modifier,
) {
    val isAddress = addressInput.destination != null || looksLikeCatalogAddress(addressInput.text)
    val isError = addressInput.error != null
    val errorMessage = addressInput.error?.let { stringResource(it.messageRes) }
    val searchHint = stringResource(R.string.catalog_search_or_address)
    val interaction = remember { MutableInteractionSource() }
    BasicTextField(
        value = addressInput.text,
        onValueChange = actions.onSearchTextChange,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .onFocusChanged { actions.onFocus(it.isFocused) }
            .semantics {
                if (compact) contentDescription = searchHint
                if (errorMessage != null) error(errorMessage)
            }
            .testTag("public-web-address"),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = JuntaInk),
        cursorBrush = SolidColor(if (isError) MaterialTheme.colorScheme.error else Firma.accent),
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = if (isAddress && canOpenAddress) ImeAction.Go else ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(
            onGo = { actions.onOpenAddress() },
            onDone = { actions.onHideKeyboard() },
        ),
        singleLine = true,
        interactionSource = interaction,
        decorationBox = { innerTextField ->
            CatalogSearchDecoration.Content(addressInput, compact, actions, interaction, innerTextField)
        },
    )
}

private object CatalogSearchDecoration {
    @Suppress("FunctionNaming")
    @Composable
    fun Content(
        addressInput: CatalogAddressInput,
        compact: Boolean,
        actions: CatalogSearchTextActions,
        interaction: MutableInteractionSource,
        innerTextField: @Composable () -> Unit,
    ) {
        val isError = addressInput.error != null
        val slots = CatalogSearchSlotLayout.resolve(
            compact = compact,
            hasText = addressInput.text.isNotEmpty(),
            hasError = isError,
        )
        val colors = colors()
        OutlinedTextFieldDefaults.DecorationBox(
            value = addressInput.text,
            innerTextField = innerTextField,
            enabled = true,
            singleLine = true,
            visualTransformation = VisualTransformation.None,
            interactionSource = interaction,
            isError = isError,
            placeholder = if (compact) null else ({ Placeholder() }),
            leadingIcon = if (compact) null else ({
                Icon(
                    painter = painterResource(R.drawable.ic_ui_search),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
            }),
            trailingIcon = if (!slots.showTrailingActions) null else ({
                CatalogSearchFieldActions(
                    addressInput.text,
                    addressInput.error,
                    actions.onPaste,
                    actions.onClear,
                )
            }),
            supportingText = addressInput.error?.let { error -> { CatalogAddressErrorText(error) } },
            colors = colors,
            contentPadding = OutlinedTextFieldDefaults.contentPadding(top = 13.dp, bottom = 13.dp),
            container = {
                OutlinedTextFieldDefaults.Container(
                    enabled = true,
                    isError = isError,
                    interactionSource = interaction,
                    colors = colors,
                    shape = SearchShape,
                    focusedBorderThickness = 2.dp,
                    unfocusedBorderThickness = 1.dp,
                )
            },
        )
    }

    @Composable
    private fun Placeholder() {
        Column {
            // Keep the search-or-address distinction visible next to the Paste key.
            Text(stringResource(R.string.catalog_search_or_address), style = MaterialTheme.typography.bodyMedium)
            if (LocalShellSlots.current == null) {
                Text(
                    stringResource(R.string.wave12_catalog_address_example, CatalogAddressInput.EXAMPLE_HOST),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    @Composable
    private fun colors() = OutlinedTextFieldDefaults.colors(
        focusedTextColor = JuntaInk,
        unfocusedTextColor = JuntaInk,
        errorTextColor = JuntaInk,
        focusedContainerColor = Firma.surface,
        unfocusedContainerColor = Firma.surface,
        errorContainerColor = Firma.surface,
        cursorColor = Firma.accent,
        errorCursorColor = MaterialTheme.colorScheme.error,
        focusedBorderColor = Firma.accent,
        unfocusedBorderColor = Firma.border,
        errorBorderColor = MaterialTheme.colorScheme.error,
        focusedLeadingIconColor = Firma.accentText,
        unfocusedLeadingIconColor = JuntaMutedInk,
        errorLeadingIconColor = MaterialTheme.colorScheme.error,
        focusedPlaceholderColor = JuntaMutedInk,
        unfocusedPlaceholderColor = JuntaMutedInk,
        errorPlaceholderColor = JuntaMutedInk,
    )
}

/** Keep paste available for an empty draft, even when an error also needs a clear action. */
@Suppress("FunctionNaming")
@Composable
private fun CatalogSearchFieldActions(
    searchText: String,
    error: CatalogAddressInput.Error?,
    onPaste: (() -> Unit)?,
    onClear: () -> Unit,
) {
    Row(
        modifier = Modifier.padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (searchText.isEmpty() && onPaste != null) {
            TextButton(
                onClick = onPaste,
                modifier = Modifier.heightIn(min = 48.dp).cobrePress().testTag("catalog-address-paste"),
            ) {
                Text(
                    text = stringResource(R.string.catalog_address_paste),
                    color = Firma.accentText,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                )
            }
        }
        if (searchText.isNotEmpty() || error != null) {
            CatalogClearAddressButton(onClear)
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun CatalogClearAddressButton(onClear: () -> Unit) {
    IconButton(
        onClick = onClear,
        modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .testTag("catalog-address-clear"),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ui_close),
            contentDescription = stringResource(R.string.catalog_address_clear),
            tint = JuntaMutedInk,
        )
    }
}

@get:StringRes
internal val CatalogAddressInput.Error.messageRes: Int
    get() = when (this) {
        CatalogAddressInput.Error.EMPTY -> R.string.catalog_address_required
        CatalogAddressInput.Error.INVALID -> R.string.wave12_catalog_address_invalid
        CatalogAddressInput.Error.TOO_LONG -> R.string.wave12_catalog_address_too_long
        CatalogAddressInput.Error.CLIPBOARD_EMPTY -> R.string.catalog_address_clipboard_empty
    }

@Suppress("FunctionNaming")
@Composable
private fun CatalogAddressErrorText(error: CatalogAddressInput.Error?) {
    if (error == null) return
    Text(
        AnnotatedString(stringResource(error.messageRes)),
        modifier = Modifier.testTag("catalog-address-error").semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Suppress("FunctionNaming")
@Composable
private fun CatalogBackgroundArt() {
    JuntaBackdrop(modifier = Modifier.fillMaxSize().testTag("jfm-catalog-background"))
}

@Suppress("FunctionNaming")
@Composable
private fun CatalogOpenAddressButton(onClick: () -> Unit) {
    JuntaPrimaryButton(
        text = stringResource(R.string.catalog_open_site),
        onClick = onClick,
        modifier = Modifier.testTag("public-web-open-confirm"),
        iconRes = R.drawable.ic_ui_open_in_new,
    )
}
