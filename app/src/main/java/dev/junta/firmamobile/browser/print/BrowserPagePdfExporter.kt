package dev.junta.firmamobile.browser.print

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintJob
import android.print.PrintManager
import android.webkit.WebView
import java.time.LocalDate

enum class PrintExportFailureReason {
    WEBVIEW_UNAVAILABLE,
    PRINT_SERVICE_UNAVAILABLE,
    NOT_MAIN_THREAD,
    PRINT_ADAPTER_ERROR,
    PRINT_START_ERROR,
}

sealed interface BrowserPdfExportResult {
    data class Started(
        val jobName: String,
        val printJob: PrintJob,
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
 * for saving HTTPS browser receipts as A4 PDFs.
 */
object BrowserPagePdfExporter {
    fun exportCurrentPage(
        context: Context,
        webView: WebView?,
        hasBrowserError: Boolean = false,
        isWebViewDestroyed: Boolean = false,
        orientation: PrintOrientation = PrintOrientation.PORTRAIT,
        colorMode: PrintColorMode = PrintColorMode.COLOR,
        date: LocalDate = LocalDate.now(),
    ): BrowserPdfExportResult {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.NOT_MAIN_THREAD)
        }
        if (webView == null || isWebViewDestroyed || isActivityUnavailable(context)) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
        }

        val currentUrl = try {
            webView.url
        } catch (_: IllegalStateException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
        } catch (_: NullPointerException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
        } catch (_: RuntimeException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
        }

        val eligibility = BrowserPrintPolicy.evaluateUrl(
            rawUrl = currentUrl,
            hasBrowserError = hasBrowserError,
        )
        if (eligibility is PrintEligibility.Rejected) {
            return BrowserPdfExportResult.Rejected(eligibility.reason)
        }

        val currentTitle = try {
            webView.title
        } catch (_: RuntimeException) {
            null
        }

        val printManager = try {
            context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        } catch (_: RuntimeException) {
            null
        } ?: return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_SERVICE_UNAVAILABLE)

        val jobName = BrowserPrintPolicy.buildJobName(
            url = currentUrl,
            pageTitle = currentTitle,
            date = date,
        )
        val attributes = toAndroidPrintAttributes(
            BrowserPrintPolicy.defaultPrintAttributes(
                orientation = orientation,
                colorMode = colorMode,
            ),
        )

        val adapter = try {
            webView.createPrintDocumentAdapter(jobName)
        } catch (_: IllegalStateException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
        } catch (_: NullPointerException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.WEBVIEW_UNAVAILABLE)
        } catch (_: RuntimeException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_ADAPTER_ERROR)
        }

        val printJob: PrintJob? = try {
            printManager.print(jobName, adapter, attributes)
        } catch (_: IllegalStateException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_START_ERROR)
        } catch (_: SecurityException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_START_ERROR)
        } catch (_: UnsupportedOperationException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_SERVICE_UNAVAILABLE)
        } catch (_: RuntimeException) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_START_ERROR)
        }
        if (printJob == null) {
            return BrowserPdfExportResult.Failed(PrintExportFailureReason.PRINT_SERVICE_UNAVAILABLE)
        }

        return BrowserPdfExportResult.Started(
            jobName = jobName,
            printJob = printJob,
        )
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

    private fun isActivityUnavailable(context: Context): Boolean {
        val activity = findActivity(context) ?: return false
        return activity.isFinishing || activity.isDestroyed
    }

    private tailrec fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }
}
