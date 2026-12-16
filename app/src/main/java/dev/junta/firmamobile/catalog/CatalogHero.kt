package dev.junta.firmamobile.catalog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.shell.LocalShellSlots
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress

private const val DOCKED_TITLE_WEIGHT = 1.45f

/** Keep both columns readable; at large type the region pill flows below the title. */
@Composable
internal fun CatalogHero(
    regionName: String,
    serviceCount: Int?,
    onBack: () -> Unit,
    onChangeRegion: () -> Unit,
) {
    val stack = catalogUsesWrappedLayout()
    val docked = LocalShellSlots.current != null
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!docked) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp).cobrePress()) {
                    Icon(
                        painter = painterResource(R.drawable.ic_ui_arrow_back),
                        contentDescription = stringResource(R.string.catalog_back_to_certificate),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Column(Modifier.weight(if (docked) DOCKED_TITLE_WEIGHT else 1f)) {
                Text(
                    text = stringResource(R.string.catalog_title),
                    // Reserve the entire column: rounding an intrinsic text width may clip the last glyph.
                    modifier = Modifier.fillMaxWidth().testTag("catalog-title").semantics { heading() },
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (docked) 22.sp else 20.sp,
                    lineHeight = 26.sp,
                    letterSpacing = (-0.75).sp,
                )
                serviceCount?.let {
                    Text(
                        text = pluralStringResource(R.plurals.catalog_section_service_count, it, it),
                        color = JuntaMutedInk,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    )
                }
            }
            if (!stack) CatalogRegionPill(regionName, onChangeRegion, Modifier.weight(1f))
        }
        if (stack) CatalogRegionPill(regionName, onChangeRegion, Modifier.fillMaxWidth())
    }
}

@Composable
private fun CatalogRegionPill(name: String, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 48.dp).cobrePress().testTag("catalog-region-selector"),
        shape = RoundedCornerShape(18.dp),
        color = Firma.surface,
        contentColor = JuntaInk,
        border = BorderStroke(1.dp, Firma.border),
        shadowElevation = 1.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(painterResource(R.drawable.ic_ui_location), null, Modifier.size(18.dp), tint = Firma.accentText)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.labelLarge, fontSize = 14.sp)
                Text(
                    stringResource(R.string.catalog_region_change),
                    style = MaterialTheme.typography.labelMedium,
                    color = Firma.accentText,
                )
            }
            Icon(painterResource(R.drawable.ic_ui_expand_more), null, Modifier.size(16.dp))
        }
    }
}
