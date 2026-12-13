package dev.junta.firmamobile.catalog

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.effectiveHomeLocale
import dev.junta.firmamobile.catalog.search.CatalogMatchReason
import dev.junta.firmamobile.ui.FirmaKey
import dev.junta.firmamobile.ui.FirmaDivider
import dev.junta.firmamobile.ui.FirmaKeyStyle
import dev.junta.firmamobile.ui.FirmaLed
import dev.junta.firmamobile.ui.FirmaLedState
import dev.junta.firmamobile.ui.firmaMono
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val STAR_POP_MILLIS = 420
private const val STAR_POP_PEAK_AT = STAR_POP_MILLIS / 3
private const val STAR_POP_DIP_AT = STAR_POP_MILLIS * 2 / 3
private const val STAR_POP_PEAK = 1.28f
private const val STAR_POP_DIP = 0.92f

/**
 * One catalog row: the verification LED, name, organisation and domain open the site; the star
 * key keeps it at hand without opening the site.
 */
@Suppress("LongParameterList", "FunctionNaming")
@Composable
internal fun CatalogPortalCard(
    portal: PortalCatalogItem,
    isFavorite: Boolean,
    onOpen: (PortalCatalogItem) -> Unit,
    onToggleFavorite: (PortalCatalogItem) -> Unit,
    modifier: Modifier = Modifier,
    reason: CatalogMatchReason? = null,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier.weight(1f)
                    .testTag("catalog-card-${portal.portalId.value}"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CatalogPortalOpenSurface(
                    portal = portal,
                    onOpen = { onOpen(portal) },
                    reason = reason,
                    modifier = Modifier.weight(1f),
                )
                CatalogFavoriteStar(
                    displayName = portal.displayName,
                    isFavorite = isFavorite,
                    onToggle = { onToggleFavorite(portal) },
                    modifier = Modifier.align(Alignment.Top).padding(top = 8.dp),
                    tag = "catalog-favorite-${portal.portalId.value}",
                )
            }
        }
        FirmaDivider(modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Suppress("FunctionNaming")
@Composable
private fun CatalogPortalOpenSurface(
    portal: PortalCatalogItem,
    onOpen: () -> Unit,
    reason: CatalogMatchReason?,
    modifier: Modifier = Modifier,
) {
    val verified = portal.supportStatus == PortalSupportStatus.VERIFIED_E2E
    val ink = if (portal.canOpen) JuntaInk else JuntaMutedInk
    Row(
        modifier = modifier
            .heightIn(min = 72.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = androidx.compose.material3.ripple(),
                enabled = portal.canOpen,
                role = Role.Button,
                onClickLabel = stringResource(R.string.catalog_open_site),
                onClick = onOpen,
            )
            .testTag("catalog-open-${portal.portalId.value}")
            .padding(start = 2.dp, top = 14.dp, end = 4.dp, bottom = 14.dp),
    ) {
        FirmaLed(
            state = if (verified) FirmaLedState.ON else FirmaLedState.OFF,
            modifier = Modifier.padding(top = 7.dp),
            animate = false,
        )
        Spacer(modifier = Modifier.width(16.dp))
        CatalogPortalTexts(portal, ink, reason, modifier = Modifier.weight(1f))
    }
}

/** The card shares its width with the star and LED. Even a regular viewport can
 * leave too little room for a full authority name and the identifying territory. */
@Suppress("FunctionNaming")
@Composable
private fun CatalogPortalTexts(
    portal: PortalCatalogItem,
    ink: Color,
    reason: CatalogMatchReason?,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            text = portal.displayName,
            color = ink,
            style = MaterialTheme.typography.titleMedium,
            fontSize = 15.sp,
            lineHeight = 20.sp,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = portal.organizationLine(),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.5.sp,
            lineHeight = 18.sp,
        )
        if (reason != null) {
            Text(
                text = reason.text(effectiveHomeLocale(LocalConfiguration.current)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    .testTag("catalog-reason-${portal.portalId.value}"),
            )
        }
        portal.destinationUrl.host?.let { host ->
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (host.equals(portal.entryUrl.host, ignoreCase = true)) host
                    else stringResource(R.string.catalog_destination_host, host),
                color = JuntaMutedInk,
                style = firmaMono(12.sp),
                // At fractional type scales, an intrinsic-width box can clip the final glyph.
                // Reserve the available text column for the full, unmodified host.
                modifier = Modifier.fillMaxWidth(),
                lineHeight = 16.sp,
            )
        }
        CatalogCapabilityBadges(portal)
        CatalogPortalVerifiedLine(portal)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CatalogCapabilityBadges(portal: PortalCatalogItem) {
    val badges = remember(portal) { portal.discoveryBadges() }
    if (badges.isEmpty()) return
    FlowRow(
        modifier = Modifier.padding(top = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        badges.forEach { badge ->
            val label = when (badge) {
                PortalServiceCapability.CERTIFICATE_ACCESS -> R.string.catalog_discovery_certificate
                PortalServiceCapability.ELECTRONIC_SIGNATURE -> R.string.catalog_discovery_signature
            }
            Text(
                text = stringResource(label),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.background(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.shapes.small)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

/** Organisation, with the territory only when the organisation's name does not already say it. */
private fun PortalCatalogItem.organizationLine(): String =
    if (territory.isBlank() || organization.contains(territory, ignoreCase = true)) {
        organization
    } else {
        "$organization · $territory"
    }

/** Star key: light when off, orange when the site is kept, with a small pop on change. */
@Suppress("FunctionNaming")
@Composable
private fun CatalogFavoriteStar(
    displayName: String,
    isFavorite: Boolean,
    onToggle: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(
        if (isFavorite) R.string.catalog_favorite_remove_description else R.string.catalog_favorite_add_description,
        displayName,
    )
    val haptics = LocalHapticFeedback.current
    val interaction = remember { MutableInteractionSource() }
    // The tagged 48dp target owns the sole click action; the animated key is only its face.
    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(tag)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClickLabel = label,
                onClick = {
                    onToggle()
                    haptics.performHapticFeedback(
                        if (isFavorite) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn,
                    )
                },
            )
            .semantics {
                contentDescription = label
                selected = isFavorite
            },
        contentAlignment = Alignment.Center,
    ) {
        CatalogFavoriteStarFace(isFavorite, interaction)
    }
}

@Composable
private fun CatalogFavoriteStarFace(
    isFavorite: Boolean,
    interaction: MutableInteractionSource,
) {
    val pop = remember { Animatable(1f) }
    var shownFavorite by remember { mutableStateOf(isFavorite) }
    LaunchedEffect(isFavorite) {
        if (isFavorite == shownFavorite) return@LaunchedEffect
        shownFavorite = isFavorite
        pop.animateTo(
            targetValue = 1f,
            animationSpec = keyframes {
                durationMillis = STAR_POP_MILLIS
                STAR_POP_PEAK at STAR_POP_PEAK_AT
                STAR_POP_DIP at STAR_POP_DIP_AT
            },
        )
    }
    val style = if (isFavorite) FirmaKeyStyle.ORANGE else FirmaKeyStyle.LIGHT
    FirmaKey(
        onClick = null,
        style = style,
        shape = CircleShape,
        modifier = Modifier.size(width = 38.dp, height = 41.dp),
        interactionSource = interaction,
    ) {
        Icon(
            painter = painterResource(if (isFavorite) R.drawable.ic_ui_star else R.drawable.ic_ui_star_outline),
            contentDescription = null,
            tint = if (isFavorite) Firma.keyOrangeInk else JuntaMutedInk,
            modifier = Modifier.size(19.dp).graphicsLayer {
                scaleX = pop.value
                scaleY = pop.value
            },
        )
    }
}

/** Only an end-to-end verification earns the date line; the catalog notice explains what it means. */
@Suppress("FunctionNaming")
@Composable
private fun CatalogPortalVerifiedLine(portal: PortalCatalogItem) {
    val verifiedOn = portal.lastVerifiedOn?.takeIf { portal.supportStatus == PortalSupportStatus.VERIFIED_E2E }
        ?: return
    val locale = effectiveHomeLocale(LocalConfiguration.current)
    val date = remember(verifiedOn, locale) {
        verifiedOn.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
    }
    Row(
        modifier = Modifier.padding(top = 6.dp).testTag("catalog-status-${portal.portalId.value}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_ui_check_circle),
            contentDescription = null,
            tint = Firma.led,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.catalog_verified_on, date),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodySmall,
            fontSize = 12.5.sp,
            modifier = Modifier.testTag("catalog-verified-on-${portal.portalId.value}"),
        )
    }
}
