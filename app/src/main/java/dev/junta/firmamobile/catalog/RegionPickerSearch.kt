package dev.junta.firmamobile.catalog

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import java.text.Normalizer
import java.util.Locale

private val regionDiacritics = Regex("\\p{M}+")
private val regionWhitespace = Regex("[\\s\\p{Z}]+")

internal fun normalizeRegionPickerQuery(value: String): String =
    Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(regionDiacritics, "")
        .replace(regionWhitespace, " ")
        .trim()

// The default Spanish display resources intentionally use these co-official names.
private val additionalSpanishNames = mapOf(
    PortalRegionCode.BALEARIC_ISLANDS to "Islas Baleares",
    PortalRegionCode.VALENCIAN_COMMUNITY to "Comunidad Valenciana",
)

internal fun filterRegionPickerRegions(
    selected: PortalRegionCode,
    query: String,
    localizedNames: Map<PortalRegionCode, String>,
    spanishNames: Map<PortalRegionCode, String>,
): List<PortalRegionCode> {
    val normalized = normalizeRegionPickerQuery(query)
    val ordered = listOf(selected) + PortalRegionCode.entries.filterNot { it == selected }
    return ordered.filter { region ->
        normalized.isEmpty() || listOfNotNull(
            localizedNames[region], spanishNames[region], additionalSpanishNames[region],
        ).any { normalizeRegionPickerQuery(it).contains(normalized) }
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

/** A single scroll surface keeps every action reachable even with a short IME viewport. */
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
    LazyColumn(
        modifier = Modifier.fillMaxWidth().imePadding().testTag("region-picker-list"),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item(key = "heading") { heading() }
        item(key = "location") { location() }
        item(key = "search") { RegionPickerSearchField(query, { query = it }) }
        if (regions.isEmpty()) {
            item(key = "empty") { RegionPickerNoMatches { query = "" } }
        }
        items(regions, key = { it.wireValue }, contentType = { "region-option" }) { region ->
            option(region, localizedNames.getValue(region))
        }
    }
}

@Composable
private fun RegionPickerSearchField(query: String, onQueryChange: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = Modifier.fillMaxWidth().testTag("region-picker-search"),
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
        Text(stringResource(R.string.wave18_region_picker_no_matches))
        TextButton(onClick = onClear, modifier = Modifier.testTag("region-picker-empty-clear")) {
            Text(stringResource(R.string.wave18_region_picker_clear))
        }
    }
}
