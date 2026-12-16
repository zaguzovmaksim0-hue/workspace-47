package dev.junta.firmamobile.ui

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.CookiePortalOrigin
import dev.junta.firmamobile.browser.PublicBrowserAddress
import dev.junta.firmamobile.ui.theme.Firma
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaPaper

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

    fun reviewOrigin(currentUrl: String): CookiePortalOrigin? =
        if (this == ALL_DATA) null else PublicBrowserAddress.parseNavigation(currentUrl)?.let(CookiePortalOrigin::from)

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
) = key(mode.name, mode.reviewOrigin(currentUrl), options) {
    // Only remember consumption and scroll for this review; the caller always supplies the current scope.
    var decided by rememberSaveable { mutableStateOf(false) }
    // Disposing the old window invalidates callbacks, but must not consume an undecided restored review.
    val window = rememberDialogDecision()
    val choose = { action: () -> Unit ->
        if (!decided) window.deliver {
            decided = true
            action()
        }
    }
    val dismiss = { choose(onDismiss) }
    val confirm = { choose(onConfirm) }
    val body: @Composable () -> Unit = {
        ClearScopeDetails(mode, currentUrl, options.currentOriginOnly, options.consequenceOverride)
    }
    ClearScopeScrollableDialog(mode, !decided, dismiss, confirm, body)
}

@Composable
private fun ClearScopeScrollableDialog(
    mode: BrowserClearScopeMode,
    enabled: Boolean,
    dismiss: () -> Unit,
    confirm: () -> Unit,
    body: @Composable () -> Unit,
) {
    val compact = usesClearScopeSingleScroll(LocalConfiguration.current, LocalDensity.current.fontScale)
    Dialog(onDismissRequest = dismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().testTag("browser-clear-scope-dialog"),
            shape = ConsentPanelShape,
            color = JuntaPaper,
            contentColor = JuntaInk,
        ) {
            Column(Modifier.fillMaxWidth()) {
                val scrollTag = if (compact) Modifier.testTag("browser-clear-scope-scroll") else Modifier
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false).then(scrollTag)
                        .verticalScroll(rememberScrollState()).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        AnnotatedString(stringResource(mode.title)),
                        modifier = Modifier.fillMaxWidth().testTag("browser-clear-scope-title").semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    body()
                    if (compact) {
                        ClearScopeAction(mode.confirm, true, enabled, confirm, Modifier.fillMaxWidth())
                        ClearScopeAction(R.string.cancel, false, enabled, dismiss, Modifier.fillMaxWidth())
                    }
                }
                if (!compact) {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        ClearScopeAction(R.string.cancel, false, enabled, dismiss)
                        ClearScopeAction(mode.confirm, true, enabled, confirm)
                    }
                }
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
        modifier = modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)
            .testTag(if (isConfirm) "browser-clear-scope-confirm" else "browser-clear-scope-cancel"),
        enabled = enabled,
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (isConfirm) MaterialTheme.colorScheme.errorContainer else JuntaPaper,
            contentColor = if (isConfirm) MaterialTheme.colorScheme.onErrorContainer else Firma.accentText,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        // Size the clickable surface itself, not just Material's outer touch-target reservation.
        Box(
            modifier = Modifier.heightIn(min = 48.dp).padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                AnnotatedString(stringResource(label)),
                modifier = if (compactConsentLayout()) Modifier.fillMaxWidth() else Modifier,
                textAlign = TextAlign.Center,
            )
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
        AnnotatedString(scope),
        modifier = Modifier.fillMaxWidth().testTag("browser-clear-scope-target"),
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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            AnnotatedString("•"),
            modifier = Modifier.clearAndSetSemantics { hideFromAccessibility() },
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            AnnotatedString(stringResource(text)),
            modifier = Modifier.weight(1f).testTag(tag),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
