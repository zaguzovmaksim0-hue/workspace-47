package dev.junta.firmamobile.catalog.search

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.catalog.PortalCatalogRegionScope

@Composable
internal fun CatalogNationalAction(
    escape: CatalogNationalEscape,
    onSelectScope: (PortalCatalogRegionScope) -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = escape.title(locale),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = { escape.expand(onSelectScope) },
            modifier = Modifier.padding(vertical = 6.dp).heightIn(min = 48.dp).testTag("catalog-all-spain"),
        ) {
            Text(escape.label(locale), textAlign = TextAlign.Center)
        }
        Text(
            text = escape.hint(locale),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
    }
}
