package dev.junta.firmamobile.catalog

import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaPaper
import java.text.Normalizer
import java.util.Locale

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

internal fun filterRegionPickerRegions(
    selected: PortalRegionCode,
    query: String,
    localizedNames: Map<PortalRegionCode, String>,
    spanishNames: Map<PortalRegionCode, String>,
): List<PortalRegionCode> {
    val normalized = normalizeRegionPickerQuery(query)
    regionAcronyms[normalized]?.let { return listOf(it) }
    val ordered = listOf(selected) + PortalRegionCode.entries.filterNot { it == selected }
    return ordered.filter { region ->
        normalized.isEmpty() || (listOfNotNull(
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

/** A pinned search header stays available while the other sheet content scrolls. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RegionPickerSearchContent(
    selectedRegion: PortalRegionCode,
    nameResources: Map<PortalRegionCode, Int>,
    heading: @Composable () -> Unit,
    location: @Composable () -> Unit,
    option: @Composable (PortalRegionCode, String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val localizedNames = nameResources.mapValues { (_, resource) -> stringResource(resource) }
    val spanishNames = regionPickerSpanishNames(nameResources)
    val regions = remember(selectedRegion, query, localizedNames, spanishNames) {
        filterRegionPickerRegions(selectedRegion, query, localizedNames, spanishNames)
    }
    val listState = rememberLazyListState()
    val updateQuery: (String) -> Unit = { value ->
        query = value
        // Start the new result set at the search header, after heading and location.
        listState.requestScrollToItem(2)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag("region-picker-list"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.Top,
    ) {
        item(key = "heading") {
            Column(Modifier.padding(bottom = 4.dp)) { heading() }
        }
        item(key = "location") {
            Column(Modifier.padding(bottom = 4.dp)) { location() }
        }
        stickyHeader(key = "search") {
            Box(Modifier.fillMaxWidth().background(JuntaPaper)) {
                RegionPickerSearchField(query, updateQuery)
            }
        }
        if (regions.isEmpty()) {
            item(key = "empty") {
                Column(Modifier.padding(top = 4.dp)) { RegionPickerNoMatches { updateQuery("") } }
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
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().background(JuntaPaper).testTag("region-picker-search"),
        label = { Text(stringResource(R.string.wave18_region_picker_search)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier.testTag("region-picker-search-clear"),
                ) {
                    Icon(
                        painterResource(R.drawable.ic_ui_close),
                        contentDescription = stringResource(R.string.wave18_region_picker_clear),
                    )
                }
            }
        },
    )
}

@Composable
private fun RegionPickerNoMatches(onClear: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().testTag("region-picker-empty")) {
        Text(
            stringResource(R.string.wave18_region_picker_no_matches),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        TextButton(onClick = onClear, modifier = Modifier.testTag("region-picker-empty-clear")) {
            Text(stringResource(R.string.wave18_region_picker_clear))
        }
    }
}
