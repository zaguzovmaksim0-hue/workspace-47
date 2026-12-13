package dev.junta.firmamobile.ui.browseraddons

import android.content.Context
import android.webkit.WebView.VisualStateCallback
import android.widget.Toast
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import dev.junta.firmamobile.R
import dev.junta.firmamobile.browser.ClientCertPreferenceBarrierState
import dev.junta.firmamobile.browser.TrustedJuntaWebView
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchMenuItem
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchOrigin
import dev.junta.firmamobile.browser.print.BrowserPagePdfExporter
import dev.junta.firmamobile.browser.print.BrowserPdfExportOptions
import dev.junta.firmamobile.browser.print.BrowserPdfExportResult
import dev.junta.firmamobile.browser.print.BrowserPrintPolicy
import dev.junta.firmamobile.profile.BuiltInSiteProfiles
import dev.junta.firmamobile.profile.ProfileId
import dev.junta.firmamobile.ui.BrowserPageStatusState
import dev.junta.firmamobile.ui.FilterObscuredTouches
import dev.junta.firmamobile.ui.rememberConsentArmed
import dev.junta.firmamobile.ui.safeBrowserDisplayUrl
import java.net.URI

internal val LocalPortalOutput = staticCompositionLocalOf<PortalOutput?> { null }
internal val LocalPageReadiness = staticCompositionLocalOf<PageReadiness?> { null }

internal class PageReadiness {
    var ready by mutableStateOf(false)
    var loading by mutableStateOf(false)
}

internal fun BrowserPageStatusState.readyForOutput() =
    !hasTerminalLoadNotice && !clientAuthPreparing && !pageLoading && !slowLoad && !dedicatedClientAuth &&
        clientCertPreferenceState == ClientCertPreferenceBarrierState.IDLE

private const val COMPLETE = 100

/** The display address omits query and fragment. Keep the exact page identity in memory only. */
internal class PortalPage(val view: TrustedJuntaWebView, val address: String, val epoch: Long, val origin: String) {
    fun matches(other: PortalPage?) =
        other != null && view === other.view && address == other.address && epoch == other.epoch
}

internal class PortalOutput(
    private val owner: () -> TrustedJuntaWebView?,
    private val generation: () -> Long,
    private val site: () -> ProfileId?,
) {
    fun page(display: String, epoch: Long): PortalPage? = runCatching {
        val view = owner() ?: return null
        val service = site() ?: return null
        if (epoch != generation() || !view.readyToRender()) return null
        val raw = view.url ?: return null
        if (safeBrowserDisplayUrl(raw) != display || view.copyBackForwardList().currentItem?.url != raw) return null
        val known = BuiltInSiteProfiles.runtimeRegistry.resolveForProfile(service, URI(raw)) ?: return null
        if (known.origin !in known.profile.initiatorOrigins || !BrowserPrintPolicy.isPrintableUrl(raw)) return null
        val uri = HotCertSwitchOrigin.parseValidHttpsUri(raw) ?: return null
        PortalPage(view, raw, epoch, HotCertSwitchOrigin.formatOrigin(uri))
    }.getOrNull()
}

private fun TrustedJuntaWebView.readyToRender(): Boolean {
    val retired = nativeDestroyed || isNativeReleased || isCookieRetired
    if (retired || !isAttachedToWindow || !isShown) return false
    return progress == COMPLETE && certificate != null
}

private class PageReview(val page: PortalPage, val print: Boolean)

internal class PageActions(
    val readiness: PageReadiness,
    val pick: () -> Unit,
    val print: (() -> Unit)?,
)

/** Require fresh, visible, settled content again at the final tap, even after a same-URL reload. */
@Composable
internal fun rememberPageActions(
    display: String,
    listed: Boolean,
    generation: () -> Long,
    allowed: () -> Boolean,
    change: () -> Unit,
): PageActions {
    val context = LocalContext.current
    val output = LocalPortalOutput.current
    val status = remember(display, output) { PageReadiness() }
    if (!listed || output == null) return PageActions(status, change, null)
    var review by remember(status) { mutableStateOf<PageReview?>(null) }
    val live by rememberUpdatedState {
        if (status.ready && allowed()) output.page(display, generation()) else null
    }
    fun request(print: Boolean) {
        val page = live()
        when {
            page != null -> review = PageReview(page, print)
            !print && allowed() -> change()
            else -> context.outputFailed(print)
        }
    }
    review?.let { pending ->
        PageReviewDialog(pending, dismiss = { review = null }) {
            val current = review === pending && pending.page.matches(live())
            review = null
            context.finishReview(pending, current, change)
        }
    }
    return PageActions(status, { request(false) }, { request(true) }.takeIf { status.ready })
}

private fun Context.finishReview(pending: PageReview, current: Boolean, change: () -> Unit) {
    when {
        !current -> outputFailed(pending.print)
        pending.print -> printPage(pending.page)
        else -> change()
    }
}

@Composable
internal fun PagePrintButton(print: () -> Unit) {
    IconButton(onClick = print, modifier = Modifier.size(48.dp).testTag("portal-page-print")) {
        Icon(painterResource(R.drawable.ic_ui_document), stringResource(R.string.v15_portal_print))
    }
}

@Composable
private fun PageReviewDialog(review: PageReview, dismiss: () -> Unit, confirm: () -> Unit) {
    val armed = rememberConsentArmed(review)
    val painted = !review.print || visualCommit(review)
    val title = stringResource(if (review.print) R.string.v15_portal_print else R.string.v15_portal_switch)
    val body = if (review.print) stringResource(R.string.v15_portal_print_body, review.page.origin)
    else review.page.origin + "\n" + stringResource(R.string.v15_portal_switch_partial)
    AlertDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(title) },
        text = {
            FilterObscuredTouches()
            Text(body)
        },
        confirmButton = {
            if (review.print) {
                TextButton(onClick = confirm, enabled = armed && painted) { Text(title) }
            } else {
                // The original picker owns invalidation and selection. No extra cookie or credential clearing.
                HotCertSwitchMenuItem(busy = false, enabled = armed, onClick = confirm)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun visualCommit(review: PageReview): Boolean {
    var ready by remember(review) { mutableStateOf(false) }
    DisposableEffect(review) {
        var active = true
        val page = review.page
        runCatching {
            page.view.postVisualStateCallback(page.epoch, object : VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (active && requestId == page.epoch) ready = true
                }
            })
        }
        onDispose { active = false }
    }
    return ready
}

private fun Context.outputFailed(print: Boolean) {
    val text = if (print) R.string.v15_portal_print_failed else R.string.v15_portal_switch_failed
    Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
}

private fun Context.printPage(page: PortalPage) {
    // Only reached after a visual-commit callback and a fresh owner/error/certificate/epoch check.
    val options = BrowserPdfExportOptions(
        externalPrintServiceConsentGranted = true,
        isMainFrameCommitted = true,
        hasTlsError = page.view.certificate == null,
        hasBrowserError = page.view.progress != COMPLETE,
        navigationGeneration = page.epoch,
        isWebViewDestroyed = page.view.nativeDestroyed || page.view.isNativeReleased,
    )
    if (BrowserPagePdfExporter.exportCurrentPage(this, page.view, options) !is BrowserPdfExportResult.Started) {
        outputFailed(true)
    }
}
