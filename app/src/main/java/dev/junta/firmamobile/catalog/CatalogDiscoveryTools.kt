package dev.junta.firmamobile.catalog

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.catalog.search.CatalogSuggestions
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.cobrePress

private const val FOUR_CHOICES = 4
private const val TWO_CHOICES = 2

private data class CatalogChoice(val active: Boolean, val label: Int, val tag: String, val click: () -> Unit)

@Composable
internal fun CatalogSegments(state: CatalogFilterPresentation, onSelect: (PortalCatalogFilter) -> Unit) {
    val verified = state.intent?.verifiedOnly == true
    val choices = listOf(
        CatalogChoice(state.filter == PortalCatalogFilter.ALL && !verified, R.string.catalog_filter_all, "ALL") {
            onSelect(PortalCatalogFilter.ALL)
        },
        CatalogChoice(state.filter == PortalCatalogFilter.FAVORITES, R.string.catalog_section_favorites, "FAVORITES") {
            onSelect(PortalCatalogFilter.FAVORITES)
        },
        CatalogChoice(state.filter == PortalCatalogFilter.RECENT, R.string.catalog_section_recent, "RECENT") {
            onSelect(PortalCatalogFilter.RECENT)
        },
        CatalogChoice(verified, R.string.v15_portal_verified, "VERIFIED", state.onVerified),
    )
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("catalog-segments").padding(4.dp)) {
            val scale = LocalDensity.current.fontScale
            val count = when {
                maxWidth >= 336.dp * scale -> FOUR_CHOICES
                maxWidth >= 196.dp * scale -> TWO_CHOICES
                else -> 1
            }
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                choices.chunked(count).forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        line.forEach { Segment(it, Modifier.weight(1f)) }
                    }
                }
            }
        }
        if (verified) {
            Text(
                stringResource(R.string.v15_portal_legend),
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun Segment(choice: CatalogChoice, modifier: Modifier) {
    val line = Firma.border
    val accent = Firma.accentText
    val target = if (choice.active) 1f else 0f
    val progress = if (LocalReduceMotion.current) null else animateFloatAsState(target, label = "catalog-tab")
    Surface(
        selected = choice.active,
        onClick = choice.click,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.heightIn(min = 48.dp).cobrePress().testTag("catalog-filter-" + choice.tag).drawBehind {
            val y = size.height - 2.dp.toPx()
            drawLine(line, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
            val half = (center.x - 6.dp.toPx()) * (progress?.value ?: target)
            if (half > 0f) {
                drawLine(accent, Offset(center.x - half, y), Offset(center.x + half, y), 3.dp.toPx(), StrokeCap.Round)
            }
        },
        color = Color.Transparent,
        contentColor = if (choice.active) accent else JuntaMutedInk,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
            Text(
                stringResource(choice.label),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelLarge,
                fontSize = 14.sp,
                letterSpacing = (-0.3).sp,
                fontWeight = if (choice.active) FontWeight.Bold else FontWeight.Medium,
            )
        }
    }
}

@Composable
internal fun CatalogSuggestionRail(
    index: CatalogSuggestions?,
    input: CatalogAddressInput,
    select: (String) -> Unit,
) {
    if (index == null || !input.allowsSuggestions) return
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val labels = remember(index, input.text, locale) {
        index.completions(input.text, locale)
    }
    if (labels.isEmpty()) return
    DiscoveryRail(Modifier.padding(top = 4.dp).testTag("catalog-suggestions")) {
        labels.forEachIndexed { position, label ->
            Surface(
                onClick = { select(label) },
                modifier = Modifier.heightIn(min = 48.dp).cobrePress().testTag("catalog-suggestion-$position"),
                shape = RoundedCornerShape(18.dp),
                color = Firma.surface,
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        label.replaceFirstChar { it.titlecase(locale) },
                        style = MaterialTheme.typography.labelLarge,
                        color = Firma.accentText,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoveryRail(modifier: Modifier, content: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    val surface = JuntaPaper
    Row(
        modifier.fillMaxWidth().drawWithContent {
            drawContent()
            if (scroll.canScrollForward) {
                val width = 24.dp.toPx()
                val left = size.width - width
                val brush = Brush.horizontalGradient(listOf(surface.copy(alpha = 0f), surface), left, size.width)
                drawRect(brush, Offset(left, 0f), Size(width, size.height))
            }
        }.horizontalScroll(scroll).padding(end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}
