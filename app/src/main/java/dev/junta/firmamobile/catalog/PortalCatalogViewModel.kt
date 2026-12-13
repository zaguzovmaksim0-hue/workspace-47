package dev.junta.firmamobile.catalog

import dev.junta.firmamobile.catalog.search.CatalogTopic

import android.content.res.Resources
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CatalogLocationState {
    IDLE,
    LOADING,
    PERMISSION_DENIED,
    LOCATION_DISABLED,
    UNAVAILABLE,
    GEOCODING_FAILED,
    LOCATION_TIMEOUT,
    OUTSIDE_SPAIN,
}

enum class CatalogUserMessage { OPEN_FAILED, LOCATION_DETECTED, PREFERENCES_SAVE_FAILED }

enum class PortalCatalogSectionKind {
    FAVORITES,
    RECENT,
    SELECTED_REGION,
    NATIONAL,
    REGION,
    OTHER_REGIONS,
}

data class PortalCatalogSection(
    val kind: PortalCatalogSectionKind,
    val items: List<PortalCatalogItem>,
    val regionCode: PortalRegionCode? = null,
)

data class PortalCatalogUiState(
    val searchText: String = "",
    val selectedRegion: PortalRegionCode = PortalRegionCode.SPAIN,
    val favoritePortalIds: Set<PortalId> = emptySet(),
    val recentPortalIds: List<PortalId> = emptyList(),
    val sections: List<PortalCatalogSection> = emptyList(),
    val locationState: CatalogLocationState = CatalogLocationState.IDLE,
    val userMessage: CatalogUserMessage? = null,
    val catalogLoading: Boolean = false,
    val filter: PortalCatalogFilter = PortalCatalogFilter.ALL,
    val searchRevision: Long = 0,
    val searchReset: Boolean = true,
    val regionScope: PortalCatalogRegionScope = PortalCatalogRegionScope.ALL,
    val onSelectRegionScope: (PortalCatalogRegionScope) -> Unit = {},
    val viewport: CatalogViewportState? = null,
    val intent: CatalogIntentPresentation? = null,
    val onTopic: (CatalogTopic?) -> Unit = {},
    val onVerified: () -> Unit = {},
)

@Suppress("TooManyFunctions")
class PortalCatalogViewModel(
    private val repository: PortalCatalogRepository,
    private val preferencesStore: CatalogPreferencesStore,
    private val regionDetector: RegionDetector,
    computationDispatcher: CoroutineDispatcher = Dispatchers.Default,
    catalogResources: Resources? = null,
) : ViewModel() {
    private val viewport = CatalogViewportState()
    private val searchText = MutableStateFlow(CatalogSearchUpdate("", 0, external = true))
    private val discovery = MutableStateFlow(CatalogDiscoveryPresentation())
    private val selectScope: (PortalCatalogRegionScope) -> Unit = { scope ->
        discovery.update { it.copy(regionScope = scope) }
    }
    private val selectTopic: (CatalogTopic?) -> Unit = { topic ->
        discovery.update { it.copy(topic = topic) }
    }
    private val selectVerified: () -> Unit = {
        discovery.update { it.copy(filter = PortalCatalogFilter.ALL, verifiedOnly = true) }
    }
    private val locationState = MutableStateFlow(CatalogLocationState.IDLE)
    private var detectionJob: Job? = null
    private val userMessage = MutableStateFlow<CatalogUserMessage?>(null)
    private val sectionCache = CatalogSectionCache(repository::portals)
    // CreationExtras holds application resources. Do not read or index anything on the UI caller.
    private val intentSearch by lazy {
        catalogResources?.let(repository::intentIndex)?.let(::CatalogDiscoveryEngine)
    }

    // Only actual catalog inputs rebuild/search the catalog. Location progress
    // and snackbar dismissal must not repeat normalization, sorting or grouping.
    private val content = combine(
        preferencesStore.preferences(repository.portalIds),
        searchText,
        discovery,
    ) { preferences, search, selection ->
        val query = PortalCatalogQuery(
            searchText = search.text,
            filter = selection.filter,
            topic = selection.topic,
            verifiedOnly = selection.verifiedOnly,
            regionScope = selection.regionScope,
            favoritePortalIds = preferences.favoritePortalIds,
            recentPortalIds = preferences.recentPortalIds,
            selectedRegion = preferences.selectedRegion,
        )
        val result = sectionCache.render(query, repository.bundledCatalogVersion, intentSearch)
        PortalCatalogUiState(
            searchText = search.text,
            selectedRegion = preferences.selectedRegion,
            favoritePortalIds = preferences.favoritePortalIds,
            recentPortalIds = preferences.recentPortalIds,
            filter = selection.filter,
            regionScope = selection.regionScope,
            onSelectRegionScope = selectScope,
            sections = result.sections,
            intent = result.intent,
            onTopic = selectTopic,
            onVerified = selectVerified,
            searchRevision = search.revision,
            searchReset = search.external,
            viewport = viewport,
        )
    }.flowOn(computationDispatcher)

    val state = combine(content, locationState, userMessage) { content, location, message ->
        content.copy(locationState = location, userMessage = message)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PortalCatalogUiState(
            catalogLoading = true, onSelectRegionScope = selectScope, viewport = viewport,
        ),
    )

    init {
        viewModelScope.launch {
            runCatchingMaintenancePreferencesWrite { preferencesStore.sanitize(repository.portalIds) }
        }
    }

    fun updateSearchText(value: String) {
        searchSink.publish(
            CatalogSearchUpdate(value, CatalogSearchClock.next(), external = true),
        )
    }

    internal val searchSink: CatalogSearchSink = object : CatalogSearchSink {
        override val latest: CatalogSearchUpdate get() = searchText.value

        override fun invoke(value: String) = updateSearchText(value)

        override fun publish(update: CatalogSearchUpdate) {
            val bounded = update.copy(text = update.text.boundedCatalogQuery())
            searchText.update { current -> if (bounded.revision > current.revision) bounded else current }
        }
    }

    fun selectFilter(value: PortalCatalogFilter) {
        if (value in quickCatalogFilters) discovery.update { it.copy(filter = value, verifiedOnly = false) }
    }

    fun selectRegion(region: PortalRegionCode) {
        detectionJob?.cancel()
        locationState.value = CatalogLocationState.IDLE
        viewModelScope.launch {
            runCatchingUserPreferencesWrite {
                preferencesStore.selectRegion(region, CatalogRegionSelectionSource.MANUAL)
            }
        }
    }

    fun toggleFavorite(portalId: PortalId) {
        if (portalId !in repository.portalIds) return
        viewModelScope.launch {
            runCatchingUserPreferencesWrite { preferencesStore.toggleFavorite(portalId) }
        }
    }

    fun recordOpened(portalId: PortalId) {
        if (portalId !in repository.portalIds) return
        viewModelScope.launch {
            runCatchingMaintenancePreferencesWrite { preferencesStore.recordRecent(portalId) }
        }
    }

    private suspend inline fun runCatchingUserPreferencesWrite(crossinline write: suspend () -> Unit) {
        try {
            write()
        } catch (_: IOException) {
            userMessage.value = CatalogUserMessage.PREFERENCES_SAVE_FAILED
        }
    }

    private suspend inline fun runCatchingMaintenancePreferencesWrite(crossinline write: suspend () -> Unit) {
        try {
            write()
        } catch (_: IOException) {
            // Nonessential maintenance/history writes degrade silently without crashing viewModelScope.
        }
    }

    fun detectRegion() {
        if (detectionJob?.isActive == true) return
        detectionJob = viewModelScope.launch {
            locationState.value = CatalogLocationState.LOADING
            try {
                val details = regionDetector.diagnose()
                currentCoroutineContext().ensureActive()
                when (val result = details.result) {
                    is RegionDetectionResult.Success -> {
                        preferencesStore.selectRegion(result.region, CatalogRegionSelectionSource.LOCATION)
                        locationState.value = CatalogLocationState.IDLE
                        userMessage.value = CatalogUserMessage.LOCATION_DETECTED
                    }
                    RegionDetectionResult.PermissionDenied -> locationState.value = CatalogLocationState.PERMISSION_DENIED
                    RegionDetectionResult.LocationDisabled -> locationState.value = CatalogLocationState.LOCATION_DISABLED
                    RegionDetectionResult.OutsideSpain -> locationState.value = CatalogLocationState.OUTSIDE_SPAIN
                    RegionDetectionResult.Unavailable -> locationState.value = when (details.failureReason) {
                        RegionDetectionFailureReason.GEOCODER_UNAVAILABLE,
                        RegionDetectionFailureReason.GEOCODER_TIMEOUT,
                        RegionDetectionFailureReason.GEOCODER_ERROR,
                        RegionDetectionFailureReason.REGION_UNRESOLVED -> CatalogLocationState.GEOCODING_FAILED
                        RegionDetectionFailureReason.LOCATION_TIMEOUT -> CatalogLocationState.LOCATION_TIMEOUT
                        else -> CatalogLocationState.UNAVAILABLE
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SecurityException) {
                locationState.value = CatalogLocationState.PERMISSION_DENIED
            } catch (_: Exception) {
                locationState.value = CatalogLocationState.UNAVAILABLE
            }
        }
    }

    fun onLocationPermissionDenied() {
        locationState.value = CatalogLocationState.PERMISSION_DENIED
    }

    fun dismissLocationMessage() {
        if (locationState.value != CatalogLocationState.LOADING) {
            locationState.value = CatalogLocationState.IDLE
        }
    }

    fun onOpenFailed() {
        userMessage.value = CatalogUserMessage.OPEN_FAILED
    }

    fun onUserMessageShown() {
        userMessage.value = null
    }

    class Factory(
        private val repository: PortalCatalogRepository,
        private val preferencesStore: CatalogPreferencesStore,
        private val regionDetector: RegionDetector,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T = create(modelClass, CreationExtras.Empty)

        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
            require(modelClass.isAssignableFrom(PortalCatalogViewModel::class.java))
            val resources = extras[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY]?.resources
            return PortalCatalogViewModel(
                repository, preferencesStore, regionDetector, catalogResources = resources,
            ) as T
        }
    }

}

internal fun buildPersonalizedPortalSections(
    items: List<PortalCatalogItem>,
    selectedRegion: PortalRegionCode,
    favoritePortalIds: Set<PortalId>,
    recentPortalIds: List<PortalId>,
    searching: Boolean,
): List<PortalCatalogSection> {
    if (searching) {
        val selectedItems = if (selectedRegion == PortalRegionCode.SPAIN) emptyList() else {
            items.filter { it.regionCode == selectedRegion }
        }
        val nationalItems = items.filter { it.regionCode == PortalRegionCode.SPAIN }
        val otherItems = items.filter {
            it.regionCode != PortalRegionCode.SPAIN && it.regionCode != selectedRegion
        }
        return buildList {
            if (selectedItems.isNotEmpty()) {
                add(
                    PortalCatalogSection(
                        PortalCatalogSectionKind.SELECTED_REGION,
                        selectedItems,
                        selectedRegion,
                    ),
                )
            }
            if (nationalItems.isNotEmpty()) {
                add(PortalCatalogSection(PortalCatalogSectionKind.NATIONAL, nationalItems))
            }
            if (otherItems.isNotEmpty()) {
                add(PortalCatalogSection(PortalCatalogSectionKind.OTHER_REGIONS, otherItems))
            }
        }
    }

    val byId = items.associateBy { it.portalId }
    val favorites = items.filter { it.portalId in favoritePortalIds }
    val recent = recentPortalIds.mapNotNull(byId::get)
    return buildList {
        if (favorites.isNotEmpty()) {
            add(PortalCatalogSection(PortalCatalogSectionKind.FAVORITES, favorites))
        }
        if (recent.isNotEmpty()) {
            add(PortalCatalogSection(PortalCatalogSectionKind.RECENT, recent))
        }
        if (selectedRegion != PortalRegionCode.SPAIN) {
            val regional = items.filter { it.regionCode == selectedRegion }
            if (regional.isNotEmpty()) {
                add(
                    PortalCatalogSection(
                        PortalCatalogSectionKind.SELECTED_REGION,
                        regional,
                        selectedRegion,
                    ),
                )
            }
        }
        val national = items.filter { it.regionCode == PortalRegionCode.SPAIN }
        if (national.isNotEmpty()) {
            add(PortalCatalogSection(PortalCatalogSectionKind.NATIONAL, national))
        }
        if (selectedRegion == PortalRegionCode.SPAIN) {
            PortalRegionCode.selectableRegions.forEach { region ->
                val regional = items.filter { it.regionCode == region }
                if (regional.isNotEmpty()) {
                    add(
                        PortalCatalogSection(
                            PortalCatalogSectionKind.REGION,
                            regional,
                            region,
                        ),
                    )
                }
            }
        } else {
            val otherRegions = items.filter {
                it.regionCode != PortalRegionCode.SPAIN && it.regionCode != selectedRegion
            }
            if (otherRegions.isNotEmpty()) {
                add(PortalCatalogSection(PortalCatalogSectionKind.OTHER_REGIONS, otherRegions))
            }
        }
    }
}

internal val catalogCollectionFilters = listOf(
    PortalCatalogFilter.ALL, PortalCatalogFilter.FAVORITES, PortalCatalogFilter.RECENT,
)
internal val catalogServiceFilters = listOf(
    PortalCatalogFilter.CERTIFICATE_ACCESS, PortalCatalogFilter.ELECTRONIC_SIGNATURE,
)
internal val quickCatalogFilters = catalogCollectionFilters + catalogServiceFilters

internal fun buildFilteredPortalSections(
    items: List<PortalCatalogItem>,
    query: PortalCatalogQuery,
): List<PortalCatalogSection> = when (query.filter) {
    PortalCatalogFilter.FAVORITES -> flatPortalSection(PortalCatalogSectionKind.FAVORITES, items)
    PortalCatalogFilter.RECENT -> flatPortalSection(PortalCatalogSectionKind.RECENT, items)
    PortalCatalogFilter.CERTIFICATE_ACCESS, PortalCatalogFilter.ELECTRONIC_SIGNATURE ->
        flatPortalSection(PortalCatalogSectionKind.OTHER_REGIONS, items)
    else -> buildPersonalizedPortalSections(
        items,
        query.selectedRegion ?: PortalRegionCode.SPAIN,
        query.favoritePortalIds,
        query.recentPortalIds,
        canonicalCatalogSearch(query.searchText).isNotEmpty(),
    )
}

private fun flatPortalSection(
    kind: PortalCatalogSectionKind,
    items: List<PortalCatalogItem>,
): List<PortalCatalogSection> =
    if (items.isEmpty()) emptyList() else listOf(PortalCatalogSection(kind, items))
