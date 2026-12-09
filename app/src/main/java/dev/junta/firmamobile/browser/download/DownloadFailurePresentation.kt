package dev.junta.firmamobile.browser.download

import androidx.annotation.StringRes
import dev.junta.firmamobile.R
import java.io.IOException

internal enum class DownloadFailureReason {
    UNKNOWN_HTTP_METHOD,
    UNSUPPORTED_POST_OR_UPLOAD,
    BLOB_OR_FRAME_UNAVAILABLE,
    SIZE_LIMIT_EXCEEDED,
    DOWNLOAD_BUSY,
    INVALID_ADDRESS,
    DOCUMENT_UNAVAILABLE,
}

/** BoundedDocumentCopy and DataUrlDocument expose their own limit as an IOException, not a subtype.
 * Only that exact internal signal means oversize. Decoder and storage error details never reach the UI. */
internal fun inlineReadFailure(error: IOException): DownloadFailureReason =
    if (error.message == "Document exceeds size limit") DownloadFailureReason.SIZE_LIMIT_EXCEEDED
    else DownloadFailureReason.DOCUMENT_UNAVAILABLE

/** Each message gives one reason and a safe next step. No address or form data is displayed. */
internal object DownloadFailurePresentation {
    @StringRes
    fun message(reason: DownloadFailureReason): Int = when (reason) {
        DownloadFailureReason.UNKNOWN_HTTP_METHOD -> R.string.wave13_download_unknown_request
        DownloadFailureReason.UNSUPPORTED_POST_OR_UPLOAD -> R.string.wave13_download_form_unavailable
        DownloadFailureReason.BLOB_OR_FRAME_UNAVAILABLE -> R.string.wave13_download_page_unavailable
        DownloadFailureReason.SIZE_LIMIT_EXCEEDED -> R.string.wave13_download_too_large
        DownloadFailureReason.DOWNLOAD_BUSY -> R.string.wave13_download_busy
        DownloadFailureReason.INVALID_ADDRESS -> R.string.wave13_download_invalid_address
        DownloadFailureReason.DOCUMENT_UNAVAILABLE -> R.string.wave13_download_unavailable
    }
}
