package dev.junta.firmamobile.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.junta.firmamobile.R
import dev.junta.firmamobile.ui.theme.JuntaHairline
import dev.junta.firmamobile.ui.theme.JuntaInk
import dev.junta.firmamobile.ui.theme.JuntaMutedInk
import dev.junta.firmamobile.ui.theme.JuntaPaper
import dev.junta.firmamobile.ui.theme.JuntaPaperElevated
import dev.junta.firmamobile.ui.theme.JuntaTeal
import dev.junta.firmamobile.ui.theme.JuntaTealDark

internal val BrowserIndustrialToolbarHeight = 56.dp
internal const val BROWSER_PROFILE_TITLE_TAG = "browser_profile_title"
internal const val BROWSER_PROFILE_STATUS_TAG = "browser_profile_status"
internal const val BROWSER_LOADING_TAG = "browser_loading"
internal const val BROWSER_NOTICE_TAG = "browser_notice"

/**
 * Native browser chrome only. The selected portal remains entirely owned by the WebView below it.
 */
// Explicit action slots are consistent with BrowserLayout and keep each action independently testable.
@Suppress("LongParameterList")
@Composable
internal fun IndustrialBrowserTopBar(
    host: String,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onReload: () -> Unit,
    onChangeCertificate: () -> Unit,
    onLockCertificate: () -> Unit,
    onClearCurrentSiteRequested: () -> Unit,
    onClearSessionRequested: () -> Unit,
    onDeleteAllBrowserDataRequested: () -> Unit,
    onOpenInBrowser: (() -> Unit)? = null,
    onShowSiteInformation: (() -> Unit)? = null,
    desktopSite: Boolean = false,
    onToggleDesktopSite: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = WindowInsets(0, 0, 0, 0),
    cookieMenu: CookieCompatibilityMenu? = null,
    wave1MenuActions: Wave1BrowserMenuActions? = LocalWave1BrowserMenuActions.current,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    browserToolbarSurface(
        modifier = modifier,
        windowInsets = windowInsets,
    ) {
        browserToolbarControls(
            host = host,
            onBack = onBack,
            onHome = onHome,
            onReload = onReload,
        ) {
            Box {
                BrowserChromeIconButton(
                    iconRes = R.drawable.ic_browser_more,
                    contentDescription = stringResource(R.string.browser_action_more),
                    onClick = { menuExpanded = true },
                )
                BrowserOverflowMenu(
                    onShowSiteInformation = onShowSiteInformation?.let { show -> { menuExpanded = false; show() } },
                    onOpenInBrowser = onOpenInBrowser?.let { open -> { menuExpanded = false; open() } },
                    desktopSite = desktopSite,
                    onToggleDesktopSite = onToggleDesktopSite?.let { toggle -> { menuExpanded = false; toggle() } },
                    expanded = menuExpanded,
                    cookieMenu = cookieMenu?.let { it.copy(onClick = { menuExpanded = false; it.onClick() }) },
                    onDismissRequest = { menuExpanded = false },
                    onChangeCertificate = {
                        menuExpanded = false
                        onChangeCertificate()
                    },
                    onLockCertificate = {
                        menuExpanded = false
                        onLockCertificate()
                    },
                    onClearCurrentSiteRequested = {
                        menuExpanded = false
                        onClearCurrentSiteRequested()
                    },
                    onClearSessionRequested = {
                        menuExpanded = false
                        onClearSessionRequested()
                    },
                    onDeleteAllBrowserDataRequested = {
                        menuExpanded = false
                        onDeleteAllBrowserDataRequested()
                    },
                    wave1MenuActions = wave1MenuActions,
                )
            }
        }
    }
}

@Composable
private fun browserToolbarSurface(
    modifier: Modifier,
    windowInsets: WindowInsets,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(JuntaPaper)
            .windowInsetsPadding(windowInsets),
    ) {
        Surface(
            color = JuntaPaperElevated,
            contentColor = JuntaInk,
            modifier = Modifier
                .fillMaxWidth()
                .height(BrowserIndustrialToolbarHeight - 3.dp),
        ) {
            content()
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(JuntaTeal),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(JuntaInk.copy(alpha = 0.42f)),
        )
    }
}

@Composable
private fun browserToolbarControls(
    host: String,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onReload: () -> Unit,
    overflowMenu: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BrowserChromeIconButton(
            iconRes = R.drawable.ic_browser_back,
            contentDescription = stringResource(R.string.browser_action_back),
            onClick = onBack,
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
        ) {
            Text(
                text = host,
                color = JuntaTealDark,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag(BROWSER_ADDRESS_LABEL_TAG),
            )
        }
        BrowserChromeIconButton(
            iconRes = R.drawable.ic_browser_home,
            contentDescription = stringResource(R.string.browser_action_home),
            onClick = onHome,
        )
        BrowserChromeIconButton(
            iconRes = R.drawable.ic_browser_reload,
            contentDescription = stringResource(R.string.browser_action_reload),
            onClick = onReload,
        )
        overflowMenu()
    }
}

@Composable
internal fun BrowserServiceIdentity(
    profileName: String,
    host: String,
    trustLabel: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = androidx.compose.ui.text.AnnotatedString(profileName),
            color = JuntaInk,
            style = MaterialTheme.typography.titleMedium,
            softWrap = true,
            modifier = Modifier.fillMaxWidth().testTag(BROWSER_PROFILE_TITLE_TAG),
        )
        Text(
            text = androidx.compose.ui.text.AnnotatedString(
                stringResource(R.string.browser_host_and_trust, host, trustLabel),
            ),
            color = JuntaMutedInk,
            style = MaterialTheme.typography.bodySmall,
            softWrap = true,
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp).testTag(BROWSER_PROFILE_STATUS_TAG),
        )
    }
}

// Explicit action slots mirror the toolbar; no implicit dispatch from page-controlled data.
@Suppress("LongParameterList")
@Composable
internal fun BrowserOverflowMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    onChangeCertificate: () -> Unit,
    onLockCertificate: () -> Unit,
    onClearCurrentSiteRequested: () -> Unit,
    onClearSessionRequested: () -> Unit,
    onDeleteAllBrowserDataRequested: () -> Unit,
    onOpenInBrowser: (() -> Unit)? = null,
    onShowSiteInformation: (() -> Unit)? = null,
    desktopSite: Boolean = false,
    onToggleDesktopSite: (() -> Unit)? = null,
    cookieMenu: CookieCompatibilityMenu? = null,
    wave1MenuActions: Wave1BrowserMenuActions? = null,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = Modifier.widthIn(min = 232.dp, max = 280.dp),
        shape = BrowserMenuShape,
        containerColor = JuntaPaperElevated,
        tonalElevation = 0.dp,
        shadowElevation = 6.dp,
    ) {
        onToggleDesktopSite?.let { toggle -> DesktopSiteMenuItem(desktopSite, toggle) }
        onShowSiteInformation?.let { show ->
            BrowserMenuItem(
                iconRes = R.drawable.ic_ui_info,
                text = stringResource(R.string.browser_site_information),
                onClick = show,
            )
        }
        cookieMenu?.let {
            BrowserMenuItem(
                iconRes = R.drawable.ic_ui_lock,
                text = stringResource(it.label),
                onClick = it.onClick,
            )
        }
        BrowserMenuItem(
            iconRes = R.drawable.ic_ui_open_in_new,
            text = stringResource(R.string.browser_open_external),
            onClick = onOpenInBrowser,
        )
        BrowserMenuItem(
            iconRes = R.drawable.ic_ui_certificate,
            text = stringResource(R.string.browser_change_certificate),
            onClick = onChangeCertificate,
        )
        BrowserMenuItem(
            iconRes = R.drawable.ic_ui_lock,
            text = stringResource(R.string.browser_lock_certificate),
            onClick = onLockCertificate,
        )
        wave1MenuActions?.let { Wave1BrowserOverflowItems(it, onDismissRequest) }
        BrowserMenuItem(
            iconRes = R.drawable.ic_ui_delete,
            text = stringResource(R.string.browser_clear_current_site),
            onClick = onClearCurrentSiteRequested,
        )
        BrowserMenuItem(
            iconRes = R.drawable.ic_ui_logout,
            text = stringResource(R.string.browser_clear_session),
            onClick = onClearSessionRequested,
        )
        BrowserMenuItem(
            iconRes = R.drawable.ic_ui_delete,
            text = stringResource(R.string.browser_delete_all_data),
            contentColor = MaterialTheme.colorScheme.error,
            onClick = onDeleteAllBrowserDataRequested,
        )
    }
}

@Composable
private fun BrowserMenuItem(
    @DrawableRes iconRes: Int,
    text: String,
    onClick: (() -> Unit)?,
    contentColor: Color = JuntaInk,
) {
    if (onClick == null) return
    DropdownMenuItem(
        text = {
            Text(
                // Keep the rendered paragraph and its accessibility layout identical.
                text = androidx.compose.ui.text.AnnotatedString(text),
                modifier = Modifier.fillMaxWidth(),
                color = contentColor,
                style = MaterialTheme.typography.bodyMedium,
                softWrap = true,
            )
        },
        leadingIcon = {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp),
            )
        },
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp),
    )
}

@Composable
internal fun BrowserCertificateStrip(
    certificateOwner: String,
    certificateAvailable: Boolean = true,
    modifier: Modifier = Modifier,
    windowInsets: WindowInsets = WindowInsets(0, 0, 0, 0),
) {
    Surface(
        color = JuntaPaperElevated,
        contentColor = JuntaInk,
        shape = BrowserCertificateShape,
        shadowElevation = 8.dp,
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(windowInsets),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_jfm_shield_check),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(28.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(
                        if (certificateAvailable) R.string.browser_certificate_active else R.string.certificate_title,
                    ),
                    color = JuntaInk,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = certificateDisplayNameText(certificateOwner),
                    color = JuntaMutedInk,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun BrowserLoadingIndicator(
    visible: Boolean,
    modifier: Modifier = Modifier,
) {
    if (visible) {
        LinearProgressIndicator(
            color = JuntaTeal,
            trackColor = JuntaHairline.copy(alpha = 0.55f),
            modifier = modifier
                .fillMaxWidth()
                .height(3.dp)
                .testTag(BROWSER_LOADING_TAG),
        )
    }
}

@Composable
internal fun BrowserNoticeBanner(
    message: String,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    liveRegionMode: LiveRegionMode = LiveRegionMode.Assertive,
    informational: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (informational) colors.onSurfaceVariant else colors.error
    Surface(
        color = if (informational) colors.surfaceVariant else colors.errorContainer,
        contentColor = if (informational) colors.onSurfaceVariant else colors.onErrorContainer,
        shape = JuntaPanelShape,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag(BROWSER_NOTICE_TAG)
            .semantics { liveRegion = liveRegionMode },
    ) {
        BoxWithConstraints(Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
            val density = LocalDensity.current
            val measurer = rememberTextMeasurer()
            val style = MaterialTheme.typography.bodySmall
            val compactWidth = with(density) {
                (maxWidth - if (onRetry != null) 90.dp else 46.dp).roundToPx().coerceAtLeast(1)
            }
            val fits = BrowserNoticeLayoutPolicy.fitsPreview(measurer, style, message, compactWidth)
            if (BrowserNoticeLayoutPolicy.useStacked(density.fontScale, maxWidth.value, fits)) {
                val textWidth = with(density) { (maxWidth - 32.dp).roundToPx().coerceAtLeast(1) }
                BrowserNoticeLayoutPolicy.Stacked(
                    message, onRetry, accent,
                    canExpand = !BrowserNoticeLayoutPolicy.fitsPreview(measurer, style, message, textWidth),
                )
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BrowserNoticeLayoutPolicy.Warning(accent)
                    Text(message, style = style, modifier = Modifier.weight(1f))
                    if (onRetry != null) {
                        BrowserChromeIconButton(
                            R.drawable.ic_browser_reload, stringResource(R.string.browser_retry), onRetry, accent,
                        )
                    } else {
                        Spacer(Modifier.size(4.dp))
                    }
                }
            }
        }
    }
}

internal object BrowserNoticeLayoutPolicy {
    private const val LARGE_FONT_SCALE = 1.3f
    // Width after the banner's outer and inner horizontal padding.
    private const val MIN_INLINE_CONTENT_WIDTH_DP = 280f
    private const val PREVIEW_LINES = 2
    private const val EXPANDED_HEIGHT_DIVISOR = 3

    fun useStacked(fontScale: Float, contentWidthDp: Float, fitsPreview: Boolean): Boolean =
        fontScale >= LARGE_FONT_SCALE || contentWidthDp < MIN_INLINE_CONTENT_WIDTH_DP || !fitsPreview

    fun fitsPreview(measurer: TextMeasurer, style: TextStyle, message: String, widthPx: Int): Boolean =
        !measurer.measure(
            text = message,
            style = style,
            maxLines = PREVIEW_LINES,
            constraints = Constraints(maxWidth = widthPx),
        ).hasVisualOverflow

    @Composable
    fun Warning(accent: Color) {
        Icon(
            painter = painterResource(R.drawable.ic_browser_warning),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(22.dp),
        )
    }

    @Composable
    fun Stacked(message: String, onRetry: (() -> Unit)?, accent: Color, canExpand: Boolean) {
        var expanded by remember(message) { mutableStateOf(false) }
        val showFull = canExpand && expanded
        Column(Modifier.fillMaxWidth()) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Warning(accent)
                val textModifier = if (showFull) {
                    // Keep the portal visible even with a very long diagnostic and a short landscape viewport.
                    val cap = minOf(128.dp, (LocalConfiguration.current.screenHeightDp / EXPANDED_HEIGHT_DIVISOR).dp)
                    Modifier.weight(1f).heightIn(max = cap.coerceAtLeast(48.dp))
                        .verticalScroll(rememberScrollState())
                } else {
                    Modifier.weight(1f)
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (canExpand && !showFull) PREVIEW_LINES else Int.MAX_VALUE,
                    overflow = if (canExpand && !showFull) TextOverflow.Ellipsis else TextOverflow.Clip,
                    modifier = textModifier,
                )
            }
            if (canExpand || onRetry != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                ) {
                    if (canExpand) {
                        TextButton(
                            onClick = { expanded = !showFull },
                            modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp),
                        ) {
                            Text(
                                stringResource(
                                    if (showFull) R.string.wave19_browser_notice_collapse
                                    else R.string.wave19_browser_notice_expand,
                                ),
                            )
                        }
                    }
                    if (onRetry != null) {
                        BrowserChromeIconButton(
                            R.drawable.ic_browser_reload, stringResource(R.string.browser_retry), onRetry, accent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserChromeIconButton(
    @DrawableRes iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color = JuntaTealDark,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

private val BrowserMenuShape = RoundedCornerShape(14.dp)

private val BrowserCertificateShape = RoundedCornerShape(
    topStart = 20.dp,
    topEnd = 20.dp,
    bottomEnd = 0.dp,
    bottomStart = 0.dp,
)
