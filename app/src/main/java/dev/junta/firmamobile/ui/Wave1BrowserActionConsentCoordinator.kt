package dev.junta.firmamobile.ui

import android.content.Context
import android.os.Handler
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchCoordinator
import dev.junta.firmamobile.browser.certswitch.HotCertSwitchResult
import dev.junta.firmamobile.browser.print.BrowserPagePdfExporter
import dev.junta.firmamobile.browser.print.BrowserPdfExportOptions
import dev.junta.firmamobile.browser.print.BrowserPrintPolicy
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

internal data class HotSwitchDispatchRuntime(
    val mainHandler: Handler,
    val isActive: AtomicBoolean,
    val locale: Locale,
)

internal object Wave1BrowserActionConsentCoordinator {
    fun canonicalOriginOf(url: String): String? = runCatching {
        val uri = URI(url)
        val scheme = uri.scheme?.lowercase(Locale.ROOT)?.takeIf(String::isNotBlank)
        val host = uri.host?.lowercase(Locale.ROOT)?.takeIf(String::isNotBlank)
        if (scheme == null || host == null) {
            null
        } else {
            val port = if (uri.port > 0) ":${uri.port}" else ""
            "$scheme://$host$port"
        }
    }.getOrNull()

    fun isExportPdfAllowed(page: Wave1BrowserPageContext): Boolean =
        !page.isPopup &&
            !page.isLoading &&
            page.isMainFrameCommitted &&
            !page.hasBrowserError &&
            !page.hasTlsError &&
            BrowserPrintPolicy.isPrintableUrl(page.currentUrl)

    fun isHotSwitchAllowed(page: Wave1BrowserPageContext): Boolean =
        !page.isPopup && Wave1BrowserWiring.canHotSwitchCertificate(page.currentUrl, page.certificateAvailable)

    fun captureActionConsent(
        kind: PendingBrowserActionKind,
        page: Wave1BrowserPageContext,
    ): PendingBrowserActionConsent {
        val liveUrl = page.webViewProvider()
            ?.let { view -> runCatching { view.url }.getOrNull() }
            ?.takeIf(String::isNotBlank)
            ?: page.currentUrl
        val identity = page.pageIdentity.ifBlank { "${page.navigationGeneration}:$liveUrl" }
        return PendingBrowserActionConsent(
            kind = kind,
            url = liveUrl,
            origin = canonicalOriginOf(liveUrl),
            navigationGeneration = page.navigationGeneration,
            pageIdentity = identity,
        )
    }

    fun resolveActiveConsent(
        pending: PendingBrowserActionConsent?,
        page: Wave1BrowserPageContext,
        hotSwitchEligible: Boolean,
        exportPdfEligible: Boolean,
    ): PendingBrowserActionConsent? = pending?.takeIf { consent ->
        val eligible = when (consent.kind) {
            PendingBrowserActionKind.HOT_CERT_SWITCH -> hotSwitchEligible
            PendingBrowserActionKind.EXPORT_PDF -> exportPdfEligible
        }
        eligible && consent.matches(captureActionConsent(consent.kind, page))
    }

    fun confirmHotSwitch(
        expected: PendingBrowserActionConsent?,
        coordinator: HotCertSwitchCoordinator,
        pageProvider: () -> Wave1BrowserPageContext,
        callbacks: Wave1BrowserMenuCallbacks,
        runtime: HotSwitchDispatchRuntime,
    ) {
        val page = pageProvider()
        val live = captureActionConsent(PendingBrowserActionKind.HOT_CERT_SWITCH, page)
        val consentValid = expected != null &&
            expected.kind == PendingBrowserActionKind.HOT_CERT_SWITCH &&
            expected.matches(live)
        if (!consentValid || !isHotSwitchAllowed(page)) {
            return
        }
        coordinator.switchCertificate(live.url, allowGlobalClientCertReset = true) { event ->
            runtime.mainHandler.post {
                if (!runtime.isActive.get()) return@post
                val currentSnapshot = captureActionConsent(PendingBrowserActionKind.HOT_CERT_SWITCH, pageProvider())
                if (!expected.matches(currentSnapshot)) return@post
                Wave1BrowserWiring.resolveActionNotice(runtime.locale, hotSwitchEvent = event)
                    ?.let(callbacks.onNotice)
                if (event.result == HotCertSwitchResult.READY_FOR_RELOAD) {
                    callbacks.onReloadAfterHotSwitch()
                }
            }
        }
    }

    fun confirmExportPdf(
        expected: PendingBrowserActionConsent?,
        context: Context,
        snapshot: Wave1BrowserPageContext,
        locale: Locale,
        onNotice: (String) -> Unit,
    ) {
        val live = captureActionConsent(PendingBrowserActionKind.EXPORT_PDF, snapshot)
        val consentValid = expected != null &&
            expected.kind == PendingBrowserActionKind.EXPORT_PDF &&
            expected.matches(live)
        if (!consentValid || !isExportPdfAllowed(snapshot)) {
            return
        }
        val result = BrowserPagePdfExporter.exportCurrentPage(
            context = context,
            webView = snapshot.webViewProvider(),
            options = BrowserPdfExportOptions(
                externalPrintServiceConsentGranted = true,
                isMainFrameCommitted = snapshot.isMainFrameCommitted && !snapshot.isLoading,
                hasBrowserError = snapshot.hasBrowserError,
                hasTlsError = snapshot.hasTlsError,
                navigationGeneration = snapshot.navigationGeneration,
            ),
        )
        Wave1BrowserWiring.resolveActionNotice(locale, pdfResult = result)?.let(onNotice)
    }
}
