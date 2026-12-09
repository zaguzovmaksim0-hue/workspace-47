package dev.junta.firmamobile.ui

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.junta.firmamobile.R

private const val COMPACT_FONT_SCALE = 1.5f
private const val COMPACT_WIDTH_DP = 360
private const val COMPACT_HEIGHT_DP = 480

internal fun usesClearScopeSingleScroll(configuration: Configuration, fontScale: Float): Boolean {
    val narrowOrShort = configuration.screenWidthDp in 1..COMPACT_WIDTH_DP ||
        configuration.screenHeightDp in 1..COMPACT_HEIGHT_DP
    return narrowOrShort || fontScale >= COMPACT_FONT_SCALE ||
        configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
}

// The mode belongs to this dialog; the owned file is named for its Compose entry point.
@Suppress("MatchingDeclarationName")
internal enum class BrowserClearScopeMode(
    @StringRes val title: Int,
    @StringRes val copy: Int,
    @StringRes val confirm: Int,
) {
    CURRENT_SITE(
        R.string.browser_clear_current_site_title,
        R.string.browser_clear_current_site_copy,
        R.string.browser_clear_current_site_confirm,
    ),
    SESSION(
        R.string.browser_clear_session_title,
        R.string.browser_clear_session_copy,
        R.string.browser_clear_session_confirm,
    ),
    ALL_DATA(
        R.string.browser_delete_all_data_title,
        R.string.browser_delete_all_data_copy,
        R.string.browser_delete_all_data_confirm,
    );

    fun host(currentUrl: String): String? =
        if (this == ALL_DATA) null else BrowserAddressPresentation.exactHostOf(currentUrl)

    @StringRes
    fun consequence(currentOriginOnly: Boolean): Int =
        if (this == SESSION && currentOriginOnly) R.string.browser_clear_current_origin_session_copy else copy
}

internal data class BrowserClearScopeOptions(
    val currentOriginOnly: Boolean = false,
    @StringRes val consequenceOverride: Int? = null,
)

@Composable
internal fun BrowserClearScopeDialog(
    mode: BrowserClearScopeMode,
    currentUrl: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    currentOriginOnly: Boolean = false,
) = BrowserClearScopeDialog(
    mode, currentUrl, onDismiss, onConfirm, BrowserClearScopeOptions(currentOriginOnly),
)

/** One scroll container keeps even the actions reachable on short, large-text viewports. */
@Composable
internal fun BrowserClearScopeDialog(
    mode: BrowserClearScopeMode,
    currentUrl: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    options: BrowserClearScopeOptions,
) {
    var decided by remember(mode, mode.host(currentUrl), options) { mutableStateOf(false) }
    val dismiss = {
        if (!decided) {
            decided = true
            onDismiss()
        }
    }
    val confirm = {
        if (!decided) {
            decided = true
            onConfirm()
        }
    }
    val body: @Composable () -> Unit = {
        ClearScopeDetails(mode, currentUrl, options.currentOriginOnly, options.consequenceOverride)
    }
    val configuration = LocalConfiguration.current
    val compact = usesClearScopeSingleScroll(configuration, LocalDensity.current.fontScale)
    if (compact) {
        ClearScopeScrollableDialog(mode, !decided, dismiss, confirm, body)
    } else {
        AlertDialog(
            onDismissRequest = dismiss,
            modifier = Modifier.testTag("browser-clear-scope-dialog"),
            title = {
                Text(
                    stringResource(mode.title),
                    modifier = Modifier.testTag("browser-clear-scope-title").semantics { heading() },
                )
            },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { body() }
            },
            confirmButton = { ClearScopeAction(mode.confirm, true, !decided, confirm) },
            dismissButton = { ClearScopeAction(R.string.cancel, false, !decided, dismiss) },
        )
    }
}

@Composable
private fun ClearScopeScrollableDialog(
    mode: BrowserClearScopeMode,
    enabled: Boolean,
    dismiss: () -> Unit,
    confirm: () -> Unit,
    body: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = dismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("browser-clear-scope-dialog"),
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surface,
        ) {
            Column(
                modifier = Modifier.testTag("browser-clear-scope-scroll")
                    .verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(mode.title),
                    modifier = Modifier.testTag("browser-clear-scope-title").semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall,
                )
                body()
                ClearScopeAction(mode.confirm, true, enabled, confirm, Modifier.fillMaxWidth())
                ClearScopeAction(R.string.cancel, false, enabled, dismiss, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun ClearScopeAction(
    @StringRes label: Int,
    isConfirm: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TextButton(
        modifier = modifier.heightIn(min = 48.dp)
            .testTag(if (isConfirm) "browser-clear-scope-confirm" else "browser-clear-scope-cancel"),
        enabled = enabled,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        // Size the clickable surface itself, not just Material's outer touch-target reservation.
        Box(
            modifier = Modifier.heightIn(min = 48.dp).padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(label), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun ClearScopeDetails(
    mode: BrowserClearScopeMode,
    currentUrl: String,
    currentOriginOnly: Boolean,
    @StringRes consequenceOverride: Int?,
) {
    val host = remember(mode, currentUrl) { mode.host(currentUrl) }
    val scope = when {
        mode == BrowserClearScopeMode.ALL_DATA -> stringResource(R.string.wave18_clear_scope_all)
        host == null -> stringResource(R.string.wave18_clear_scope_unknown)
        else -> stringResource(R.string.wave18_clear_scope_host, host)
    }
    Text(
        scope,
        modifier = Modifier.testTag("browser-clear-scope-target"),
        style = MaterialTheme.typography.titleMedium,
    )
    ClearScopeBullet(consequenceOverride ?: mode.consequence(currentOriginOnly), "browser-clear-scope-consequence")
    if (mode == BrowserClearScopeMode.SESSION && !currentOriginOnly) {
        ClearScopeBullet(R.string.wave18_clear_scope_shared, "browser-clear-scope-shared")
    }
    if (mode != BrowserClearScopeMode.SESSION) {
        ClearScopeBullet(R.string.wave18_clear_scope_local_limit, "browser-clear-scope-limitation")
    }
}

@Composable
private fun ClearScopeBullet(@StringRes text: Int, tag: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "•",
            modifier = Modifier.clearAndSetSemantics { hideFromAccessibility() },
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(text),
            modifier = Modifier.weight(1f).testTag(tag),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
