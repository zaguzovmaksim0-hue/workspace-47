package dev.junta.firmamobile.catalog

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import dev.junta.firmamobile.ui.FirmaLed
import dev.junta.firmamobile.ui.FirmaLedState
import dev.junta.firmamobile.ui.firmaMono
import dev.junta.firmamobile.ui.shell.LocalReduceMotion
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.cobrePress
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val STAR_POP_MILLIS = 420
private const val STAR_POP_PEAK_AT = STAR_POP_MILLIS / 3
private const val STAR_POP_DIP_AT = STAR_POP_MILLIS * 2 / 3
private const val STAR_POP_PEAK = 1.28f
private const val STAR_POP_DIP = 0.92f

/**
 * A single open surface shows the actual destination. The independent 48 dp star never navigates.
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
    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().testTag("catalog-card-${portal.portalId.value}"),
            verticalAlignment = Alignment.Top,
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
                modifier = Modifier.padding(top = 10.dp),
                tag = "catalog-favorite-${portal.portalId.value}",
            )
        }
        HorizontalDivider(color = Firma.border)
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
            .cobrePress()
            .clip(RoundedCornerShape(16.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = androidx.compose.material3.ripple(),
                enabled = portal.canOpen,
                role = Role.Button,
                onClickLabel = stringResource(R.string.catalog_open_site),
                onClick = onOpen,
            )
            .testTag("catalog-open-${portal.portalId.value}")
            .padding(top = 12.dp, end = 3.dp, bottom = 12.dp),
    ) {
        if (!catalogUsesWrappedLayout()) InstitutionMark(portal.governmentLevel)
        if (verified && portal.lastVerifiedOn == null) {
            FirmaLed(state = FirmaLedState.ON, modifier = Modifier.padding(top = 7.dp), animate = false)
            Spacer(modifier = Modifier.width(10.dp))
        }
        CatalogPortalTexts(portal, ink, reason, modifier = Modifier.weight(1f))
    }
}

/** Decorative only: the actual authority and destination are always printed beside it. */
@Composable
private fun InstitutionMark(level: PortalGovernmentLevel) {
    val (icon, tint) = when (level) {
        PortalGovernmentLevel.STATE -> R.drawable.ic_ui_globe to Firma.accentText
        PortalGovernmentLevel.AUTONOMOUS_COMMUNITY -> R.drawable.ic_ui_location to Firma.statusText
        PortalGovernmentLevel.LOCAL_ADMINISTRATION -> R.drawable.ic_ui_location to Firma.accentText
        PortalGovernmentLevel.UNIVERSITY -> R.drawable.ic_ui_document to Firma.statusText
        PortalGovernmentLevel.PUBLIC_INSTITUTION -> R.drawable.ic_ui_document to Firma.accentText
    }
    Surface(
        modifier = Modifier.size(46.dp),
        color = Firma.surface,
        border = BorderStroke(1.dp, Firma.border),
        shadowElevation = 1.dp,
        shape = RoundedCornerShape(16.dp),
    ) {
        Icon(painterResource(icon), null, Modifier.padding(12.dp), tint = tint)
    }
    Spacer(Modifier.width(12.dp))
}

/** Authority, match and host must remain legible at 200% without ellipsizing the address. */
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
            fontSize = 16.sp,
            lineHeight = 20.sp,
            letterSpacing = (-0.3).sp,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = portal.organizationLine(),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodyMedium,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            modifier = Modifier.fillMaxWidth(),
        )
        if (reason != null) {
            Text(
                text = reason.text(effectiveHomeLocale(LocalConfiguration.current)),
                style = MaterialTheme.typography.labelLarge,
                color = Firma.accentText,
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
                color = Firma.secondary,
                modifier = Modifier.background(Firma.elevated, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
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

/** Keep the star separate from navigation, including its haptic and visual feedback. */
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
    val quiet = LocalReduceMotion.current
    // The tag and interaction belong to the exact 48 dp target, not its outer spacing.
    Box(
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .testTag(tag)
            .cobrePress()
            .clip(CircleShape)
            .clickable(
                role = Role.Button,
                onClickLabel = label,
                onClick = {
                    onToggle()
                    if (!quiet) haptics.performHapticFeedback(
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
        CatalogFavoriteStarFace(isFavorite, quiet)
    }
}

@Composable
private fun CatalogFavoriteStarFace(isFavorite: Boolean, quiet: Boolean) {
    val pop = remember { Animatable(1f) }
    var shownFavorite by remember { mutableStateOf(isFavorite) }
    LaunchedEffect(isFavorite, quiet) {
        if (quiet) {
            shownFavorite = isFavorite
            pop.snapTo(1f)
            return@LaunchedEffect
        }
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
    Box(Modifier.size(26.dp).graphicsLayer {
        scaleX = pop.value
        scaleY = pop.value
    }) {
        if (isFavorite) {
            Icon(painterResource(R.drawable.ic_ui_star), null, Modifier.matchParentSize(), tint = Firma.keyOrange)
        }
        Icon(
            painter = painterResource(R.drawable.ic_ui_star_outline),
            contentDescription = null,
            tint = if (isFavorite) Firma.accentText else JuntaMutedInk,
            modifier = Modifier.matchParentSize(),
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
