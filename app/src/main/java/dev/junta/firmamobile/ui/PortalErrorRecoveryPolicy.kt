package dev.junta.firmamobile.ui

import dev.junta.firmamobile.R

/** SLOW is only elapsed time on a pending page, never proof of a network failure. */
internal enum class PortalNetworkCondition { NONE, SLOW, TIMEOUT, FAILED }

internal enum class PortalRecoveryIssue(val titleRes: Int, val getAdviceRes: Int, val offerRetry: Boolean = false) {
    SIGN_IN(R.string.wave13_recovery_access, R.string.wave13_recovery_sign_in),
    UNAVAILABLE(R.string.wave13_recovery_busy, R.string.wave13_recovery_later),
    OTHER_HTTP(R.string.wave13_recovery_http, R.string.wave13_recovery_find_page),
    SLOW(R.string.wave13_recovery_slow, R.string.wave13_recovery_wait, true),
    TIMEOUT(R.string.wave13_recovery_timeout, R.string.wave13_recovery_connection_advice, true),
    CONNECTION(R.string.wave13_recovery_connection, R.string.wave13_recovery_connection_advice, true),
}

internal data class PortalRecoveryFeedback(
    val issue: PortalRecoveryIssue,
    val adviceRes: Int,
    // A target for an explicit user action, never an instruction to reload the WebView.
    val retryGetUrl: String?,
)

internal object PortalErrorRecoveryPolicy {
    private const val UNAUTHORIZED = 401
    private const val FORBIDDEN = 403
    private const val TOO_MANY_REQUESTS = 429
    private const val CLIENT_ERROR_MIN = 400
    private const val CLIENT_ERROR_MAX = 499
    private const val SERVER_ERROR_MIN = 500
    private const val SERVER_ERROR_MAX = 599

    /** HTTP observations must be for this main frame. Neither an address nor a method alone is a replay ticket. */
    fun resolve(
        status: Int?,
        network: PortalNetworkCondition,
        requestMethod: String?,
        admittedGetUrl: String?,
    ): PortalRecoveryFeedback? {
        val issue = when (status) {
            UNAUTHORIZED, FORBIDDEN -> PortalRecoveryIssue.SIGN_IN
            TOO_MANY_REQUESTS, in SERVER_ERROR_MIN..SERVER_ERROR_MAX -> PortalRecoveryIssue.UNAVAILABLE
            in CLIENT_ERROR_MIN..CLIENT_ERROR_MAX -> PortalRecoveryIssue.OTHER_HTTP
            else -> networkIssue(network)
        } ?: return null
        val confirmedGet = admittedGetUrl?.takeIf { requestMethod == "GET" && it.isNotBlank() }
        return PortalRecoveryFeedback(
            issue,
            if (confirmedGet == null) R.string.wave13_recovery_check_receipt else issue.getAdviceRes,
            confirmedGet.takeIf { issue.offerRetry },
        )
    }

    private fun networkIssue(network: PortalNetworkCondition): PortalRecoveryIssue? = when (network) {
        PortalNetworkCondition.NONE -> null
        PortalNetworkCondition.SLOW -> PortalRecoveryIssue.SLOW
        PortalNetworkCondition.TIMEOUT -> PortalRecoveryIssue.TIMEOUT
        PortalNetworkCondition.FAILED -> PortalRecoveryIssue.CONNECTION
    }
}
