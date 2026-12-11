package dev.junta.firmamobile.browser.certswitch

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.os.ConfigurationCompat
import java.util.Locale

internal const val HOT_CERT_SWITCH_MENU_ITEM_TAG = "browser-hot-cert-switch-menu-item"
internal const val HOT_CERT_SWITCH_TOOLBAR_ACTION_TAG = "browser-hot-cert-switch-toolbar-action"
internal const val HOT_CERT_SWITCH_BUSY_INDICATOR_TAG = "browser-hot-cert-switch-busy"

/**
 * Localized copy for the 1-tap hot certificate switch action (ES / EN / RU).
 */
data class HotCertSwitchLabels(
    val actionLabel: String,
    val busyDescription: String,
)

/**
 * Resolves localized labels for ES, EN, and RU locales with English fallback.
 */
fun resolveHotCertSwitchLabels(locale: Locale): HotCertSwitchLabels =
    when (locale.language.lowercase(Locale.ROOT)) {
        "es" -> HotCertSwitchLabels(
            actionLabel = "Cambiar certificado",
            busyDescription = "Cambiando certificado…",
        )
        "ru" -> HotCertSwitchLabels(
            actionLabel = "Сменить сертификат",
            busyDescription = "Смена сертификата…",
        )
        else -> HotCertSwitchLabels(
            actionLabel = "Switch certificate",
            busyDescription = "Switching certificate…",
        )
    }

@Composable
private fun rememberCurrentHotCertSwitchLabels(localeOverride: Locale?): HotCertSwitchLabels {
    val activeLocale = localeOverride
        ?: ConfigurationCompat.getLocales(LocalConfiguration.current)[0]
        ?: Locale.ENGLISH
    return resolveHotCertSwitchLabels(activeLocale)
}

/**
 * Immutable UI state for [HotCertSwitchMenuItem].
 */
data class HotCertSwitchMenuState(
    val isBusy: Boolean,
    val enabled: Boolean = true,
    val activeHost: String? = null,
    val localeOverride: Locale? = null,
)

/**
 * Compact overflow menu item for triggering a 1-tap hot certificate switch on the active domain.
 */
@Composable
fun HotCertSwitchMenuItem(
    state: HotCertSwitchMenuState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isBusy = state.isBusy
    val labels = rememberCurrentHotCertSwitchLabels(state.localeOverride)
    val interactive = state.enabled && !isBusy

    DropdownMenuItem(
        text = {
            Column {
                Text(
                    text = labels.actionLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = if (isBusy) labels.busyDescription else state.activeHost?.takeIf(String::isNotBlank)
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        trailingIcon = if (isBusy) {
            {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(18.dp)
                        .testTag(HOT_CERT_SWITCH_BUSY_INDICATOR_TAG),
                    strokeWidth = 2.dp,
                )
            }
        } else {
            null
        },
        enabled = interactive,
        onClick = {
            if (interactive) onClick()
        },
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(HOT_CERT_SWITCH_MENU_ITEM_TAG)
            .semantics {
                role = Role.Button
                if (isBusy) {
                    stateDescription = labels.busyDescription
                }
            },
    )
}

/**
 * Compact toolbar action button for 1-tap hot certificate reset with an inline busy indicator.
 */
@Composable
fun HotCertSwitchToolbarAction(
    isBusy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    localeOverride: Locale? = null,
) {
    val labels = rememberCurrentHotCertSwitchLabels(localeOverride)
    val interactive = enabled && !isBusy

    TextButton(
        onClick = {
            if (interactive) onClick()
        },
        enabled = interactive,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(HOT_CERT_SWITCH_TOOLBAR_ACTION_TAG)
            .semantics {
                if (isBusy) {
                    stateDescription = labels.busyDescription
                }
            },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(16.dp)
                        .testTag(HOT_CERT_SWITCH_BUSY_INDICATOR_TAG),
                    strokeWidth = 2.dp,
                )
            }
            Text(
                text = labels.actionLabel,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
