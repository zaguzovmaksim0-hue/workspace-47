package dev.junta.firmamobile.catalog

import android.content.res.Configuration
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.cobrePress
import java.text.Normalizer
import java.util.Locale

private const val MAX_REGION_PICKER_QUERY_LENGTH = 180
private val regionDiacritics = Regex("\\p{M}+")
private val regionSeparators = Regex("[\\s\\p{Z}\\p{P}]+")

internal fun normalizeRegionPickerQuery(value: String): String =
    Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(regionDiacritics, "")
        .replace(regionSeparators, " ")
        .trim()

// Search aliases are independent of the current display locale.
private val regionalNames = mapOf(
    PortalRegionCode.ANDALUSIA to listOf("Andalucía"),
    PortalRegionCode.ARAGON to listOf("Aragón"),
    PortalRegionCode.ASTURIAS to listOf("Asturies", "Principado de Asturias"),
    PortalRegionCode.CANTABRIA to listOf("Cantabria"),
    PortalRegionCode.CASTILE_AND_LEON to listOf("Castilla y León"),
    PortalRegionCode.CASTILE_LA_MANCHA to listOf("Castilla-La Mancha"),
    PortalRegionCode.CANARY_ISLANDS to listOf("Canarias"),
    PortalRegionCode.CATALONIA to listOf("Catalunya"),
    PortalRegionCode.EXTREMADURA to listOf("Extremadura"),
    PortalRegionCode.GALICIA to listOf("Galiza"),
    PortalRegionCode.BALEARIC_ISLANDS to listOf("Illes Balears", "Balears", "Islas Baleares"),
    PortalRegionCode.MURCIA to listOf("Murcia"),
    PortalRegionCode.MADRID to listOf("Madrid"),
    PortalRegionCode.NAVARRE to listOf("Nafarroa"),
    PortalRegionCode.BASQUE_COUNTRY to listOf("Euskadi", "Euskal Herria"),
    PortalRegionCode.LA_RIOJA to listOf("La Rioja"),
    PortalRegionCode.VALENCIAN_COMMUNITY to listOf("Comunitat Valenciana", "País Valencià", "Comunidad Valenciana"),
    PortalRegionCode.CEUTA to listOf("Ceuta"),
    PortalRegionCode.MELILLA to listOf("Melilla"),
)

// Only whole normalized acronym queries use this explicit, conservative allowlist.
private val regionAcronyms = mapOf(
    "clm" to PortalRegionCode.CASTILE_LA_MANCHA,
    "cyl" to PortalRegionCode.CASTILE_AND_LEON,
    "pv" to PortalRegionCode.BASQUE_COUNTRY,
    "ib" to PortalRegionCode.BALEARIC_ISLANDS,
    "cv" to PortalRegionCode.VALENCIAN_COMMUNITY,
    "rm" to PortalRegionCode.MURCIA,
)

// Null means the last paste was rejected. A controlled BasicTextField may echo
// the resulting empty editor on focus loss; only an explicit clear may dismiss it.
internal fun nextRegionPickerDraft(previous: String?, value: String): String? = when {
    previous == null && value.isEmpty() -> null
    value.length > MAX_REGION_PICKER_QUERY_LENGTH -> null
    else -> value
}

internal fun filterRegionPickerRegions(
    selected: PortalRegionCode,
    query: String,
    localizedNames: Map<PortalRegionCode, String>,
    spanishNames: Map<PortalRegionCode, String>,
): List<PortalRegionCode> {
    if (query.length > MAX_REGION_PICKER_QUERY_LENGTH) return emptyList()
    val normalized = normalizeRegionPickerQuery(query)
    val suggestions = PortalRegionResolver.pickerSuggestions(query)
    val ordered = listOf(selected) + PortalRegionCode.entries.filterNot { it == selected }
    return regionAcronyms[normalized]?.let { listOf(it) } ?: ordered.filter { region ->
        normalized.isEmpty() || region in suggestions || (listOfNotNull(
            localizedNames[region], spanishNames[region],
        ) + regionalNames[region].orEmpty()).any { normalizeRegionPickerQuery(it).contains(normalized) }
    }
}

@Composable
private fun regionPickerSpanishNames(nameResources: Map<PortalRegionCode, Int>): Map<PortalRegionCode, String> {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration, nameResources) {
        val spanish = context.createConfigurationContext(
            Configuration(configuration).apply { setLocale(Locale.forLanguageTag("es-ES")) },
        )
        nameResources.mapValues { (_, resource) -> spanish.getString(resource) }
    }
}

private const val REGION_PICKER_SIDE_BY_SIDE_WIDTH_DP = 600
private const val REGION_PICKER_SEARCH_WEIGHT = 2f
private const val REGION_PICKER_RESULTS_WEIGHT = 3f

internal data class RegionPickerLayout(
    val sideBySide: Boolean,
    val showDragHandle: Boolean,
) {
    init {
        require(!sideBySide || !showDragHandle) {
            "Side-by-side landscape region picker must omit the drag handle to preserve vertical height."
        }
    }

    companion object {
        fun resolve(isLandscape: Boolean, screenWidthDp: Int): RegionPickerLayout = RegionPickerLayout(
            sideBySide = isLandscape && screenWidthDp >= REGION_PICKER_SIDE_BY_SIDE_WIDTH_DP,
            showDragHandle = !isLandscape,
        )
    }
}

/** The search has its own layout slot, so scroll and IME relocation cannot clip it. */
@Composable
internal fun RegionPickerSearchContent(
    selectedRegion: PortalRegionCode,
    nameResources: Map<PortalRegionCode, Int>,
    heading: @Composable () -> Unit,
    location: @Composable () -> Unit,
    option: @Composable (PortalRegionCode, String) -> Unit,
) {
    // A rejected paste is represented by null, never a saved or searchable prefix.
    var query by rememberSaveable { mutableStateOf<String?>("") }
    val localizedNames = nameResources.mapValues { (_, resource) -> stringResource(resource) }
    val spanishNames = regionPickerSpanishNames(nameResources)
    val regions = remember(selectedRegion, query, localizedNames, spanishNames) {
        query?.let { filterRegionPickerRegions(selectedRegion, it, localizedNames, spanishNames) }.orEmpty()
    }
    val listState = rememberLazyListState()
    val setQuery: (String?) -> Unit = { value ->
        query = value
        // Start each new result set after the scrollable heading and location action.
        listState.requestScrollToItem(2)
    }
    val editQuery: (String) -> Unit = { value -> setQuery(nextRegionPickerDraft(query, value)) }
    val configuration = LocalConfiguration.current
    val layout = RegionPickerLayout.resolve(
        isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE,
        screenWidthDp = configuration.screenWidthDp,
    )
    val results: @Composable (Modifier) -> Unit = { modifier ->
        RegionPickerResults(
            listState, regions, localizedNames, heading, location, option,
            empty = { RegionPickerNoMatches(query == null) { setQuery("") } },
            modifier = modifier,
        )
    }
    // A short landscape IME leaves room for one row, not a vertical stack of two targets.
    if (layout.sideBySide) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(REGION_PICKER_SEARCH_WEIGHT).padding(horizontal = 18.dp)) {
                RegionPickerSearchField(query.orEmpty(), editQuery)
            }
            results(Modifier.weight(REGION_PICKER_RESULTS_WEIGHT))
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                RegionPickerSearchField(query.orEmpty(), editQuery)
            }
            results(Modifier.weight(1f))
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun RegionPickerResults(
    listState: LazyListState,
    regions: List<PortalRegionCode>,
    localizedNames: Map<PortalRegionCode, String>,
    heading: @Composable () -> Unit,
    location: @Composable () -> Unit,
    option: @Composable (PortalRegionCode, String) -> Unit,
    empty: @Composable () -> Unit,
    modifier: Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().testTag("region-picker-list"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        item(key = "heading") {
            Column(Modifier.padding(bottom = 4.dp)) { heading() }
        }
        item(key = "location") {
            Column(Modifier.padding(bottom = 4.dp)) { location() }
        }
        if (regions.isEmpty()) {
            item(key = "empty") {
                Column(Modifier.padding(top = 4.dp)) { empty() }
            }
        }
        items(regions, key = { it.wireValue }, contentType = { "region-option" }) { region ->
            Column(Modifier.padding(top = 4.dp)) { option(region, localizedNames.getValue(region)) }
        }
    }
}

@Composable
private fun RegionPickerSearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    val label = stringResource(R.string.wave18_region_picker_search)
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(20.dp)
    var focused by remember { mutableStateOf(false) }
    BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .semantics { contentDescription = label }
            .testTag("region-picker-search"),
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
        cursorBrush = SolidColor(colors.primary),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        decorationBox = { inner ->
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .background(Firma.surface, shape)
                    .border(if (focused) 2.dp else 1.dp, if (focused) Firma.accentText else Firma.border, shape)
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(vertical = 4.dp)) {
                    if (query.isEmpty()) {
                        Text(
                            label,
                            modifier = Modifier.clearAndSetSemantics {},
                            color = colors.onSurfaceVariant,
                            // Wrap the full region/province hint at large font scales.
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                    inner()
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.size(48.dp).cobrePress().testTag("region-picker-search-clear"),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_ui_close),
                            contentDescription = stringResource(R.string.wave18_region_picker_clear),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun RegionPickerNoMatches(tooLong: Boolean, onClear: () -> Unit) {
    val message = if (tooLong) R.string.wave18_region_picker_too_long else R.string.wave18_region_picker_no_matches
    Column(modifier = Modifier.fillMaxWidth().testTag("region-picker-empty")) {
        Text(
            stringResource(message),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        TextButton(onClick = onClear, modifier = Modifier.testTag("region-picker-empty-clear")) {
            Text(stringResource(R.string.wave18_region_picker_clear))
        }
    }
}
