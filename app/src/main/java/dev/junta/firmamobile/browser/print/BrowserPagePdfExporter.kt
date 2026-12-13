package dev.junta.firmamobile.browser.print

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintJob
import android.print.PrintManager
import android.webkit.WebView
import java.time.LocalDate
import java.time.ZoneOffset

enum class PrintExportFailureReason {
    WEBVIEW_UNAVAILABLE,
    PRINT_SERVICE_UNAVAILABLE,
    NOT_MAIN_THREAD,
    PRINT_ADAPTER_ERROR,
    PRINT_START_ERROR,
}

data class BrowserPdfExportOptions(
    val externalPrintServiceConsentGranted: Boolean = false,
    val isMainFrameCommitted: Boolean = true,
    val hasTlsError: Boolean = false,
    val hasBrowserError: Boolean = false,
    val navigationGeneration: Long = 0L,
    val isWebViewDestroyed: Boolean = false,
    val orientation: PrintOrientation = PrintOrientation.PORTRAIT,
    val colorMode: PrintColorMode = PrintColorMode.COLOR,
    val date: LocalDate = LocalDate.now(ZoneOffset.UTC),
    val jobNameOverride: String? = null,
) {
    /** Strictly sanitized ASCII print job name that never leaks page titles or URLs. */
    val resolvedJobName: String
        get() = BrowserPrintPolicy.sanitizeJobNameOverride(jobNameOverride)
}

sealed interface BrowserPdfExportResult {
    data class Started(
        val jobName: String,
        val printJob: PrintJob,
        val navigationGeneration: Long = 0L,
    ) : BrowserPdfExportResult

    data class Rejected(
        val reason: PrintRejectionReason,
    ) : BrowserPdfExportResult

    data class Failed(
        val reason: PrintExportFailureReason,
    ) : BrowserPdfExportResult
}

/**
 * Defensive Android wrapper around [PrintManager] and [WebView.createPrintDocumentAdapter]
 * for saving HTTPS browser receipts as A4 PDFs with explicit external-spooler consent,
 * main-frame TLS/commit checks, and strictly sanitized generic print job names that never
 * leak page titles or URLs to external print services.
 */
object BrowserPagePdfExporter {
    fun exportCurrentPage(
        context: Context,
        webView: WebView?,
        options: BrowserPdfExportOptions = BrowserPdfExportOptions(),
    ): BrowserPdfExportResult {
        val preflightFailure = checkExportPreflight(context, webView, options.isWebViewDestroyed)
        val urlResult = if (preflightFailure == null) readWebViewUrl(webView!!) else null
        val snapshot = urlResult?.let {
            PrintPageSnapshot(
                url = it.url,
                isMainFrameCommitted = options.isMainFrameCommitted,
                hasTlsError = options.hasTlsError,
                hasBrowserError = options.hasBrowserError,
                navigationGeneration = options.navigationGeneration,
            )
        }
        return when {
            preflightFailure != null -> BrowserPdfExportResult.Failed(preflightFailure)
            snapshot == null -> BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
            else -> when (
                val eligibility = BrowserPrintPolicy.evaluatePage(
                    snapshot = snapshot,
                    externalPrintServiceConsentGranted = options.externalPrintServiceConsentGranted,
                )
            ) {
                is PrintEligibility.Rejected -> BrowserPdfExportResult.Rejected(eligibility.reason)
                is PrintEligibility.Allowed -> startPrintJob(context, webView!!, options)
            }
        }
    }

    internal fun toAndroidPrintAttributes(spec: BrowserPrintAttributesSpec): PrintAttributes {
        val baseMediaSize = PrintAttributes.MediaSize.ISO_A4
        val orientedMediaSize = when (spec.orientation) {
            PrintOrientation.PORTRAIT -> baseMediaSize.asPortrait()
            PrintOrientation.LANDSCAPE -> baseMediaSize.asLandscape()
        }
        val colorMode = when (spec.colorMode) {
            PrintColorMode.COLOR -> PrintAttributes.COLOR_MODE_COLOR
            PrintColorMode.MONOCHROME -> PrintAttributes.COLOR_MODE_MONOCHROME
        }
        val margins = if (spec.minMarginsMils <= 0) {
            PrintAttributes.Margins.NO_MARGINS
        } else {
            PrintAttributes.Margins(
                spec.minMarginsMils,
                spec.minMarginsMils,
                spec.minMarginsMils,
                spec.minMarginsMils,
            )
        }
        val resolution = PrintAttributes.Resolution(
            "firmamobile_pdf_${spec.horizontalDpi}dpi",
            "PDF",
            spec.horizontalDpi,
            spec.verticalDpi,
        )
        return PrintAttributes.Builder()
            .setMediaSize(orientedMediaSize)
            .setResolution(resolution)
            .setMinMargins(margins)
            .setColorMode(colorMode)
            .build()
    }

    private data class UrlSnapshot(val url: String?)

    private fun checkExportPreflight(
        context: Context,
        webView: WebView?,
        isWebViewDestroyed: Boolean,
    ): PrintExportFailureReason? = when {
        Looper.myLooper() != Looper.getMainLooper() -> PrintExportFailureReason.NOT_MAIN_THREAD
        webView == null || isWebViewDestroyed || isActivityUnavailable(context) ->
            PrintExportFailureReason.WEBVIEW_UNAVAILABLE
        else -> null
    }

    private fun readWebViewUrl(webView: WebView): UrlSnapshot? = try {
        UrlSnapshot(webView.url)
    } catch (_: RuntimeException) {
        null
    }

    private fun startPrintJob(
        context: Context,
        webView: WebView,
        options: BrowserPdfExportOptions,
    ): BrowserPdfExportResult {
        val printManager = resolvePrintManager(context)
            ?: return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_SERVICE_UNAVAILABLE)

        val jobName = options.resolvedJobName
        val attributes = toAndroidPrintAttributes(
            BrowserPrintPolicy.defaultPrintAttributes(
                orientation = options.orientation,
                colorMode = options.colorMode,
            ),
        )
        val adapter = createAdapter(webView, jobName)
        return when (adapter) {
            is AdapterOutcome.Failure -> BrowserPdfExportResult.Failed(adapter.reason)
            is AdapterOutcome.Ready -> launchPrint(
                printManager = printManager,
                jobName = jobName,
                adapter = adapter.adapter,
                attributes = attributes,
                navigationGeneration = options.navigationGeneration,
            )
        }
    }

    private fun resolvePrintManager(context: Context): PrintManager? = try {
        context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
    } catch (_: RuntimeException) {
        null
    }

    private sealed interface AdapterOutcome {
        data class Ready(val adapter: PrintDocumentAdapter) : AdapterOutcome
        data class Failure(val reason: PrintExportFailureReason) : AdapterOutcome
    }

    private fun createAdapter(webView: WebView, jobName: String): AdapterOutcome = try {
        AdapterOutcome.Ready(webView.createPrintDocumentAdapter(jobName))
    } catch (_: IllegalStateException) {
        AdapterOutcome.Failure(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
    } catch (_: NullPointerException) {
        AdapterOutcome.Failure(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
    } catch (_: RuntimeException) {
        AdapterOutcome.Failure(PrintExportFailureReason.PRINT_ADAPTER_ERROR)
    }

    private fun launchPrint(
        printManager: PrintManager,
        jobName: String,
        adapter: PrintDocumentAdapter,
        attributes: PrintAttributes,
        navigationGeneration: Long,
    ): BrowserPdfExportResult = try {
        val printJob: PrintJob? = printManager.print(jobName, adapter, attributes)
        if (printJob == null) {
            BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_SERVICE_UNAVAILABLE)
        } else {
            BrowserPdfExportResult.Started(
                jobName = jobName,
                printJob = printJob,
                navigationGeneration = navigationGeneration,
            )
        }
    } catch (_: UnsupportedOperationException) {
        BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_SERVICE_UNAVAILABLE)
    } catch (_: RuntimeException) {
        BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_START_ERROR)
    }

    private fun isActivityUnavailable(context: Context): Boolean {
        val activity = findActivity(context)
        return activity != null && (activity.isFinishing || activity.isDestroyed)
    }

    private tailrec fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }
}
